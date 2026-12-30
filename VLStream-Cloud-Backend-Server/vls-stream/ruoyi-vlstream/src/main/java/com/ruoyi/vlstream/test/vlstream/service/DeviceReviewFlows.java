package com.ruoyi.vlstream.test.vlstream.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.vlstream.test.vlstream.cloudai.DeviceReviewPlans;
import com.ruoyi.vlstream.test.vlstream.pojo.dto.ReviewScopeRule;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import lombok.Value;
import org.apache.commons.lang3.StringUtils;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.*;

/** Configure one installed model across a selection, without replacing the rest of any device's rules. */
@Service
@RequiredArgsConstructor
public class DeviceReviewFlows {
    private final ModelDispatchAccess access;
    private final DeviceModelService deviceModels;
    private final LlmReviewScopes scopes;
    private final DeviceReviewPlans plans;
    private final JdbcTemplate jdbc;
    private final TransactionTemplate transactions;

    @Value
    public static class Inventory {
        String deviceId;
        long revision;
        List<Model> models;
    }

    @Value
    public static class Model {
        String modelId;
        String modelName;
        JsonNode reviewFlow;
        boolean active;
    }

    @Data
    public static class Target {
        private String deviceId;
        private Long revision;
    }

    @Data
    public static class Change {
        private List<Target> targets;
        private String modelId;
        private JsonNode reviewFlow;
        private boolean remove;
    }

    public Inventory inventory(String deviceId) {
        checkDeviceId(deviceId);
        Map<String,String> installed = deviceModels.reviewInventory(deviceId);
        ReviewScopeRule rule = scopes.deviceRule("DEVICE:" + deviceId);
        Map<String,ReviewScopeRule.Algorithm> saved = new HashMap<>();
        for (ReviewScopeRule.Algorithm item : rule.getAlgorithms()) saved.put(item.getModelId(), item);
        List<Model> models = new ArrayList<>();
        installed.forEach((id, name) -> {
            ReviewScopeRule.Algorithm item = saved.get(id);
            JsonNode flow = item == null ? null : item.getReviewFlow();
            boolean active = flow != null && ("ALL".equals(rule.getMode()) || ("SELECTED".equals(rule.getMode()) && item.isSelected()));
            models.add(new Model(id, name, flow, active));
        });
        return new Inventory(deviceId, rule.getRevision(), models);
    }

    private static void checkDeviceId(String id) {
        if (StringUtils.isBlank(id) || !id.equals(id.trim()) || id.length() > 100 || id.chars().anyMatch(Character::isISOControl))
            throw new ServiceException("设备编号无效");
    }

    public int change(Change change) {
        if (change == null || change.getTargets() == null || change.getTargets().isEmpty() || change.getTargets().size() > 20)
            throw new ServiceException("请选择 1 至 20 台设备");
        String model = change.getModelId();
        boolean hasFlow = change.getReviewFlow() != null && !change.getReviewFlow().isNull();
        if (StringUtils.isBlank(model) || model.length() > 128 || change.isRemove() == hasFlow)
            throw new ServiceException("复核流程参数无效");
        // Consistent lock order for overlapping selections. WVP and provider calls stay outside the transaction.
        Map<String,Long> revisions = new TreeMap<>();
        for (Target target : change.getTargets()) {
            if (target == null) throw new ServiceException("设备清单无效");
            checkDeviceId(target.getDeviceId());
            if (target.getRevision() == null || target.getRevision() < 0
                    || revisions.put(target.getDeviceId(), target.getRevision()) != null)
                throw new ServiceException("设备重复或复核版本无效，请刷新后重试");
        }
        String tenant = access.tenant();
        Map<String,String> names = new LinkedHashMap<>();
        for (String device : revisions.keySet()) {
            String name = deviceModels.reviewInventory(device).get(model);
            if (name == null) throw new ServiceException("设备已装模型发生变化，请刷新后重试", 409);
            names.put(device, name);
        }
        String frozen = change.isRemove() ? null : plans.freeze(model, names.values().iterator().next(), change.getReviewFlow());
        try {
            transactions.executeWithoutResult(status -> revisions.forEach((device, revision) -> {
                String key = "DEVICE:" + device;
                List<Map<String,Object>> rows = jdbc.queryForList("SELECT revision,device_mode FROM vls_llm_review_scope"
                    + " WHERE tenant_id=? AND scope_key=? FOR UPDATE", tenant, key);
                long current = rows.isEmpty() ? 0L : ((Number)rows.get(0).get("revision")).longValue();
                if (revision != current) throw conflict();
                String mode = rows.isEmpty() ? null : (String)rows.get(0).get("device_mode");
                if (change.isRemove()) remove(tenant, key, mode, model);
                else attach(jdbc, plans, tenant, key, mode, model, names.get(device), frozen);
            }));
        } catch (DuplicateKeyException concurrentInsert) {
            throw conflict();
        }
        return revisions.size();
    }

    private static ServiceException conflict() {
        return new ServiceException("设备复核设置已变化，请刷新后重试", 409);
    }

