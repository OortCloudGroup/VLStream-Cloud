package com.ruoyi.vlstream.test.vlstream.cloudai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.vlstream.test.vlstream.pojo.entity.LlmProvider;
import com.ruoyi.vlstream.test.vlstream.service.LlmReviewManagementService;
import com.ruoyi.vlstream.test.vlstream.service.ModelArtifactObjectStore;
import com.ruoyi.vlstream.test.vlstream.service.VisionCapabilities;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;

/**
 * Flows containing PT weights share the existing GPU group. The other flows use the
 * existing live video reader and lease. Each engine persists its complete, immutable
 * plan inside its rule snapshot, never in the WVP grant or in a browser session.
 */
@Service
@RequiredArgsConstructor
public class CloudFlowService {
    private final JdbcTemplate jdbc;
    private final CloudDeviceService devices;
    private final CloudVisionRules vision;
    private final CloudAiSources sources;
    private final LlmReviewManagementService models;

    public List<Map<String,Object>> providers() {
        List<Map<String,Object>> result = new ArrayList<>();
        for (LlmProvider model : models.listProviders()) {
            String kind = CloudDetectionPlan.kind(model);
            if (kind == null) continue;
            Map<String,Object> option = new LinkedHashMap<>();
            option.put("kind", kind);
            option.put("id", String.valueOf(model.getId()));
            option.put("name", model.getName());
            option.put("modelName", model.getModelName());
            option.put("mediaCapability", VisionCapabilities.mode(model));
            option.put("available", Boolean.TRUE.equals(model.getEnabled()) && Boolean.TRUE.equals(model.getApiKeyConfigured())
                && !Boolean.FALSE.equals(model.getAuthorized()));
            result.add(option);
        }
        return result;
    }

    @SuppressWarnings("unchecked")
    public List<ObjectNode> list(String protocol, String rowId, boolean canReview) {
        CloudDeviceService.rowId(protocol, rowId);
        List<ObjectNode> result = new ArrayList<>();
        for (int page = 1; ; page++) {
            Map<String,Object> batch = devices.bindings(page, 100, canReview, protocol, rowId, true);
            List<Map<String,Object>> rows = (List<Map<String,Object>>) batch.get("records");
            for (Map<String,Object> row : rows) {
                if (canReview || !CloudDetectionPlan.requiresReview((JsonNode) row.get("rule"))) result.add(view(row));
            }
            if (rows.size() < 100 || page * 100L >= ((Number) batch.get("total")).longValue()) break;
        }
        for (Map<String,Object> row : vision.list(true, protocol, rowId)) {
            if (canReview || !CloudDetectionPlan.requiresReview((JsonNode) row.get("rule"))) result.add(view(row));
        }
        return result;
    }

    private ObjectNode view(Map<String,Object> row) {
        ObjectNode result = CloudDetectionPlan.publicPlan((JsonNode) row.get("rule"));
        JsonNode camera = devices.read(devices.write(row.get("camera")));
        ObjectNode safe = result.putObject("camera");
        for (String key : Arrays.asList("protocol","name","deviceRowId","deviceId","streamId","channelName"))
            if (camera.hasNonNull(key)) safe.put(key, camera.path(key).asText());
        for (String key : Arrays.asList("id","state","message","lastCheck","eventId"))
            if (row.get(key) != null) result.put(key, String.valueOf(row.get(key)));
        result.put("enabled", CloudVisionRules.flag(row.get("enabled")));
        if (result.path("enabled").asBoolean() && row.get("nodeName") != null)
            result.put("nodeName", String.valueOf(row.get("nodeName")));
        result.put("revision", ((Number) row.get("revision")).intValue());
        return result;
    }

