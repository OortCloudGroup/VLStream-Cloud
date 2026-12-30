package com.ruoyi.vlstream.test.vlstream.cloudai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.common.helper.TenantContextHolder;
import com.ruoyi.vlstream.test.vlstream.compute.ComputeNode;
import com.ruoyi.vlstream.test.vlstream.compute.ComputeSsh;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import javax.annotation.PreDestroy;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.*;

import static com.ruoyi.vlstream.test.vlstream.compute.ComputeSsh.quote;

/** A GPU may request a frozen step, never specify a provider, URL, prompt, path or credentials. */
@Slf4j
@Service
@RequiredArgsConstructor
class CloudFlowRelay {
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;
    private final CloudFlowModels models;
    private final CloudAiSources sources;
    private final ComputeSsh ssh;
    private final Set<String> active = ConcurrentHashMap.newKeySet();
    private final ThreadPoolExecutor workers = new ThreadPoolExecutor(0, 8, 30, TimeUnit.SECONDS,
        new SynchronousQueue<>(), task -> {
            Thread t = new Thread(task, "cloud-flow-relay");
            t.setDaemon(true);
            return t;
        });

    void process(ComputeNode node, String root, Map<String,Object> run, JsonNode snapshot, JsonNode ids) {
        if (!ids.isArray() || ids.size() > 32) return;
        for (JsonNode id : ids) {
            String value = id.asText();
            String key = run.get("id") + ":" + value;
            if (!value.matches("[a-f0-9]{32}") || !active.add(key)) continue;
            try {
                workers.execute(() -> {
                    String previous = TenantContextHolder.getTenantId();
                    try {
                        TenantContextHolder.setTenantId(String.valueOf(run.get("tenant_id")));
                        dispatch(node, root + "/flow/" + value, value, run, snapshot);
                    } finally {
                        if (previous == null) TenantContextHolder.clear(); else TenantContextHolder.setTenantId(previous);
                        active.remove(key);
                    }
                });
            } catch (RejectedExecutionException saturated) {
                active.remove(key); // Unclaimed requests will appear at the next heartbeat.
            }
        }
    }

    private void dispatch(ComputeNode node, String folder, String id, Map<String,Object> run, JsonNode snapshot) {
        try (ComputeSsh.Connection c = ssh.open(node)) {
            // The claim survives a lost HTTP reply or VLS restart. Never repeat a possibly billable request.
            String claimed = c.execute("if test -f " + quote(folder + "/request.json") + " && mkdir -- "
                + quote(folder + "/claimed") + " 2>/dev/null; then printf claimed; fi", 10);
            if (!"claimed".equals(claimed.trim())) return;
            ObjectNode answer = json.createObjectNode().put("id", id);
            try {
                JsonNode request = json.readTree(read(c, folder + "/request.json", 128 * 1024));
                if (!id.equals(request.path("id").asText())) throw invalid();
                JsonNode binding = CloudDeviceEvents.member(snapshot.path("rules"), "bindingId", request.path("bindingId").asText());
                int index = request.path("stepIndex").asInt(-1);
                JsonNode step = binding.path("steps").path(index);
                long capturedAt = request.path("capturedAt").asLong();
                if (step.isMissingNode() || "SMALL".equals(step.path("kind").asText())
                    || binding.path("revision").asInt() != request.path("revision").asInt(-1)
                    || capturedAt < ((Number)run.get("planned_start")).longValue() - 60000
                    || capturedAt > System.currentTimeMillis() + 60000) throw invalid();
                ArrayNode previous = trace(binding, request.path("previous"), index);
                if (!CloudFlowModels.accepts(step, previous)) throw invalid();
                List<byte[]> frames = new ArrayList<>();
                byte[] video = null;
                int count = request.path("frames").asInt(-1);
                if ("VIDEO".equals(step.path("inputMode").asText())) {
                    if (count != 0) throw invalid();
                    video = read(c, folder + "/window.mp4", 8 * 1024 * 1024);
                    if (video.length < 12 || video[4] != 'f' || video[5] != 't' || video[6] != 'y' || video[7] != 'p') throw invalid();
                } else {
                    if (count < 1 || count > 4 || "JEV".equals(step.path("kind").asText()) && count != 1) throw invalid();
                    for (int i = 0; i < count; i++) {
                        byte[] frame = read(c, folder + "/" + i + ".jpg", 4 * 1024 * 1024);
                        if (frame.length < 3 || frame[0] != -1 || frame[1] != (byte)0xd8 || frame[2] != -1) throw invalid();
                        frames.add(frame);
                    }
                }
                checkActive(run, snapshot, binding);
                ObjectNode result = models.evaluate(step, previous, frames, video);
                checkActive(run, snapshot, binding);
                answer.set("result", result);
            } catch (IOException | RuntimeException rejected) {
                answer.put("failed", true);
                log.warn("Cloud flow step unavailable for run {} ({})", run.get("id"), rejected.getClass().getSimpleName());
            }
            CloudDeviceWorker.putAtomic(c, folder + "/answer.json", answer.toString());
        } catch (IOException | RuntimeException unavailable) {
            log.debug("Cloud flow request expired or unreachable for run {}", run.get("id"));
        }
    }

