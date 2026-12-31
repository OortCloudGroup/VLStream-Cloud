package com.ruoyi.vlstream.test.vlstream.cloudai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.common.helper.TenantContextHolder;
import com.ruoyi.vlstream.test.vlstream.config.VlsLlmReviewProperties;
import com.ruoyi.vlstream.test.vlstream.mapper.LlmReviewTaskMapper;
import com.ruoyi.vlstream.test.vlstream.pojo.entity.LlmReviewTask;
import com.ruoyi.vlstream.test.vlstream.service.LlmReviewTaskService;
import com.ruoyi.vlstream.test.vlstream.service.VlsEventReportApplicationService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import javax.annotation.PreDestroy;
import java.math.BigDecimal;
import java.util.*;
import java.util.concurrent.*;

/** Durable, one step per claim. Completed steps are never reissued on a later retry. */
@Service
@Slf4j
@RequiredArgsConstructor
public class DeviceReviewRuntime {
    private final DeviceReviewPlans plans;
    private final CloudDeviceService devices;
    private final CloudFlowModels models;
    private final DeviceReviewEvidence media;
    private final CloudExecutionGuard guard;
    private final LlmReviewTaskMapper tasks;
    private final LlmReviewTaskService review;
    private final VlsEventReportApplicationService reporting;
    private final VlsLlmReviewProperties properties;
    private final JdbcTemplate jdbc;
    private final TransactionTemplate transactions;
    private final ExecutorService pool = Executors.newFixedThreadPool(4, task -> {
        Thread thread = new Thread(task, "device-review-flow");
        thread.setDaemon(true);
        return thread;
    });
    private final Set<Long> active = ConcurrentHashMap.newKeySet();

    @Scheduled(initialDelay = 18000, fixedDelay = 2000)
    public void scan() {
        if (!Boolean.TRUE.equals(properties.getEnabled()) || active.size() >= 4) return;
        long now = System.currentTimeMillis();
        String scope = plans.scope();
        List<Map<String,Object>> due = jdbc.queryForList("SELECT e.task_id,e.tenant_id,e.phase FROM vls_device_review_execution e"
            + " JOIN vls_llm_review_task t ON t.id=e.task_id AND BINARY t.tenant_id=BINARY e.tenant_id"
            + " WHERE e.execution_scope=? AND t.event_sink=? AND e.phase<>'DONE' AND e.retry_at<=? AND e.lease_until<=?"
            + " ORDER BY e.retry_at,e.task_id LIMIT 16", scope, reporting.eventSink(), now, now);
        for (Map<String,Object> entry : due) {
            if (active.size() >= 4) break;
            Long id = ((Number)entry.get("task_id")).longValue();
            if (!active.add(id)) continue;
            String tenant = (String)entry.get("tenant_id");
            String lease = UUID.randomUUID().toString();
            String phase = (String)entry.get("phase");
            try {
                if (jdbc.update("UPDATE vls_device_review_execution SET lease_owner=?,lease_until=?,phase='RUNNING'"
                        + " WHERE task_id=? AND tenant_id=? AND execution_scope=? AND phase=? AND lease_until<=? AND retry_at<=?",
                        lease, now + 240000, id, tenant, scope, phase, now, now) != 1) {
                    active.remove(id);
                    continue;
                }
                pool.submit(() -> {
                    String previous = TenantContextHolder.getTenantId();
                    try {
                        TenantContextHolder.setTenantId(tenant);
                        execute(id, tenant, lease, "RUNNING".equals(phase));
                    } catch (RuntimeException interrupted) {
                        log.warn("Device review checkpoint interrupted for task {} ({})", id, interrupted.getClass().getSimpleName());
                    } finally {
                        if (previous == null) TenantContextHolder.clear(); else TenantContextHolder.setTenantId(previous);
                        active.remove(id);
                    }
                });
            } catch (RuntimeException error) {
                active.remove(id);
                throw error;
            }
        }
    }

    static boolean alarm(JsonNode plan, JsonNode trace) {
        if (plan.path("deviceAlert").asBoolean()) return true;
        for (int i = 1; i < trace.size(); i++)
            if (trace.get(i).path("hit").asBoolean() && plan.path("steps").get(i - 1).path("alert").asBoolean()) return true;
        return false;
    }

    static String verdict(JsonNode plan, JsonNode trace, boolean failed) {
        if (alarm(plan, trace)) return "CONFIRMED";
        if (failed) return "MANUAL_REVIEW";
        for (JsonNode item : trace) if (item.path("uncertain").asBoolean()) return "MANUAL_REVIEW";
        return "REJECTED";
    }