    @Transactional(rollbackFor = Exception.class)
    public Map<String,Boolean> save(String id, CloudDetectionPlan input, boolean canReview) {
        if (input == null) throw new ServiceException("请先设置检测流程");
        CloudAiConfiguration config = input.validate(id != null, canReview);
        CloudDataScope access = CloudDataScope.current(devices.executionScope());
        String hash = ModelArtifactObjectStore.hash("flow:" + id + ":" + devices.write(input));
        devices.lockOwner(access.tenant, access.actor, access.scope);
        List<String> prior = jdbc.queryForList("SELECT request_hash FROM vls_cloud_device_operation WHERE tenant_id=?"
            + " AND actor_id=? AND scope=? AND id=?", String.class, access.tenant, access.actor, access.scope, input.operationId);
        if (!prior.isEmpty()) {
            if (!hash.equals(prior.get(0))) throw new ServiceException("同一操作编号不能保存不同流程", 409);
            return Collections.singletonMap("accepted", true);
        }
        Map<String,Object> old = id == null ? null : locked(access, id, input.revision, canReview, input.legacyBinding);
        ObjectNode gpu = config.models.isEmpty() ? null : devices.validate(config, true);
        ObjectNode plan = input.freeze(gpu, models);
        if (gpu == null) {
            // Older clients omit this field. An edit must not silently switch an existing camera to dropping clips.
            String mode = input.detectionMode;
            if (mode == null && old != null && old.get("group_id") == null) {
                mode = devices.read((String)old.get("camera_json")).path("flow").path("detectionMode").asText("COMPLETE");
            }
            plan.put("detectionMode", mode == null ? "REALTIME" : mode);
        }
        Set<String> changed = new TreeSet<>();
        String group = gpu == null || !gpu.hasNonNull("nodeId") ? null : devices.ensureGroup(access.tenant, access.actor, access.scope,
            gpu.path("nodeId").asLong(), gpu);
        Set<String> seen = new HashSet<>();
        for (int i = 0; i < input.cameras.size(); i++) {
            JsonNode camera = gpu == null ? sources.owned(input.cameras.get(i)) : gpu.path("cameras").get(i);
            if (!seen.add(CloudDeviceService.cameraKey(camera))) throw new ServiceException("视频源重复");
            String protocol = camera.path("protocol").asText(), rowId = camera.path("deviceRowId").asText();
            devices.includeCamera(access.tenant, access.actor, access.scope, protocol, rowId);
            if (old != null) {
                JsonNode original = devices.read((String) old.get("camera_json"));
                if (!protocol.equals(original.path("protocol").asText()) || !rowId.equals(original.path("deviceRowId").asText()))
                    throw new ServiceException("不能将检测流程移动到另一台摄像机", 409);
                if (old.get("group_id") != null && CloudVisionRules.flag(old.get("enabled"))) changed.add((String) old.get("group_id"));
                // Crossing engines retires the previous rule atomically. Historical events keep its ID.
                if ((old.get("group_id") != null) != (group != null)) {
                    setState(old, false, true);
                    id = null;
                } else if (input.legacyBinding) {
                    // Preserve the binding ID for passage history. Do not apply the old single-review policy twice.
                    jdbc.update("UPDATE vls_cloud_device_binding SET algorithm_id=?,review_provider_id=NULL,review_prompt=NULL"
                        + " WHERE id=? AND tenant_id=? AND scope=?", "flow:" + id.replace("-", "").substring(0, 27),
                        id, access.tenant, access.scope);
                }
            }
            if (group == null) saveDirect(id, access, camera, plan, input.enabled);
            else {
                saveGpu(id, access, camera, plan, input.enabled, group);
                if (input.enabled) changed.add(group);
            }
        }
        for (String affected : changed) {
            devices.aggregate(affected);
            devices.changed(affected);
        }
        jdbc.update("INSERT INTO vls_cloud_device_operation(id,tenant_id,actor_id,scope,request_hash) VALUES(?,?,?,?,?)",
            input.operationId, access.tenant, access.actor, access.scope, hash);
        return Collections.singletonMap("accepted", true);
    }

    private void saveGpu(String id, CloudDataScope access, JsonNode camera, ObjectNode plan, boolean enabled, String group) {
        String key = CloudDeviceService.cameraKey(camera);
        if (id == null) {
            String generated = UUID.randomUUID().toString();
            String algorithmId = "flow:" + generated.replace("-", "").substring(0, 27);
            jdbc.update("INSERT INTO vls_cloud_device_binding(id,tenant_id,actor_id,scope,group_id,camera_key,algorithm_id,"
                + "camera_json,rule_json,enabled) VALUES(?,?,?,?,?,?,?,?,?,?)", generated, access.tenant, access.actor,
                access.scope, group, key, algorithmId, camera.toString(), plan.toString(), enabled);
        } else {
            jdbc.update("UPDATE vls_cloud_device_binding SET actor_id=?,group_id=?,camera_key=?,camera_json=?,rule_json=?,"
                + "enabled=?,revision=revision+1 WHERE id=? AND tenant_id=? AND scope=?", access.actor, group, key,
                camera.toString(), plan.toString(), enabled, id, access.tenant, access.scope);
        }
    }