    private void checkActive(Map<String,Object> run, JsonNode snapshot, JsonNode binding) {
        Integer activeCount = jdbc.queryForObject("SELECT COUNT(*) FROM vls_cloud_device_run r JOIN vls_cloud_device_binding b"
            + " ON b.group_id=r.scene_id AND b.tenant_id=r.tenant_id AND b.actor_id=r.actor_id"
            + " WHERE r.id=? AND r.tenant_id=? AND r.cancel_requested=0 AND r.ended_at IS NULL"
            + " AND b.id=? AND b.scope=? AND b.revision=? AND b.enabled=1 AND b.deleted_at=0",
            Integer.class, run.get("id"), run.get("tenant_id"), binding.path("bindingId").asText(),
            snapshot.path("executionScope").asText(), binding.path("revision").asInt());
        if (!Integer.valueOf(1).equals(activeCount)) throw invalid();
        String grant = binding.path("cameraKey").asText();
        JsonNode camera = CloudDeviceEvents.member(snapshot.path("cameras"), "grantId", grant);
        sources.resolve(grant, String.valueOf(run.get("tenant_id")), CloudAiSources.grantOwner(camera, run.get("actor_id")));
    }

    static ArrayNode trace(JsonNode rule, JsonNode raw, int length) {
        if (!raw.isArray() || raw.size() != length || length < 0 || length > rule.path("steps").size()) throw invalid();
        ArrayNode result = com.fasterxml.jackson.databind.node.JsonNodeFactory.instance.arrayNode();
        for (int i = 0; i < length; i++) {
            JsonNode step = rule.path("steps").get(i), value = raw.get(i);
            double confidence = value.path("confidence").asDouble(-1);
            boolean observed = false;
            if (i == 0 && rule.has("lineCrossing")) {
                JsonNode trigger = value.path("trigger");
                if (!value.path("hit").asBoolean()) throw invalid();
                CloudDeviceEvents.validateTrigger(rule.path("lineCrossing"), trigger);
                observed = trigger.has("observation");
                if (observed) {
                    ObjectNode evidence = result.objectNode();
                    evidence.putArray("detections");
                    evidence.set("observation", trigger);
                    CloudDeviceEvents.validateEvidence(rule.path("lineCrossing"), evidence);
                }
            }
            if (!CloudFlowModels.accepts(step, result) || !step.path("kind").equals(value.path("kind"))
                || !value.path("hit").isBoolean() || !value.path("confidence").isNumber()
                || !Double.isFinite(confidence) || confidence < 0 || confidence > 1
                || value.path("hit").asBoolean() && (value.path("uncertain").asBoolean()
                    || !observed && confidence + 0.00001 < step.path("confidence").asDouble())) throw invalid();
            result.addObject().put("kind", step.path("kind").asText()).put("modelName", step.path("modelName").asText())
                .put("hit", value.path("hit").asBoolean()).put("confidence", confidence)
                .put("uncertain", value.path("uncertain").asBoolean()).put("when", step.path("when").asText())
                .put("threshold", step.path("confidence").asDouble()).put("alert", step.path("alert").asBoolean())
                .put("reason", StringUtils.left(value.path("reason").asText(""), 240));
        }
        return result;
    }

    private static ServiceException invalid() { return new ServiceException("流程已变更或检测结果与流程不符"); }

    private static byte[] read(ComputeSsh.Connection c, String file, int maximum) throws IOException {
        Path tmp = Files.createTempFile("vls-flow-", ".bin");
        try {
            c.downloadBounded(file, tmp, maximum);
            return Files.readAllBytes(tmp);
        } finally { Files.deleteIfExists(tmp); }
    }

    @PreDestroy public void shutdown() { workers.shutdown(); }
}
