package com.ruoyi.vlstream.test.vlstream.cloudai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.vlstream.test.vlstream.compute.ComputeSsh;
import com.ruoyi.vlstream.test.vlstream.service.ModelArtifactObjectStore;
import com.ruoyi.vlstream.test.vlstream.service.VisionWindow;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import java.io.*;
import java.nio.file.*;
import java.util.*;

/** Actual model inputs, separate from alarm evidence. No URLs, prompts, or credentials. */
@Service
@Slf4j
@RequiredArgsConstructor
public class CloudDetectionHistory {
    static final long DAY = 86400000L;
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;
    private final CloudDeviceService devices;
    private final CloudAiSources sources;

    private final CloudSamplePreviews previews;

    @Scheduled(fixedDelay = 30000, initialDelay = 30000)
    public void expire() {
        String scope = devices.executionScope();
        long cutoff = System.currentTimeMillis() - DAY;
        previews.expire(scope, cutoff);
        for (int batch = 0; batch < 20; batch++) {
            if (jdbc.update("DELETE FROM vls_cloud_detection_sample WHERE scope=? AND finished_at<? AND preview_slot IS NULL LIMIT 1000",
                    scope, cutoff) < 1000) return;
        }
    }

    // Each bucket counts frames actually supplied to this invocation, not nominal camera FPS.
    private void frameCounts(ObjectNode detail, JsonNode timestamps) {
        if (!timestamps.isArray() || timestamps.size() > 500 || timestamps.size() != detail.path("frames").asInt()) return;
        Map<Long,Integer> counts = new TreeMap<>();
        for (JsonNode stamp : timestamps) {
            long at = stamp.asLong();
            if (Math.abs(at - detail.path("capturedAt").asLong()) > 300000) return;
            counts.merge(at / 1000 * 1000, 1, Integer::sum);
        }
        detail.set("frameCounts", json.valueToTree(counts));
    }

    public void direct(Map<String,Object> row, String lease, VisionWindow window, int step, int member,
                       JsonNode model, JsonNode result, long started, long finished, boolean retried) {
        try {
            JsonNode stats = window.statistics();
            boolean video = "VIDEO".equals(model.path("inputMode").asText()), jev = "JEV".equals(model.path("kind").asText());
            long captured = window.capturedAt();
            int attempts = retried ? 2 : 1;
            ObjectNode detail = json.createObjectNode().put("startedAt", started).put("finishedAt", finished)
                .put("capturedAt", captured).put("stepIndex", step).put("modelIndex", member)
                .put("elapsed", Math.max(0,finished - started)).put("mode", jev ? "JEV" : video ? "VIDEO" : "FRAMES")
                .put("frames", video ? stats.path("videoFrames").asInt() : jev ? 1 : stats.path("images").size())
                .put("spanMs", jev ? 0 : stats.path("spanMs").asLong()).put("calls", attempts)
                .put("hits", result.path("hit").asBoolean() ? 1 : 0).put("failed", result.path("failed").asBoolean() ? attempts : 0)
                .put("uncertain", result.path("uncertain").asBoolean()).put("feedback", result.path("reason").asText());
            if (retried) detail.put("retried", true);
            detail.put("delayMs", Math.max(0, finished - captured));
            try {
                detail.put("pendingClips", window.waiting()).put("skippedClips", window.missed());
            } catch (IOException ignored) { /* Queue metrics are optional when capture is shutting down. */ }
            if (!result.path("failed").asBoolean()) detail.set("confidence", result.get("confidence"));
            frameCounts(detail, jev ? json.createArrayNode().add(captured) : stats.path(video ? "video" : "images"));
            byte[] preview = null;
            try { preview = Files.readAllBytes(window.imagePath()); } catch (IOException ignored) {}
            store(row, row.get("id").toString(), ((Number)row.get("revision")).intValue(), model, detail,
                preview, lease + ":" + captured, true, devices.read((String)row.get("camera_json")));
        } catch (Exception ignored) {
            log.warn("Unable to write visual diagnostics for {} ({})", row.get("id"), ignored.getClass().getSimpleName());
        }
    }