    private void saveDirect(String id, CloudDataScope access, JsonNode camera, ObjectNode plan, boolean enabled) {
        ObjectNode snapshot = ((ObjectNode) camera).deepCopy();
        snapshot.set("flow", plan);
        JsonNode first = plan.path("steps").get(0);
        String state = enabled ? "QUEUED" : "DISABLED";
        if (id == null) {
            String generated = UUID.randomUUID().toString();
            jdbc.update("INSERT INTO vls_cloud_vision_rule(id,tenant_id,actor_id,scope,protocol,device_row_id,camera_json,"
                + "fingerprint,provider_id,model_name,prompt,change_only,interval_seconds,origin,enabled,state,input_mode)"
                + " VALUES(?,?,?,?,?,?,?,?,?,?,?,0,0,'FLOW',?,?,'FLOW')", generated, access.tenant, access.actor, access.scope,
                camera.path("protocol").asText(), camera.path("deviceRowId").asLong(), snapshot.toString(),
                ModelArtifactObjectStore.hash("flow:" + generated), first.path("providerId").asLong(),
                first.path("modelName").asText(), plan.path("name").asText(), enabled, state);
        } else {
            jdbc.update("UPDATE vls_cloud_vision_rule SET actor_id=?,camera_json=?,provider_id=?,model_name=?,prompt=?,"
                + "enabled=?,state=?,revision=revision+1,matched=0,message=NULL,last_check=NULL,retry_at=0,missed_windows=0,"
                + "delay_seconds=0 WHERE id=? AND tenant_id=? AND scope=?", access.actor, snapshot.toString(),
                first.path("providerId").asLong(), first.path("modelName").asText(), plan.path("name").asText(),
                enabled, state, id, access.tenant, access.scope);
        }
    }

    private Map<String,Object> locked(CloudDataScope access, String id, Integer revision, boolean canReview, boolean legacy) {
        List<Map<String,Object>> rows = jdbc.queryForList("SELECT * FROM vls_cloud_device_binding WHERE id=? AND "
            + access.where() + (legacy ? " AND algorithm_id NOT LIKE 'flow:%'" : " AND algorithm_id LIKE 'flow:%'")
            + " AND deleted_at=0 FOR UPDATE", access.forId(id));
        if (rows.isEmpty() && !legacy) {
            rows = jdbc.queryForList("SELECT * FROM vls_cloud_vision_rule WHERE id=? AND " + access.where()
                + " AND origin='FLOW' AND deleted_at=0 FOR UPDATE", access.forId(id));
        }
        if (rows.size() != 1) throw new ServiceException("流程不存在或无权访问", 403);
        Map<String,Object> row = rows.get(0);
        if (revision == null || ((Number) row.get("revision")).intValue() != revision)
            throw new ServiceException("流程已变更，请刷新后操作", 409);
        JsonNode plan = row.get("group_id") == null ? devices.read((String)row.get("camera_json")).path("flow")
            : devices.read((String)row.get("rule_json"));
        if (CloudDetectionPlan.requiresReview(plan) || row.get("review_provider_id") != null)
            CloudDetectionPlan.checkReview(canReview);
        return row;
    }

    @Transactional(rollbackFor = Exception.class)
    public void change(String id, int revision, boolean enabled, boolean delete, boolean canReview) {
        CloudDataScope access = CloudDataScope.current(devices.executionScope());
        devices.lockOwner(access.tenant, access.actor, access.scope);
        Map<String,Object> row = locked(access, id, revision, canReview, false);
        if (!delete && enabled == CloudVisionRules.flag(row.get("enabled"))) return;
        if (enabled) {
            JsonNode camera = devices.read((String) row.get("camera_json"));
            devices.includeCamera(access.tenant, access.actor, access.scope, camera.path("protocol").asText(), camera.path("deviceRowId").asText());
            JsonNode plan = row.get("group_id") == null ? camera.path("flow") : devices.read((String) row.get("rule_json"));
            for (JsonNode step : plan.path("steps"))
                if (!"SMALL".equals(step.path("kind").asText()))
                    for (JsonNode member : FlowNode.members(step)) CloudFlowModels.resolve(models, member);
            if (plan.path("weights").size() != 0) {
                activate(access, row, camera, (ObjectNode)plan);
                return;
            }
        }
        setState(row, enabled, delete);
        String group = (String) row.get("group_id");
        if (group != null && (enabled || CloudVisionRules.flag(row.get("enabled")))) {
            devices.aggregate(group);
            devices.changed(group);
        }
    }