    void execute(Long id, String tenant, String lease, boolean expired) {
        Map<String,Object> row = jdbc.queryForMap("SELECT * FROM vls_device_review_execution WHERE task_id=? AND tenant_id=?"
            + " AND lease_owner=? AND phase='RUNNING'", id, tenant, lease);
        LlmReviewTask task = tasks.selectById(id);
        if (task == null || !tenant.equals(task.getTenantId()) || !reporting.eventSink().equals(task.getEventSink())
                || !StringUtils.startsWith(task.getReviewStatus(), "FLOW_")) {
            jdbc.update("UPDATE vls_device_review_execution SET phase='DONE',lease_owner=NULL,lease_until=0"
                + " WHERE task_id=? AND tenant_id=? AND lease_owner=?", id, tenant, lease);
            return;
        }
        JsonNode plan = plans.read((String)row.get("flow_json"));
        ArrayNode trace = (ArrayNode)plans.read((String)row.get("trace_json"));
        String runId = (String)row.get("small_run_id");
        if (!plans.scope().equals(plan.path("executionScope").asText()) || trace.isEmpty()
                || !trace.get(0).path("modelId").equals(plan.path("deviceModelId"))) throw new ServiceException("复核流程起点不一致");
        if (expired && runId == null) {
            checkpoint(task, lease, plan, trace, null, "复核执行中断，未自动重复调用", 0);
            return;
        }
        JsonNode step = plan.path("steps").path(trace.size() - 1);
        if (step.isMissingNode() || !CloudFlowModels.accepts(step, trace)) {
            checkpoint(task, lease, plan, trace, null, null, 0);
            return;
        }
        ObjectNode result;
        try {
            if ("SMALL".equals(step.path("kind").asText())) {
                if (runId == null) {
                    queue(task, lease, plan, trace, step);
                    return;
                }
                result = smallResult(task, runId, step);
                if (result == null) {
                    checkpoint(task, lease, plan, trace, runId, null, 5000);
                    return;
                }
            } else {
                if (runId != null) throw new ServiceException("复核执行顺序异常");
                ArrayNode decisions = trace.arrayNode();
                Map<String,DeviceReviewEvidence.Window> windows = new java.util.HashMap<>();
                for (JsonNode model : FlowNode.members(step)) {
                    if (jdbc.update("UPDATE vls_device_review_execution SET lease_until=? WHERE task_id=? AND tenant_id=?"
                            + " AND lease_owner=? AND phase='RUNNING' AND lease_until>?", System.currentTimeMillis() + 240000,
                            id, tenant, lease, System.currentTimeMillis()) != 1) return;
                    try {
                        String mode = model.path("inputMode").asText();
                        if (!windows.containsKey(mode)) windows.put(mode, media.load(task, mode));
                        DeviceReviewEvidence.Window window = windows.get(mode);
                        decisions.add(models.evaluate(model, trace, window.getFrames(), window.getVideo()));
                    } catch (Exception error) {
                        if (!step.has("models")) throw error;
                        decisions.add(FlowNode.failure(model));
                    }
                }
                result = FlowNode.combine(step, decisions);
            }
        } catch (Exception failure) {
            int retries = plans.read(task.getConfigSnapshotJson()).path("maxRetries").asInt(2);
            int attempts = task.getAttemptCount() == null ? 0 : task.getAttemptCount();
            String error = "第 " + (trace.size() + 1) + " 步复核失败，请核对模型、授权或本次上报的证据";
            // A response timeout is ambiguous. Do not reissue a potentially billable external call.
            boolean retry = attempts < retries && !"JEV".equals(step.path("kind").asText())
                && !"MULTIMODAL".equals(step.path("kind").asText());
            checkpoint(task, lease, plan, trace, null, error, retry ? 15000 : 0);
            return;
        }
        trace.add(result);
        checkpoint(task, lease, plan, trace, null, null, 0);
    }

    private void queue(LlmReviewTask task, String lease, JsonNode plan, ArrayNode trace, JsonNode step) {
        ObjectNode snapshot = plan.path("gpu").deepCopy();
        String scope = plans.scope();
        if (!scope.equals(snapshot.path("executionScope").asText()) || !guard.allows(scope, snapshot))
            throw new ServiceException("复核算力归属不符");
        JsonNode available = snapshot.path("models");
        ArrayNode weights = snapshot.putArray("models");
        for (JsonNode member : FlowNode.members(step))
            weights.add(CloudDeviceEvents.member(available, "modelId", member.path("modelId").asText()));
        snapshot.putArray("rules");
        snapshot.putArray("cameras");
        snapshot.put("reviewTask", task.getId().toString()).set("reviewStep", step);
        devices.requireRunAdmission(snapshot);
        String id = UUID.randomUUID().toString();
        transactions.executeWithoutResult(tx -> {
            jdbc.update("INSERT INTO vls_cloud_device_run(id,tenant_id,actor_id,task_id,scene_id,window_key,planned_start,"
                + "snapshot_json,node_id,state,message) VALUES(?,?,?,?,?,?,?,?,?,'QUEUED','设备复核等待空闲算力')",
                id, task.getTenantId(), plan.path("actor").asText(), id, id, id, System.currentTimeMillis(),
                snapshot.toString(), snapshot.path("nodeId").asLong());
            checkpoint(task, lease, plan, trace, id, null, 5000);
        });
    }