    public void collect(ComputeSsh.Connection connection, String root, Map<String,Object> run, JsonNode snapshot) {
        Path tmp = null;
        try {
            tmp = Files.createTempFile("flow-samples-", ".json");
            connection.downloadBounded(root + "/samples.json", tmp, 8 * 1024 * 1024);
            JsonNode batch = json.readTree(Files.readAllBytes(tmp));
            if (!batch.isArray() || batch.size() > 640) return;
            long seq = 0;
            for (JsonNode item : batch) {
                seq = Math.max(seq, item.path("seq").asLong());
                JsonNode rule = CloudDeviceEvents.member(snapshot.path("rules"), "bindingId", item.path("bindingId").asText());
                if (rule.path("revision").asInt(-1) != item.path("revision").asInt(-2)) continue;
                JsonNode step = rule.path("steps").path(item.path("stepIndex").asInt(-1));
                JsonNode model = FlowNode.member(step, item.path("modelIndex").asInt(-1));
                ObjectNode detail = json.createObjectNode();
                for (String k : Arrays.asList("startedAt","finishedAt","stepIndex","modelIndex","elapsed","capturedAt","calls","hits","failed","frames"))
                    detail.put(k, item.path(k).asLong());
                if (item.path("confidence").isNumber() && item.path("confidence").asDouble() >= 0 && item.path("confidence").asDouble() <= 1)
                    detail.set("confidence", item.path("confidence"));
                detail.put("mode", model.path("inputMode").asText("FRAME")).put("uncertain", item.path("uncertain").asBoolean())
                    .put("feedback", item.path("feedback").asText());
                if (item.has("lastCapturedAt")) detail.put("lastCapturedAt", item.path("lastCapturedAt").asLong());
                if (item.has("feedbackAt")) detail.put("feedbackAt", item.path("feedbackAt").asLong());
                if ("VIDEO".equals(model.path("inputMode").asText()) || "FRAMES".equals(model.path("inputMode").asText()))
                    detail.put("spanMs", Math.max(0, item.path("capturedAt").asLong() - item.path("timestamps").path(0).asLong(item.path("capturedAt").asLong())));
                frameCounts(detail, item.path("timestamps"));
                JsonNode camera = CloudDeviceEvents.member(snapshot.path("cameras"), "grantId", rule.path("cameraKey").asText());
                String preview = item.path("preview").asText("");
                byte[] image = preview.length() <= 32768 ? Base64.getDecoder().decode(preview) : null;
                if (image != null && (image.length < 3 || image[0] != -1 || image[1] != -40 || image[2] != -1)) image = null;
                store(run, rule.path("bindingId").asText(), rule.path("revision").asInt(), model, detail, image,
                    run.get("id") + ":" + item.path("seq").asLong(), CloudDetectionPlan.requiresReview(rule), camera);
            }
            if (seq > 0) CloudDeviceWorker.putAtomic(connection, root + "/sample-ack.json", json.createObjectNode().put("seq", seq).toString());
        } catch (Exception e) {
            log.warn("GPU diagnostics unavailable for {} ({})", run.get("id"), e.getClass().getSimpleName());
        } finally {
            if (tmp != null) try { Files.deleteIfExists(tmp); } catch (IOException ignored) {}
        }
    }

    private void store(Map<String,Object> row, String id, int revision, JsonNode model, ObjectNode detail,
                       byte[] preview, String segment, boolean review, JsonNode camera) {
        String scope = devices.executionScope();
        long finished = detail.path("finishedAt").asLong();
        long now = System.currentTimeMillis();
        long at = detail.path("capturedAt").asLong();
        if (at <= 0 || at > finished || finished < now - DAY || finished > now + 60000 || detail.path("calls").asInt() < 1
                || detail.path("startedAt").asLong() > finished || detail.path("frames").asInt() < 0) return;
        detail.put("modelName", model.path("modelName").asText()).put("kind", model.path("kind").asText())
            .put("threshold", model.path("confidence").asDouble())
            .put("feedback", StringUtils.left(detail.path("feedback").asText(), 240));
        String key = ModelArtifactObjectStore.hash(id + ":" + revision + ":" + segment + ":"
            + detail.path("stepIndex").asInt() + ":" + detail.path("modelIndex").asInt());
        String tenant = row.get("tenant_id").toString();
        String slot = CloudSamplePreviews.slot(scope, tenant, row.get("actor_id").toString(), camera, at);
        detail.put("slot", slot);
        jdbc.update("INSERT INTO vls_cloud_detection_sample(tenant_id,actor_id,scope,flow_id,revision,sample_key,"
            + "finished_at,needs_review,detail_json) VALUES(?,?,?,?,?,?,?,?,?) ON DUPLICATE KEY UPDATE id=id",
            row.get("tenant_id"),row.get("actor_id"),scope,id,revision,key,finished,review,detail.toString());
        previews.submit(tenant,scope,slot,key,at,preview);
    }

