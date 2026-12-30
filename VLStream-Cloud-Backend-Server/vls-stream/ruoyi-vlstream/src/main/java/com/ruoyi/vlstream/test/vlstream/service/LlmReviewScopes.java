package com.ruoyi.vlstream.test.vlstream.service;

import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.vlstream.test.vlstream.cloudai.CloudAiService;
import com.ruoyi.vlstream.test.vlstream.pojo.entity.DeviceInfo;
import com.ruoyi.vlstream.test.vlstream.pojo.dto.ReviewScopeRule;
import com.ruoyi.vlstream.test.vlstream.pojo.dto.ReviewScopeRule.Algorithm;
import org.apache.commons.lang3.StringUtils;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.transaction.annotation.Transactional;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import java.math.BigDecimal;
import java.util.*;

@Service
@RequiredArgsConstructor
public class LlmReviewScopes {
    private final JdbcTemplate jdbc;
    private final WvpVlStreamDeviceResolver devices;
    private final CloudAiService scenes;
    @org.springframework.beans.factory.annotation.Autowired
    private com.ruoyi.vlstream.test.vlstream.cloudai.DeviceReviewPlans plans;
    @org.springframework.beans.factory.annotation.Autowired private ModelDispatchAccess deviceAccess;

    public void validateTarget(String type, String id) {
        if (id == null || id.isEmpty() || id.length() > 100) throw new ServiceException("复核对象编号无效");
        if ("SCENE".equals(type)) {
            scenes.scene(id);
        } else if ("DEVICE".equals(type)) {
            if (!CloudAiService.tenant().equals(devices.resolveEventDevice(id).getTenantId()))
                throw new ServiceException("设备不存在或无权访问", 403);
        } else if (Arrays.asList("REGION", "GROUP", "TAG").contains(type) && id.matches("[1-9][0-9]{0,18}")) {
            devices.requireCategory(type, id);
        } else {
            throw new ServiceException("复核对象类型或编号无效");
        }
    }