    /** The old OFF switch retains selections. Suspend them until the last explicit flow is detached.
     * Carry the same disabled selection on each active flow so edits and removal order do not matter.
     * These fields are server-owned and never part of the displayed steps or provider inputs. */
    private static String rememberSelection(JdbcTemplate jdbc, DeviceReviewPlans plans, String tenant, String key,
                                            String mode, String model, String frozen) {
        if ("ALL".equals(mode)) return frozen;
        ObjectNode flow = (ObjectNode) plans.read(frozen);
        flow.put("createdAlgorithm", true);
        ArrayNode suspended = flow.putArray("suspendedSelections");
        jdbc.query("SELECT a.model_id,a.selected,f.flow_json FROM vls_llm_review_device_algorithm a"
            + " LEFT JOIN vls_device_review_flow f ON f.tenant_id=a.tenant_id AND f.scope_key=a.scope_key AND f.model_id=a.model_id"
            + " WHERE a.tenant_id=? AND a.scope_key=? AND (a.selected=1 OR a.model_id=?)", rs -> {
            String id = rs.getString(1);
            boolean selected = rs.getBoolean(2);
            String saved = rs.getString(3);
            JsonNode prior = saved == null ? null : plans.read(saved);
            if (model.equals(id)) flow.put("createdAlgorithm", prior != null && prior.path("createdAlgorithm").asBoolean());
            if (!selected) return;
            if ("OFF".equals(mode)) suspended.add(id);
            else if (prior != null && suspended.isEmpty()) prior.path("suspendedSelections").forEach(suspended::add);
        }, tenant, key, model);
        return flow.toString();
    }

    /** Caller holds the scope lock and has verified the revision or the corresponding dispatch receipt. */
    static void attach(JdbcTemplate jdbc, DeviceReviewPlans plans, String tenant, String key, String mode, String model,
                       String name, String frozen) {
        frozen = rememberSelection(jdbc, plans, tenant, key, mode, model, frozen);
        if (mode == null) {
            jdbc.update("INSERT INTO vls_llm_review_scope(tenant_id,scope_key,device_mode) VALUES(?,?,'SELECTED')", tenant, key);
        } else {
            if ("OFF".equals(mode))
                jdbc.update("UPDATE vls_llm_review_device_algorithm SET selected=0 WHERE tenant_id=? AND scope_key=?", tenant, key);
            jdbc.update("UPDATE vls_llm_review_scope SET device_mode=CASE WHEN device_mode='OFF' THEN 'SELECTED' ELSE device_mode END,"
                + "revision=revision+1 WHERE tenant_id=? AND scope_key=?", tenant, key);
        }
        jdbc.update("INSERT INTO vls_llm_review_device_algorithm(tenant_id,scope_key,model_id,model_name,selected)"
            + " VALUES(?,?,?,?,1) ON DUPLICATE KEY UPDATE selected=1,model_name=VALUES(model_name)",
            tenant, key, model, name);
        jdbc.update("INSERT INTO vls_device_review_flow(tenant_id,scope_key,model_id,flow_json) VALUES(?,?,?,?)"
            + " ON DUPLICATE KEY UPDATE flow_json=VALUES(flow_json)", tenant, key, model, frozen);
    }

    private void remove(String tenant, String key, String mode, String model) {
        List<String> previous = jdbc.queryForList("SELECT flow_json FROM vls_device_review_flow"
            + " WHERE tenant_id=? AND scope_key=? AND model_id=?", String.class, tenant, key, model);
        if (mode == null || previous.size() != 1 || jdbc.update("DELETE FROM vls_device_review_flow WHERE tenant_id=? AND scope_key=? AND model_id=?",
                tenant, key, model) != 1) throw conflict();
        // Preserve legacy whole-device settings and per-model parameters. Only detach the selected flow.
        if ("SELECTED".equals(mode)) {
            JsonNode flow = plans.read(previous.get(0));
            jdbc.update("UPDATE vls_llm_review_device_algorithm SET selected=0 WHERE tenant_id=? AND scope_key=? AND model_id=?",
                tenant, key, model);
            if (flow.path("createdAlgorithm").asBoolean()) {
                jdbc.update("DELETE FROM vls_llm_review_device_algorithm WHERE tenant_id=? AND scope_key=? AND model_id=?"
                    + " AND selected=0 AND provider_id IS NULL AND prompt_template IS NULL AND decision_threshold IS NULL"
                    + " AND max_retries IS NULL", tenant, key, model);
            }
            if (jdbc.queryForObject("SELECT COUNT(*) FROM vls_llm_review_device_algorithm WHERE tenant_id=? AND scope_key=?"
                    + " AND selected=1", Integer.class, tenant, key) == 0) {
                mode = "OFF";
                for (JsonNode id : flow.path("suspendedSelections")) {
                    jdbc.update("UPDATE vls_llm_review_device_algorithm SET selected=1 WHERE tenant_id=? AND scope_key=? AND model_id=?",
                        tenant, key, id.asText());
                }
            }
        }
        jdbc.update("UPDATE vls_llm_review_scope SET revision=revision+1,device_mode=? WHERE tenant_id=? AND scope_key=?",
            mode, tenant, key);
    }
}