    private ObjectNode smallResult(LlmReviewTask task, String runId, JsonNode step) {
        Map<String,Object> run = jdbc.queryForMap("SELECT state,detail_json,snapshot_json FROM vls_cloud_device_run"
            + " WHERE id=? AND tenant_id=?", runId, task.getTenantId());
        if (!CloudAiService.TERMINAL.contains(String.valueOf(run.get("state")))) return null;
        JsonNode snapshot = plans.read((String)run.get("snapshot_json"));
        if (!"COMPLETED".equals(run.get("state")) || task.getId() != snapshot.path("reviewTask").asLong()
                || !step.equals(snapshot.path("reviewStep"))) throw new ServiceException("小模型复核结果无效");
        JsonNode result = plans.read((String)run.get("detail_json")).path("reviewResult");
        if (step.has("models")) return FlowNode.verify(step, result, null);
        double score = result.path("confidence").asDouble(-1);
        if (!result.path("hit").isBoolean() || !Double.isFinite(score) || score < 0 || score > 1
                || result.path("hit").asBoolean() && score + 0.00001 < step.path("confidence").asDouble())
            throw new ServiceException("小模型复核置信度无效");
        return com.fasterxml.jackson.databind.node.JsonNodeFactory.instance.objectNode()
            .put("kind", "SMALL").put("modelName", step.path("modelName").asText()).put("confidence", score)
            .put("hit", result.path("hit").asBoolean()).put("reason", StringUtils.left(result.path("reason").asText(""), 240));
    }

    private void checkpoint(LlmReviewTask task, String lease, JsonNode plan, ArrayNode trace,
                            String runId, String error, long delay) {
        JsonNode next = plan.path("steps").path(trace.size() - 1);
        boolean done = delay == 0 && (error != null || next.isMissingNode() || !CloudFlowModels.accepts(next, trace));
        String phase = done ? "DONE" : runId != null ? "WAIT_GPU" : "READY";
        String status = done ? verdict(plan, trace, error != null) : error != null ? "FLOW_RETRY" : "FLOW_PROCESSING";
        JsonNode last = trace.get(trace.size() - 1);
        String reason = (error != null ? error : last.path("reason").asText(""));
        boolean publish = alarm(plan, trace);
        if (done && !publish && "REJECTED".equals(status)) reason = "无开启告警的步骤命中。" + reason;
        final String message = StringUtils.left(reason, 900);
        BigDecimal confidence = last.has("confidence") ? last.path("confidence").decimalValue() : null;
        int attempts = task.getAttemptCount() == null ? 0 : task.getAttemptCount();
        long now = System.currentTimeMillis();
        transactions.executeWithoutResult(tx -> {
            if (jdbc.update("UPDATE vls_device_review_execution SET phase=?,retry_at=?,small_run_id=?,trace_json=?,"
                + "lease_owner=NULL,lease_until=0 WHERE task_id=? AND tenant_id=? AND lease_owner=? AND phase='RUNNING'",
                phase, now + delay, runId, trace.toString(), task.getId(), task.getTenantId(), lease) != 1)
                throw new ServiceException("复核任务已被其他实例接管");
            String eventId = task.getFormalEventId();
            if (publish && StringUtils.isBlank(eventId)) eventId = review.publishDeviceFlow(task);
            if (jdbc.update("UPDATE vls_llm_review_task SET review_status=?,decision=?,confidence=?,reason=?,last_error=?,"
                + "raw_response=?,formal_event_id=?,attempt_count=?,next_retry_time=?,update_time=?"
                + " WHERE id=? AND tenant_id=? AND review_status IN ('FLOW_PENDING','FLOW_PROCESSING','FLOW_RETRY')",
                status, done ? status : null, confidence, message, error, trace.toString(), eventId, attempts + (error == null ? 0 : 1),
                new Date(now + delay), new Date(now), task.getId(), task.getTenantId()) != 1)
                throw new ServiceException("复核任务状态已变化");
        });
    }

    @PreDestroy public void shutdown() { pool.shutdown(); }
}