    public boolean enabled(String tenant, String key) {
        return Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM vls_llm_review_scope WHERE tenant_id=? AND scope_key=? AND device_mode<>'OFF')",
            Boolean.class, tenant, key));
    }

    public void setEnabled(String key, boolean enabled) {
        String tenant = CloudAiService.tenant();
        if (enabled) {
            jdbc.update("INSERT INTO vls_llm_review_scope(tenant_id,scope_key) VALUES(?,?) ON DUPLICATE KEY UPDATE "
                + "device_mode=CASE WHEN device_mode='OFF' THEN 'ALL' ELSE device_mode END, revision=revision+1", tenant, key);
        } else if (key.startsWith("DEVICE:")) {
            jdbc.update("INSERT INTO vls_llm_review_scope(tenant_id,scope_key,device_mode) VALUES(?,?,'OFF') "
                + "ON DUPLICATE KEY UPDATE device_mode='OFF',revision=revision+1", tenant, key);
        } else {
            jdbc.update("DELETE FROM vls_llm_review_scope WHERE tenant_id=? AND scope_key=?", tenant, key);
        }
    }

    @lombok.Value
    public static class Settings {
        String key;
        Long providerId;
        String promptTemplate;
        boolean bypass;
        BigDecimal decisionThreshold;
        Integer maxRetries;
        String reviewFlow;

        public Settings(String key, Long providerId, String promptTemplate) {
            this(key, providerId, promptTemplate, false);
        }
        Settings(String key, Long providerId, String promptTemplate, boolean bypass) {
            this(key, providerId, promptTemplate, bypass, null, null);
        }
        Settings(String key, Long providerId, String promptTemplate, boolean bypass,
                 BigDecimal decisionThreshold, Integer maxRetries) {
            this(key, providerId, promptTemplate, bypass, decisionThreshold, maxRetries, null);
        }
        Settings(String key, Long providerId, String promptTemplate, boolean bypass,
                 BigDecimal decisionThreshold, Integer maxRetries, String reviewFlow) {
            this.reviewFlow = reviewFlow;
            this.decisionThreshold = decisionThreshold;
            this.maxRetries = maxRetries;
            this.key = key;
            this.providerId = providerId;
            this.promptTemplate = promptTemplate;
            this.bypass = bypass;
        }
    }

    public Settings settings(String tenant, String key) {
        return find(tenant, Collections.singletonList(key));
    }

    public void configure(String key, Long providerId, String prompt) {
        jdbc.update("INSERT INTO vls_llm_review_scope(tenant_id, scope_key, provider_id, prompt_template) VALUES(?,?,?,?)"
            + " ON DUPLICATE KEY UPDATE provider_id=VALUES(provider_id), prompt_template=VALUES(prompt_template),"
            + " device_mode=CASE WHEN device_mode='OFF' THEN 'ALL' ELSE device_mode END,revision=revision+1",
            CloudAiService.tenant(), key, providerId, prompt);
    }

    @Transactional(readOnly = true)
    public ReviewScopeRule deviceRule(String key) {
        String tenant = CloudAiService.tenant();
        ReviewScopeRule result = new ReviewScopeRule();
        result.setRevision(0L);
        result.setEnabled(false);
        jdbc.query("SELECT device_mode,provider_id,prompt_template,revision,decision_threshold,max_retries FROM vls_llm_review_scope "
                + "WHERE tenant_id=? AND scope_key=?", rs -> {
            result.setMode(rs.getString(1));
            result.setEnabled(!"OFF".equals(result.getMode()));
            result.setProviderId((Long)rs.getObject(2));
            result.setPromptTemplate(rs.getString(3));
            result.setRevision(rs.getLong(4));
            result.setDecisionThreshold(rs.getBigDecimal(5));
            result.setMaxRetries((Integer) rs.getObject(6));
        }, tenant, key);
        result.setAlgorithms(jdbc.query("SELECT a.model_id,a.model_name,a.selected,a.provider_id,a.prompt_template,a.decision_threshold,a.max_retries,f.flow_json "
                + "FROM vls_llm_review_device_algorithm a LEFT JOIN vls_device_review_flow f ON f.tenant_id=a.tenant_id "
                + "AND f.scope_key=a.scope_key AND f.model_id=a.model_id WHERE a.tenant_id=? AND a.scope_key=? ORDER BY a.model_id",
            (rs, row) -> {
                Algorithm item = new Algorithm();
                item.setModelId(rs.getString(1));
                item.setModelName(rs.getString(2));
                item.setSelected(rs.getBoolean(3));
                item.setProviderId((Long)rs.getObject(4));
                item.setPromptTemplate(rs.getString(5));
                item.setDecisionThreshold(rs.getBigDecimal(6));
                item.setMaxRetries((Integer) rs.getObject(7));
                if (rs.getString(8) != null) {
                    item.setFrozenReview(rs.getString(8));
                    item.setReviewFlow(plans.forDisplay(rs.getString(8)));
                }
                return item;
            }, tenant, key));
        return result;
    }

    public void prepareDeviceFlows(String key, ReviewScopeRule rule) {
        if (rule.getAlgorithms().stream().noneMatch(item -> item.getReviewFlow() != null)) return;
        Map<String,Algorithm> previous = new HashMap<>();
        for (Algorithm existing : deviceRule(key).getAlgorithms()) previous.put(existing.getModelId(), existing);
        Map<String,String> inventory = null;
        for (Algorithm item : rule.getAlgorithms()) {
            if (item.getReviewFlow() == null) continue;
            Algorithm saved = previous.get(item.getModelId());
            if (saved != null && item.getReviewFlow().equals(saved.getReviewFlow())) {
                item.setFrozenReview(saved.getFrozenReview());
                item.setModelName(saved.getModelName());
                continue;
            }
            if (inventory == null) inventory = deviceAccess.reviewInventory(key.substring("DEVICE:".length()));
            String name = inventory.get(item.getModelId());
            if (name == null) throw new ServiceException("复核起点必须是设备已上报的小模型，请刷新设备模型后重试");
            item.setModelName(name);
            item.setFrozenReview(plans.freeze(item.getModelId(), name, item.getReviewFlow()));
        }
    }

    @Transactional(rollbackFor = Exception.class)
    public void saveDevice(String key, ReviewScopeRule rule) {
        String tenant = CloudAiService.tenant();
        if (!key.startsWith("DEVICE:")) throw new ServiceException("复核对象类型无效");
        boolean enabled = Boolean.TRUE.equals(rule.getEnabled());
        String conflict = "设备复核设置已变化，请刷新后重试";
        if (rule.getRevision() == 0) {
            try {
                jdbc.update("INSERT INTO vls_llm_review_scope(tenant_id,scope_key,device_mode,provider_id,prompt_template,decision_threshold,max_retries)"
                    + " VALUES(?,?,?,?,?,?,?)", tenant, key, rule.getMode(), enabled ? rule.getProviderId() : null,
                    enabled ? rule.getPromptTemplate() : null, enabled ? rule.getDecisionThreshold() : null,
                    enabled ? rule.getMaxRetries() : null);
            } catch (DuplicateKeyException changed) {
                throw new ServiceException(conflict, 409);
            }
        } else {
            int updated = enabled
                ? jdbc.update("UPDATE vls_llm_review_scope SET device_mode=?,provider_id=?,prompt_template=?,decision_threshold=?,max_retries=?,revision=revision+1"
                    + " WHERE tenant_id=? AND scope_key=? AND revision=?", rule.getMode(), rule.getProviderId(),
                    rule.getPromptTemplate(), rule.getDecisionThreshold(), rule.getMaxRetries(), tenant, key, rule.getRevision())
                : jdbc.update("UPDATE vls_llm_review_scope SET device_mode='OFF',revision=revision+1 "
                    + "WHERE tenant_id=? AND scope_key=? AND revision=?", tenant, key, rule.getRevision());
            if (updated != 1) throw new ServiceException(conflict, 409);
        }
        if (!enabled) return;
        jdbc.update("DELETE FROM vls_device_review_flow WHERE tenant_id=? AND scope_key=?", tenant, key);
        jdbc.update("DELETE FROM vls_llm_review_device_algorithm WHERE tenant_id=? AND scope_key=?", tenant, key);
        List<Object[]> batch = new ArrayList<>();
        for (Algorithm item : rule.getAlgorithms()) {
            if (item.getReviewFlow() != null) {
                if (item.getFrozenReview() == null) throw new ServiceException("复核流程未通过校验");
                jdbc.update("INSERT INTO vls_device_review_flow(tenant_id,scope_key,model_id,flow_json) VALUES(?,?,?,?)",
                    tenant, key, item.getModelId(), item.getFrozenReview());
            }
            if (item.isSelected() || item.getFrozenReview() != null || item.getProviderId() != null || item.getPromptTemplate() != null
                    || item.getDecisionThreshold() != null || item.getMaxRetries() != null) {
                batch.add(new Object[]{tenant, key, item.getModelId(), item.getModelName(), item.isSelected(),
                    item.getProviderId(), item.getPromptTemplate(), item.getDecisionThreshold(), item.getMaxRetries()});
            }
        }
        if (!batch.isEmpty()) jdbc.batchUpdate("INSERT INTO vls_llm_review_device_algorithm "
            + "(tenant_id,scope_key,model_id,model_name,selected,provider_id,prompt_template,decision_threshold,max_retries) VALUES(?,?,?,?,?,?,?,?,?)", batch);
    }

    public Settings match(DeviceInfo device, boolean algorithmEnabled, String modelId) {
        String tenant = device.getTenantId();
        String key = "DEVICE:" + device.getDeviceId();
        // Read the mode and the exact override together. Never identify a model by translated name or event class.
        Settings deviceRule = jdbc.query("SELECT s.device_mode,s.provider_id,s.prompt_template,a.selected,"
                + "a.provider_id,a.prompt_template,COALESCE(a.decision_threshold,s.decision_threshold),"
                + "COALESCE(a.max_retries,s.max_retries),f.flow_json FROM vls_llm_review_scope s LEFT JOIN vls_llm_review_device_algorithm a"
                + " ON a.tenant_id=s.tenant_id AND a.scope_key=s.scope_key AND a.model_id=?"
                + " LEFT JOIN vls_device_review_flow f ON f.tenant_id=a.tenant_id AND f.scope_key=a.scope_key AND f.model_id=a.model_id"
                + " WHERE s.tenant_id=? AND s.scope_key=?", rs -> {
            if (!rs.next()) return null;
            boolean selected = "ALL".equals(rs.getString(1)) || ("SELECTED".equals(rs.getString(1)) && rs.getBoolean(4));
            if (!selected) return new Settings(key, null, null, true);
            Long specific = (Long)rs.getObject(5);
            String prompt = rs.getString(3), extra = rs.getString(6);
            if (StringUtils.isNotBlank(extra))
                prompt = StringUtils.isBlank(prompt) ? extra : prompt + "\n本算法补充：" + extra;
            return new Settings(key, specific == null ? (Long)rs.getObject(2) : specific, prompt, false,
                rs.getBigDecimal(7), (Integer)rs.getObject(8), rs.getString(9));
        }, modelId, tenant, key);
        if (deviceRule != null || algorithmEnabled) return deviceRule;
        if (device.getCategoryKeys() == null) {
            if (Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM vls_llm_review_scope WHERE tenant_id=?"
                    + " AND (scope_key LIKE 'REGION:%' OR scope_key LIKE 'GROUP:%' OR scope_key LIKE 'TAG:%'))", Boolean.class, tenant)))
                throw new ServiceException("WVP 未返回设备分类，无法判断已启用的分类复核规则");
            return null;
        }
        return device.getCategoryKeys().isEmpty() ? null : find(tenant, device.getCategoryKeys());
    }

    private Settings find(String tenant, List<String> keys) {
        Map<String,Object> params = new HashMap<>();
        params.put("tenant", tenant);
        params.put("keys", keys);
        return new NamedParameterJdbcTemplate(jdbc).query(
            "SELECT scope_key,provider_id,prompt_template FROM vls_llm_review_scope WHERE tenant_id=:tenant AND scope_key IN (:keys)"
            + " ORDER BY CASE WHEN scope_key LIKE 'DEVICE:%' THEN 0 WHEN scope_key LIKE 'REGION:%' THEN 1"
            + " WHEN scope_key LIKE 'GROUP:%' THEN 2 ELSE 3 END, LENGTH(scope_key), scope_key LIMIT 1",
            params, rs -> rs.next() ? new Settings(rs.getString(1), (Long) rs.getObject(2), rs.getString(3)) : null);
    }
}