    /** Disabled drafts have no assigned GPU. On each activation validate the exact saved
     * artefacts and select idle resources for the current operator, preserving the WVP grant. */
    private void activate(CloudDataScope access, Map<String,Object> row, JsonNode camera, ObjectNode plan) {
        String owner = CloudAiSources.grantOwner(camera, row.get("actor_id"));
        ObjectNode source = ((ObjectNode)sources.owned(camera.path("grantId").asText(), access.tenant, owner)).deepCopy();
        if (!CloudDeviceService.cameraKey(source).equals(CloudDeviceService.cameraKey(camera)))
            throw new ServiceException("视频源已变化，请重新选择摄像机", 409);
        if (!access.actor.equals(owner)) source.put("_grantOwner", owner);
        CloudAiConfiguration request = new CloudAiConfiguration();
        request.sampleFps = plan.path("sampleFps").asDouble();
        request.preSeconds = plan.path("preSeconds").asInt();
        request.postSeconds = plan.path("postSeconds").asInt();
        for (JsonNode weight : plan.path("weights")) {
            CloudAiConfiguration.ModelRule rule = new CloudAiConfiguration.ModelRule();
            rule.modelId = Long.valueOf(weight.path("modelId").asText());
            request.models.add(rule);
        }
        ObjectNode gpu = devices.reviewWeights(request);
        for (int i = 0; i < request.models.size(); i++) {
            JsonNode prior = plan.path("weights").get(i), next = gpu.path("models").get(i);
            boolean deferred = prior.path("deferredPreset").asBoolean() && !prior.has("sha256")
                && "0".equals(prior.path("modelId").asText()) && "0".equals(next.path("modelId").asText())
                && CloudDevicePreset.ALGORITHM_ID.equals(next.path("algorithmId").asText()) && CloudDevicePreset.validArtifact(next);
            if ((!deferred && !prior.path("sha256").equals(next.path("sha256"))) || !prior.path("labels").equals(next.path("labels"))
                    || !prior.path("annotationType").asText("object_detection").equals(next.path("annotationType").asText("object_detection")))
                throw new ServiceException("已选模型的文件或类别已变化，请编辑流程重新确认", 409);
        }
        plan.put("nodeId", gpu.path("nodeId").asText()).put("nodeName", gpu.path("nodeName").asText());
        plan.set("weights", gpu.path("models"));
        String group = devices.ensureGroup(access.tenant, access.actor, access.scope, gpu.path("nodeId").asLong(), gpu);
        String id = (String)row.get("id");
        if (row.get("group_id") == null) {
            setState(row, false, true);
            id = null;
        }
        saveGpu(id, access, source, plan, true, group);
        devices.aggregate(group);
        devices.changed(group);
    }

    private void setState(Map<String,Object> row, boolean enabled, boolean delete) {
        long deletedAt = delete ? System.currentTimeMillis() : 0;
        if (row.get("group_id") != null) {
            jdbc.update("UPDATE vls_cloud_device_binding SET enabled=?,deleted_at=?,revision=revision+1 WHERE id=? AND tenant_id=? AND scope=?",
                enabled, deletedAt, row.get("id"), row.get("tenant_id"), row.get("scope"));
        } else {
            jdbc.update("UPDATE vls_cloud_vision_rule SET enabled=?,deleted_at=?,revision=revision+1,matched=0,retry_at=0,"
                + "state=?,message=NULL WHERE id=? AND tenant_id=? AND scope=?", enabled, deletedAt, enabled ? "QUEUED" : "DISABLED",
                row.get("id"), row.get("tenant_id"), row.get("scope"));
        }
    }
}