    private CloudDataScope access(String id, boolean canReview) {
        CloudDataScope access = CloudDataScope.current(devices.executionScope());
        List<Map<String,Object>> rules = jdbc.queryForList("SELECT actor_id,camera_json,rule_json FROM vls_cloud_device_binding WHERE id=? AND "
            + access.where() + " AND deleted_at=0 AND algorithm_id LIKE 'flow:%'", access.forId(id));
        if (rules.isEmpty()) rules = jdbc.queryForList("SELECT actor_id,camera_json FROM vls_cloud_vision_rule WHERE id=? AND "
            + access.where() + " AND deleted_at=0 AND origin='FLOW'", access.forId(id));
        if (rules.size() != 1) throw new ServiceException("流程不存在或无权查看", 403);
        Map<String,Object> rule = rules.get(0);
        JsonNode camera = devices.read(rule.get("camera_json").toString());
        JsonNode plan = rule.get("rule_json") == null ? camera.path("flow") : devices.read(rule.get("rule_json").toString());
        if (CloudDetectionPlan.requiresReview(plan)) CloudDetectionPlan.checkReview(canReview);
        // Even historical previews require the original non-revoked WVP grant. No media lease is acquired.
        try {
            sources.resolve(camera.path("grantId").asText(), access.tenant, CloudAiSources.grantOwner(camera, rule.get("actor_id")));
        } catch (ServiceException denied) {
            if (!CloudCameraPresence.offlineError(denied)) throw denied;
        }
        return access;
    }

    public String preview(String id, Long sample, boolean canReview) {
        CloudDataScope access = access(id, canReview);
        List<String> found = jdbc.queryForList("SELECT detail_json FROM vls_cloud_detection_sample WHERE "
            + access.where() + " AND flow_id=? AND id=? AND finished_at>=?" + (canReview ? "" : " AND needs_review=0"),
            String.class, access.args(id, sample, System.currentTimeMillis()-DAY));
        if (found.size() != 1) return "";
        String slot = devices.read(found.get(0)).path("slot").asText();
        byte[] bytes = previews.read(access, slot);
        return bytes == null ? "" : Base64.getEncoder().encodeToString(bytes);
    }

    public Map<String,Object> list(String id, Long until, Long before, boolean canReview) {
        CloudDataScope access = access(id, canReview);
        long now = System.currentTimeMillis(), end = until == null ? now : Math.min(now, until);
        long cursor = before == null ? Long.MAX_VALUE : before;
        List<Map<String,Object>> rows = jdbc.queryForList("SELECT id,revision,detail_json,finished_at FROM vls_cloud_detection_sample WHERE "
            + access.where() + " AND flow_id=? AND finished_at>=? AND finished_at<=?"
            + " AND (finished_at<? OR id<?)" + (canReview ? "" : " AND needs_review=0")
            + " ORDER BY finished_at DESC,id DESC LIMIT 41", access.args(id, now-DAY, end, end, cursor));
        List<ObjectNode> records = new ArrayList<>();
        Map<String,List<ObjectNode>> slots = new HashMap<>();
        for (Map<String,Object> row : rows) {
            if (records.size() == 40) break;
            ObjectNode detail = (ObjectNode)devices.read(row.get("detail_json").toString());
            detail.put("id", row.get("id").toString()).put("revision", ((Number)row.get("revision")).intValue());
            String slot = detail.path("slot").asText();
            detail.remove("slot");
            if (!slot.isEmpty()) slots.computeIfAbsent(slot, ignored -> new ArrayList<>()).add(detail);
            records.add(detail);
        }
        if (!slots.isEmpty()) {
            String params = String.join(",", Collections.nCopies(slots.size(), "?"));
            List<Object> args = new ArrayList<>(slots.keySet());
            args.add(now - DAY);
            for (Map<String,Object> row : jdbc.queryForList("SELECT preview_slot,preview_at FROM vls_cloud_detection_sample WHERE "
                    + access.where() + " AND preview_slot IN (" + params + ") AND preview_ready=1 AND preview_at>=?", access.args(args.toArray()))) {
                List<ObjectNode> related = slots.get(row.get("preview_slot"));
                if (related == null) continue;
                for (ObjectNode detail : related) detail.put("previewAt", ((Number)row.get("preview_at")).longValue());
            }
        }
        Map<String,Object> response = new LinkedHashMap<>();
        response.put("records", records);
        response.put("more", rows.size() > 40);
        response.put("serverTime", now);
        return response;
    }
}
