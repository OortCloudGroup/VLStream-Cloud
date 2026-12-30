package com.ruoyi.vlstream.test.vlstream.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.vlstream.test.vlstream.cloudai.DeviceReviewPlans;
import com.ruoyi.vlstream.test.vlstream.data.AnnotationTaskType;
import com.ruoyi.vlstream.test.vlstream.pojo.entity.AlgorithmModel;
import com.ruoyi.vlstream.test.vlstream.pojo.entity.ModelDispatchTask;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.*;

/**
 * A deployment and its optional review are separate operations. A review can become
 * active only after the dispatch service has verified BOTH hardware checksums.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class DeviceDispatchReview {
    private final JdbcTemplate jdbc;
    private final DeviceReviewPlans plans;
    private final TransactionTemplate transactions;

    public void prepare(String requestId, String operationId, String tenant, String deviceId,
                        AlgorithmModel model, JsonNode flow) {
        if (model == null || model.getAlgorithmId() == null || !tenant.equals(model.getTenantId())
                || AnnotationTaskType.isAudioCode(model.getAnnotationType()))
            throw new ServiceException("只能为下发的视觉小模型配置复核");
        // The MQTT command carries algorithmId, not the saved-file primary key.
        String wire = model.getAlgorithmId().toString();
        String name = StringUtils.left(StringUtils.defaultIfBlank(model.getModelName(), wire), 200);
        String frozen = plans.freeze(wire, name, flow);
        List<Long> rev = jdbc.queryForList("SELECT revision FROM vls_llm_review_scope WHERE tenant_id=? AND scope_key=?",
            Long.class, tenant, "DEVICE:" + deviceId);
        jdbc.update("INSERT INTO vls_device_dispatch_review(request_id,tenant_id,device_id,model_id,model_name,"
            + "operation_id,base_revision,flow_json,state) VALUES(?,?,?,?,?,?,?,?,'WAITING')",
            requestId, tenant, deviceId, wire, name, operationId.toLowerCase(Locale.ROOT), rev.isEmpty() ? 0L : rev.get(0), frozen);
    }

    public void abandon(String tenant, String id) {
        jdbc.update("DELETE FROM vls_device_dispatch_review WHERE tenant_id=? AND request_id=? AND state='WAITING'", tenant, id);
    }

    public String state(ModelDispatchTask task) {
        List<String> values = jdbc.queryForList("SELECT state FROM vls_device_dispatch_review WHERE tenant_id=? AND request_id=?",
            String.class, task.getTenantId(), task.getRequestId());
        return values.isEmpty() ? null : values.get(0);
    }

    public void settle(String requestId, String tenant) {
        transactions.executeWithoutResult(tx -> apply(requestId, tenant));
    }

    // The broker may deliver its receipt to another instance. Recovery is independent of the browser.
    @Scheduled(initialDelay = 25000, fixedDelay = 10000)
    public void reconcile() {
        List<Map<String,Object>> ready = jdbc.queryForList("SELECT p.request_id,p.tenant_id FROM vls_device_dispatch_review p"
            + " JOIN vls_model_dispatch_task t ON t.request_id=CONVERT(p.request_id USING utf8mb4) COLLATE utf8mb4_unicode_ci"
            + " AND BINARY t.tenant_id=BINARY p.tenant_id WHERE p.state='WAITING' AND t.dispatch_status IN ('SUCCESS','FAILED')"
            + " AND JSON_UNQUOTE(JSON_EXTRACT(p.flow_json,'$.executionScope'))=? ORDER BY p.created_at LIMIT 100", plans.scope());
        for (Map<String,Object> row : ready) {
            try { settle((String)row.get("request_id"), (String)row.get("tenant_id")); }
            catch (RuntimeException retry) { log.warn("Rechecking deployment review after an interrupted update"); }
        }
    }

    void apply(String requestId, String tenant) {
        List<Map<String,Object>> pending = jdbc.queryForList("SELECT * FROM vls_device_dispatch_review WHERE request_id=?"
            + " AND tenant_id=? AND state='WAITING' FOR UPDATE", requestId, tenant);
        if (pending.isEmpty()) return;
        Map<String,Object> plan = pending.get(0);
        if (!plans.scope().equals(plans.read((String)plan.get("flow_json")).path("executionScope").asText())) return;
        String device = (String)plan.get("device_id"), model = (String)plan.get("model_id");
        List<Map<String,Object>> tasks = jdbc.queryForList("SELECT dispatch_status,algorithm_id,tenant_id,device_id FROM"
            + " vls_model_dispatch_task WHERE request_id=? AND tenant_id=?", requestId, tenant);
        if (tasks.size() != 1) return;
        Map<String,Object> task = tasks.get(0);
        if (!model.equals(String.valueOf(task.get("algorithm_id"))) || !device.equals(task.get("device_id"))
            || !tenant.equals(task.get("tenant_id")) || "FAILED".equals(task.get("dispatch_status"))) {
            finish(requestId, tenant, "FAILED", null);
            return;
        }
        if (!"SUCCESS".equals(task.get("dispatch_status"))) return;

        String key = "DEVICE:" + device;
        List<Map<String,Object>> scopes = jdbc.queryForList("SELECT revision,device_mode FROM vls_llm_review_scope"
            + " WHERE tenant_id=? AND scope_key=? FOR UPDATE", tenant, key);
        long before = scopes.isEmpty() ? 0L : ((Number)scopes.get(0).get("revision")).longValue();
        long expected = ((Number)plan.get("base_revision")).longValue();
        if (before != expected) {
            Long sibling = jdbc.queryForObject("SELECT MAX(applied_revision) FROM vls_device_dispatch_review WHERE"
                + " tenant_id=? AND device_id=? AND operation_id=? AND state='APPLIED'", Long.class,
                tenant, device, plan.get("operation_id"));
            if (sibling == null || sibling != before) {
                finish(requestId, tenant, "CONFLICT", null);
                return;
            }
        }
        DeviceReviewFlows.attach(jdbc, plans, tenant, key, scopes.isEmpty() ? null : (String)scopes.get(0).get("device_mode"),
            model, (String)plan.get("model_name"), (String)plan.get("flow_json"));
        finish(requestId, tenant, "APPLIED", before + 1);
    }

    private void finish(String id, String tenant, String state, Long revision) {
        jdbc.update("UPDATE vls_device_dispatch_review SET state=?,applied_revision=?,flow_json=NULL"
            + " WHERE request_id=? AND tenant_id=? AND state='WAITING'", state, revision, id, tenant);
    }
}
