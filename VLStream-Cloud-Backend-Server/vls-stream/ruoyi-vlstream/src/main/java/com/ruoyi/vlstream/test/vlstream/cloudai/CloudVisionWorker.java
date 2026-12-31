package com.ruoyi.vlstream.test.vlstream.cloudai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.ruoyi.common.helper.TenantContextHolder;
import com.ruoyi.vlstream.test.vlstream.pojo.entity.LlmProvider;
import com.ruoyi.vlstream.test.vlstream.service.*;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import javax.annotation.PreDestroy;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

@Component
@Slf4j
@RequiredArgsConstructor
public class CloudVisionWorker {
    private final JdbcTemplate jdbc;
    private final CloudDeviceService devices;
    private final CloudAiSources sources;
    private final LlmReviewManagementService providers;
    private final OpenAiVisionClient client;
    private final CloudVisionEvents events;
    private final CloudFlowModels flowModels;
    @org.springframework.beans.factory.annotation.Autowired private CloudDetectionHistory history;
    private final VisionCadence.Pools pools = new VisionCadence.Pools();
    private final Map<String,Thread> readers = new ConcurrentHashMap<>();
    @Value("${vlstream.vision.max-streams:8}") private int capacity;
    private final ExecutionScopeWatch scopeWatch = new ExecutionScopeWatch("Cloud vision worker", 60000);
    private volatile boolean closing;

    @Scheduled(fixedDelay = 3000)
    public synchronized void poll() {
        if (closing || capacity <= readers.size()) return;
        long now = System.currentTimeMillis();
        String scope = scopeWatch.scope(devices::executionScope);
        if (scope == null) return;
        List<Map<String,Object>> rows = jdbc.queryForList("SELECT * FROM vls_cloud_vision_rule WHERE scope=? AND enabled=1 AND deleted_at=0 "
            + "AND state<>'PAUSED_OFFLINE' AND lease_until<=? AND retry_at<=? ORDER BY retry_at,create_time LIMIT ?", scope, now, now, capacity - readers.size());
        for (Map<String,Object> row : rows) {
            String id = row.get("id").toString(), lease = UUID.randomUUID().toString();
            if (readers.containsKey(id)) continue;
            if (jdbc.update("UPDATE vls_cloud_vision_rule SET lease_key=?,lease_until=?,state='CONNECTING',message=NULL "
                    + "WHERE id=? AND scope=? AND enabled=1 AND deleted_at=0 AND revision=? AND state<>'PAUSED_OFFLINE' AND lease_until<=?",
                    lease, now + 90000, id, scope, row.get("revision"), now) != 1) continue;
            Thread thread = new Thread(() -> run(row, lease), "vision-" + id);
            thread.setDaemon(true);
            readers.put(id, thread);
            thread.start();
        }
    }

    private boolean current(Map<String,Object> row, String lease, long ttl) {
        long now = System.currentTimeMillis();
        return !closing && jdbc.update("UPDATE vls_cloud_vision_rule SET lease_until=? WHERE id=? AND enabled=1 AND deleted_at=0 "
            + "AND revision=? AND lease_key=? AND lease_until>?", now + ttl, row.get("id"), row.get("revision"), lease, now) == 1;
    }

    private LlmProvider provider(Map<String,Object> row) {
        LlmProvider p = providers.requireVisual(((Number)row.get("provider_id")).longValue());
        if (!Objects.equals(row.get("model_name"), p.getModelName()) ||
                row.get("input_mode") != null && !VisionCapabilities.mode(p).equals(row.get("input_mode")))
            throw new IllegalStateException();
        return p;
    }

    private void verifySource(JsonNode source, String grant, String tenant, String actor, String lease) {
        JsonNode refreshed = sources.resolve(grant, tenant, actor, lease);
        for (String key : Arrays.asList("deviceId", "url", "cameraId", "socketUrl"))
            if (!source.path(key).equals(refreshed.path(key))) throw new IllegalStateException();
    }

    // A live built-in failure belongs to one member of one window. Never replay earlier steps,
    // published events, Jev or external (potentially billable) calls.
    JsonNode evaluateMember(JsonNode model, ArrayNode trace, List<byte[]> frames, byte[] clip,
                            long captured, Runnable revalidate) throws InterruptedException {
        try {
            return flowModels.evaluate(model, trace, frames, clip);
        } catch (OpenAiVisionClient.LiveVisionFailure failed) {
            if (!failed.retryable || !"VISION".equals(model.path("kind").asText())
                    || clip == null || System.currentTimeMillis() - captured > VisionCadence.MAX_INTERVAL_MS) throw failed;
            Thread.sleep(350);
            revalidate.run();
            return flowModels.evaluate(model, trace, frames, clip);
        }
    }

    private void run(Map<String,Object> row, String lease) {
        String tenant = (String)row.get("tenant_id"), actor = (String)row.get("actor_id");
        String id = (String)row.get("id"), grant = null;
        TenantContextHolder.setTenantId(tenant);
        boolean offline = false;
        boolean received = false;
        long retryDelay = 30000;
        String failure = null, poolKey = null;
        String stage = "视频处理环境不可用";
        try (VisionWindow window = new VisionWindow()) {
            JsonNode camera = devices.read((String)row.get("camera_json"));
            grant = camera.path("grantId").asText();
            stage = "模型已变更或授权不可用";
            JsonNode flow = "FLOW".equals(row.get("origin")) ? camera.path("flow") : null;
            if (flow == null) CloudVisionRules.restoreCondition(row, camera);
            LlmProvider selected = flow == null ? provider(row) : CloudFlowModels.cadenceProvider(providers, flow.path("steps").get(0));
            boolean local = selected.isVisionProvider();
            int targetMs = "FRAMES".equals(VisionCapabilities.mode(selected))
                ? ((Number) row.getOrDefault("target_interval_ms", 0)).intValue() : 0;
            VisionCadence cadence = new VisionCadence(local, targetMs);
            stage = "无法获取视频源，请检查设备和授权";
            JsonNode source = sources.resolve(grant, tenant, actor, lease);
            stage = "无法启动视频进程，请检查服务端 Python 环境和临时目录";
            boolean realtime = flow != null && "REALTIME".equals(flow.path("detectionMode").asText());
            window.live(source, VisionCadence.MAX_INTERVAL_MS, realtime);
            poolKey = local ? "builtin" : "relay:" + tenant + ":" + (selected.getId() == null ? row.get("provider_id") : selected.getId());
            VisionCadence.Pool pool = pools.join(poolKey);
            long heartbeat = 0;
            long deadline = System.currentTimeMillis() + 60000;
            boolean retry = false;
            int failedClips = 0;
            long started = 0;
            while (!closing) {
                long tick = System.currentTimeMillis();
                if (tick >= heartbeat) {
                    if (!current(row, lease, 90000)) return;
                    heartbeat = tick + 1500;
                }
                if (!window.alive()) {
                    stage = window.exitReason();
                    if (received) retryDelay = 3000;
                    throw new IllegalStateException();
                }
                stage = "无法读取视频片段，请检查服务端临时存储";
                if (!window.ready()) {
                    if (System.currentTimeMillis() > deadline) {
                        stage = "等待视频片段超时，请检查摄像机和媒体服务";
                        if (received) retryDelay = 3000;
                        throw new IllegalStateException();
                    }
                    Thread.sleep(100);
                    continue;
                }
                // Include revalidation, contention for inference slots, the request and publishing.
                // Idle time waiting for a new clip must never inflate the estimated workload.
                if (retry) Thread.sleep(500);
                else started = System.nanoTime();
                while (!pool.acquire()) {
                    if (!current(row, lease, 90000)) return;
                }
                OpenAiVisionClient.VisionDecision result = null;
                long occupied = System.nanoTime();
                try {
                    stage = "视频源已变更或授权不可用";
                    if (!current(row, lease, 90000)) return;
                    verifySource(source, grant, tenant, actor, lease);
                    // A shared slot can take seconds to acquire. Freeze the input only now, once for the entire flow.
                    if (realtime) {
                        stage = "无法读取最新视频片段";
                        if (!window.claimLatest()) continue;
                    }
                    received = true;
                    stage = "模型已变更或授权不可用";
                    if (flow != null) {
                        stage = "流程节点调用或证据归档失败";
                        String grantId = grant;
                        ArrayNode trace = JsonNodeFactory.instance.arrayNode();
                        for (JsonNode step : flow.path("steps")) {
                            if (!CloudFlowModels.accepts(step, trace)) break;
                            if (!current(row, lease, 180000)) return;
                            if (!trace.isEmpty()) verifySource(source, grant, tenant, actor, lease);
                            ArrayNode decisions = trace.arrayNode();
                            Exception lastFailure = null;
                            int failedMembers = 0;
                            for (JsonNode model : FlowNode.members(step)) {
                                if (!current(row, lease, 180000)) return;
                                if (!decisions.isEmpty()) verifySource(source, grant, tenant, actor, lease);
                                boolean video = "VIDEO".equals(model.path("inputMode").asText());
                                long callStart = System.currentTimeMillis();
                                // The same metadata is used on success and failure. A retry does not
                                // represent a second captured clip, nor an additional flow result.
                                AtomicBoolean retried = new AtomicBoolean();
                                try {
                                    decisions.add(evaluateMember(model, trace, video ? Collections.emptyList() : window.frames(),
                                        video ? window.clip() : null, window.capturedAt(), () -> {
                                            if (!current(row, lease, 180000)) throw new IllegalStateException();
                                            verifySource(source, grantId, tenant, actor, lease);
                                            retried.set(true);
                                        }));
                                } catch (Exception error) {
                                    lastFailure = error;
                                    failedMembers++;
                                    ObjectNode detail = FlowNode.failure(model);
                                    if (error instanceof OpenAiVisionClient.LiveVisionFailure) detail.put("reason", error.getMessage());
                                    decisions.add(detail);
                                    if (!step.has("models") || error instanceof InterruptedException || closing) throw error;
                                } finally {
                                    if (!decisions.isEmpty()) history.direct(row, lease, window, trace.size(), decisions.size() - 1,
                                        model, decisions.get(decisions.size() - 1), callStart, System.currentTimeMillis(), retried.get());
                                }
                            }
                            if (lastFailure != null && failedMembers == decisions.size()) throw lastFailure;
                            trace.add(FlowNode.combine(step, decisions));
                            if (!current(row, lease, 90000)) return;
                            events.acceptStep(row, lease, camera, window,
                                FlowNode.member(step, trace.get(trace.size()-1).path("modelIndex").asInt(0)), trace);
                        }
                    } else {
                        LlmProvider p = provider(row);
                        if (!current(row, lease, 180000)) return;
                        p.setTimeoutSeconds(60);
                        boolean video = "VIDEO".equals(VisionCapabilities.mode(p));
                        String prompt = VisualCondition.prompt((String)row.get("prompt"),
                            video ? "无声短片" : "按时间排序的四张画面", null, video && p.isVisionProvider());
                        stage = "模型调用失败或返回格式异常";
                        result = video ? client.reviewLiveVideo(p, prompt, window.clip()) : client.review(p, prompt, window.frames());
                    }
                } catch (OpenAiVisionClient.LiveVisionFailure failureOnClip) {
                    stage = failureOnClip.getMessage();
                    if (!failureOnClip.retryable) throw failureOnClip;
                    if (flow != null) {
                        // Keep capture alive through isolated failures. Failed clips never advance
                        // last_check or publish a negative result. Persistent outages still back off.
                        if (++failedClips >= 3 || !window.alive()) throw failureOnClip;
                        if (jdbc.update("UPDATE vls_cloud_vision_rule SET state='DEGRADED',message=? WHERE id=? "
                                + "AND lease_key=? AND revision=? AND enabled=1 AND deleted_at=0 AND lease_until>?",
                                stage + "，等待下一片段", id, lease, row.get("revision"), System.currentTimeMillis()) != 1) return;
                        log.warn("Cloud vision rule {} skipped clip: {}", id, stage);
                        window.consumed(VisionCadence.MAX_INTERVAL_MS);
                        deadline = System.currentTimeMillis() + 20000;
                        continue;
                    }
                    if (!local || retry) throw failureOnClip;
                    // Leave this segment unacknowledged. Release the slot and recheck the
                    // lease, source and provider before one retry, while capture continues.
                    log.warn("Cloud vision rule {} retrying current clip: {}", id, stage);
                    retry = true;
                    continue;
                } finally {
                    pool.sample(java.util.concurrent.TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - occupied));
                    pool.release();
                }
                retry = false;
                failedClips = 0;
                if (!current(row, lease, 90000)) return;
                if (flow == null) {
                    stage = "模型已变更或授权不可用";
                    provider(row);
                    stage = "检测结果或告警证据保存失败";
                    events.accept(row, lease, camera, window, result);
                }
                long elapsed = java.util.concurrent.TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started);
                window.consumed(cadence.after(elapsed, pool));
                deadline = System.currentTimeMillis() + 20000L;
            }
        } catch (Exception unavailable) {
            if (!closing && "FLOW".equals(row.get("origin")) && CloudCameraPresence.offlineError(unavailable)) {
                offline = true;
                failure = CloudCameraPresence.WAIT;
            } else if (!closing) {
                failure = stage + "，稍后自动重试";
                log.warn("Cloud vision rule {}: {} ({})", id, stage, unavailable.getClass().getSimpleName());
            }
        } finally {
            if (poolKey != null) pools.leave(poolKey);
            try {
                if (grant != null) sources.release(grant, tenant, actor, lease);
            } catch (Exception ignored) { log.warn("Vision media release failed for rule {}", id); }
            try {
                jdbc.update("UPDATE vls_cloud_vision_rule SET lease_key=NULL,lease_until=0 WHERE id=? AND lease_key=? AND revision<>?",
                    id, lease, row.get("revision"));
                jdbc.update("UPDATE vls_cloud_vision_rule SET lease_key=NULL,lease_until=0,state=?,message=?,retry_at=? "
                    + "WHERE id=? AND lease_key=? AND revision=?", offline ? CloudCameraPresence.OFFLINE : failure == null ? "QUEUED" : "ERROR", failure,
                    failure == null ? 0 : System.currentTimeMillis() + retryDelay, id, lease, row.get("revision"));
            } finally {
                TenantContextHolder.clear();
                readers.remove(id);
            }
        }
    }

    @PreDestroy public synchronized void stop() {
        closing = true;
        for (Thread thread : readers.values()) thread.interrupt();
    }
}
