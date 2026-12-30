package com.ruoyi.vlstream.test.vlstream.cloudai;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.JsonNode;
import com.ruoyi.vlstream.test.vlstream.config.VlsLlmReviewProperties;
import com.ruoyi.vlstream.test.vlstream.service.LlmReviewManagementService;
import org.apache.commons.lang3.StringUtils;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.common.helper.LoginHelper;
import com.ruoyi.common.helper.TenantContextHolder;
import com.ruoyi.vlstream.test.vlstream.compute.*;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.time.Instant;
import java.util.*;

@Service
@RequiredArgsConstructor
public class CloudDeviceService {
    public static final Set<String> TERMINAL = new HashSet<>(Arrays.asList("COMPLETED", "CANCELLED", "FAILED", "SKIPPED"));
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;
    private final ComputeNodeService nodes;
    private final ConfiguredComputeRegistry configured;
    private final ComputeSharedQueueService queue;
    private final CloudAiSources sources;
    private final CloudAiModels models;
    private final VlsLlmReviewProperties reviewProperties;
    private final LlmReviewManagementService reviewManagement;
    private final ComputeHealthRefreshService health;

    @org.springframework.beans.factory.annotation.Value("${token.tenant-type:single}")
    private String executionMode;
    String executionScope() {
        String executionEnvironment = queue.executionEnvironment();
        if (executionEnvironment == null || !executionEnvironment.matches("[A-Za-z0-9_-]{1,64}")
                || !("single".equals(executionMode) || "multi".equals(executionMode)))
            throw new ServiceException("云端检测执行环境标识未配置");
        return executionEnvironment + ":" + executionMode;
    }

    private static boolean freeSelf(ComputeNode node) {
        return ("FREE".equals(node.getBillingType()) && "self".equalsIgnoreCase(node.getProvider()))
            || (node.isSelfServiceNode() && !"POINTS".equals(node.getBillingType()));
    }
    void requireRunAdmission(ObjectNode snapshot) {
        ComputeNode node = configured.requireRunAdmission(snapshot.path("nodeId").asLong(), snapshot.path("resource"));
        if (node != null && node.isPlatformCatalogManaged()) snapshot.set("resource", json.valueToTree(configured.snapshot(node)));
    }
    private ComputeNode usable(Long nodeId, boolean ready) {
        if (nodeId == null) throw new ServiceException("请选择自有GPU");
        nodeId = configured.canonicalId(nodeId);
        ComputeNode node = nodes.get(nodeId);
        if (!freeSelf(node)) throw new ServiceException("本期云端检测仅使用自有／公司GPU");
        if (!queue.isShared(node) && !nodes.canUsePrivate(node)) throw new ServiceException("无权使用此GPU", 403);
        if (queue.isShared(node) && queue.viewer().isEmpty()) throw new ServiceException("缺少共享GPU执行身份", 403);
        return ready ? nodes.requireReady(nodeId) : node;
    }

    public ObjectNode checkEnvironment(Long nodeId) {
        tenant();
        actor();
        ComputeNode node = usable(nodeId, false);
        ObjectNode result = json.createObjectNode().put("ready", false);
        if (!node.isEnabled() || !node.isCatalogAdmissionAllowed() || node.isConfigurationMigrationPending()
                || node.isConfigurationReplaced() || node.getPowerOperationId() != null) return result;
        try {
            health.refreshForDetection(node, candidate -> CloudDevicePreset.choice(json, candidate).path("available").asBoolean());
            // The check may have raced a configuration change. Read the current admission and
            // proof again, exactly as saving a binding will, and expose no connection information.
            ComputeNode current = usable(nodeId, true);
            result.put("ready", true);
            result.set("preset", CloudDevicePreset.choice(json, current));
        } catch (ServiceException e) {
            if (Integer.valueOf(401).equals(e.getCode()) || Integer.valueOf(403).equals(e.getCode())) throw e;
            // In use, under maintenance, or lacking valid evidence. A later check can recover.
        }
        return result;
    }

    public List<ObjectNode> modelChoices(Long nodeId) {
        tenant();
        actor();
        ComputeNode node = usable(nodeId, false);
        List<ObjectNode> choices = new ArrayList<>();
        choices.add(CloudDevicePreset.choice(json, node));
        choices.addAll(models.choices(node));
        return choices;
    }

    private ObjectNode validate(CloudAiConfiguration input) {
        input.name = "云端算法配置"; if (input.description != null && input.description.length() > 1000) throw new ServiceException("说明最多1000字");
        if (input.cameras == null || input.cameras.isEmpty() || input.cameras.size() > 20) throw new ServiceException("请选择1至20路摄像机");
        if (input.models == null || input.models.isEmpty() || input.models.size() > 16) throw new ServiceException("请选择1至16个算法模型");
        if (input.preSeconds < 0 || input.preSeconds > 60 || input.postSeconds < 1 || input.postSeconds > 120)
            throw new ServiceException("录像前段支持0至60秒，后段支持1至120秒");
        if (!Double.isFinite(input.sampleFps) || input.sampleFps < 0.2 || input.sampleFps > 30) throw new ServiceException("检测频率须在0.2至30帧/秒之间");
        ComputeNode node = usable(input.nodeId, true);
        ObjectNode snapshot = json.valueToTree(input); snapshot.put("nodeId", String.valueOf(node.getId())); snapshot.put("nodeName", node.getName());
        snapshot.set("resource", json.valueToTree(configured.snapshot(node)));
        snapshot.put("queueOwner", queue.isShared(node) ? queue.viewer() : "");
        snapshot.put("shared", queue.isShared(node));
        snapshot.put("managementOwner", node.getManagementOwnerSubject());
        ArrayNode cameras = json.createArrayNode(), rules = json.createArrayNode(); Set<String> identities = new HashSet<>(), algorithms = new HashSet<>();
        for (String grantId : input.cameras) {
            JsonNode source = sources.owned(grantId);
            String identity = source.path("protocol").asText() + ":" + source.path("deviceRowId").asText() + ":" + source.path("streamId").asText();
            if (!identities.add(identity)) throw new ServiceException("不能重复选择相同摄像机视频源");
            cameras.add(source);
        }
        for (CloudAiConfiguration.ModelRule rule : input.models) {
            if (!Double.isFinite(rule.confidence) || rule.confidence <= 0 || rule.confidence > 1 || rule.reportInterval < 1 || rule.reportInterval > 86400)
                throw new ServiceException("置信度须大于0且不超过1，上报间隔须为1至86400秒");
            ObjectNode fixed = Long.valueOf(CloudDevicePreset.MODEL_ID).equals(rule.modelId)
                ? CloudDevicePreset.snapshot(json, node) : models.snapshot(rule.modelId, node);
            if (!algorithms.add(fixed.path("algorithmId").asText())) throw new ServiceException("同一算法只选择一个固定模型版本");
            if (rule.classes == null) rule.classes = new ArrayList<>();
            for (Integer category : rule.classes) if (category == null || !fixed.path("labels").has(String.valueOf(category))) throw new ServiceException("告警类别不属于所选模型");
            fixed.put("confidence", rule.confidence); fixed.put("reportInterval", rule.reportInterval); fixed.set("classes", json.valueToTree(new TreeSet<>(rule.classes)));
            rules.add(fixed);
        }
        snapshot.set("cameras", cameras); snapshot.set("models", rules);
        snapshot.put("executionScope", executionScope());
        return snapshot;
    }

    private static String tenant() { return CloudAiService.tenant(); }
    private static String actor() { return CloudAiService.actor(); }
    JsonNode read(String value) { try { return json.readTree(value); } catch (Exception e) { throw new ServiceException("云端配置数据异常"); } }
    String write(Object value) { try { return json.writeValueAsString(value); } catch (Exception e) { throw new ServiceException("云端配置序列化失败"); } }
    public static class Batch {
        public String operationId;
        public CloudAiConfiguration config;
        public Map<String,Integer> updates = new HashMap<>();
        // Omitted keys preserve the settings of existing camera/algorithm pairs.
        @JsonInclude(JsonInclude.Include.NON_EMPTY)
        public Map<String, Review> reviews;
    }
    public static class Review {
        public Boolean enabled;
        public Long providerId;
        public String promptTemplate;
    }
    public static class ReviewBatch {
        public Map<String, Integer> revisions;
        public Review review;
    }

    private void validateReview(Review review) {
        if (review == null || review.enabled == null) throw new ServiceException("请选择复核开关状态");
        if (!review.enabled) return;
        if (!Boolean.TRUE.equals(reviewProperties.getEnabled())) throw new ServiceException("当前环境的大模型复核服务未启用");
        if (review.providerId == null) throw new ServiceException("请选择复核模型");
        if (StringUtils.length(review.promptTemplate) > 2000) throw new ServiceException("补充提示词不能超过 2000 字");
        reviewManagement.requireVisual(review.providerId);
    }

    // Review happens on the server after evidence arrives. It never restarts a running GPU group.
    @Transactional(rollbackFor = Exception.class)
    public void changeReviews(ReviewBatch request) {
        if (request == null || request.revisions == null || request.revisions.isEmpty() || request.revisions.size() > 20)
            throw new ServiceException("请选择 1 至 20 条算法配置");
        String tenant = tenant(), actor = actor(), scope = executionScope();
        validateReview(request.review);
        jdbc.queryForList("SELECT tenant_id FROM vls_cloud_device_owner WHERE tenant_id=? AND actor_id=? AND scope=? FOR UPDATE",
            tenant, actor, scope);
        for (Map.Entry<String,Integer> target : new TreeMap<>(request.revisions).entrySet()) {
            if (!target.getKey().matches("[a-f0-9-]{36}") || target.getValue() == null || target.getValue() < 1)
                throw new ServiceException("请提供有效的算法配置及版本");
            Review review = request.review;
            int count = jdbc.update("UPDATE vls_cloud_device_binding SET review_provider_id=?,review_prompt=?,revision=revision+1 "
                    + "WHERE id=? AND tenant_id=? AND actor_id=? AND scope=? AND deleted_at=0 AND revision=?",
                review.enabled ? review.providerId : null, review.enabled ? StringUtils.trimToNull(review.promptTemplate) : null,
                target.getKey(), tenant, actor, scope, target.getValue());
            if (count != 1) throw new ServiceException("配置已变更或无权操作，请刷新后重试", 409);
        }
    }

    public static class CameraRef {
        public String protocol;
        public String id;
    }

    private static final Set<String> CAMERA_PROTOCOLS = new HashSet<>(Arrays.asList(
        "VLSTREAM", "ONVIF", "RTSP", "CUSTOM", "GB28181", "ISUP", "EHOME", "DAHUA"));

    private static long rowId(String protocol, String id) {
        if (CAMERA_PROTOCOLS.contains(protocol) && id != null && id.matches("[1-9][0-9]{0,18}")) {
            try { return Long.parseLong(id); } catch (NumberFormatException ignored) { /* outside WVP's ID range */ }
        }
        throw new ServiceException("摄像机协议或标识无效", 400);
    }

    void lockOwner(String tenant, String actor, String scope) {
        jdbc.update("INSERT IGNORE INTO vls_cloud_device_owner(tenant_id,actor_id,scope) VALUES(?,?,?)",tenant,actor,scope);
        jdbc.queryForMap("SELECT * FROM vls_cloud_device_owner WHERE tenant_id=? AND actor_id=? AND scope=? FOR UPDATE",tenant,actor,scope);
    }

    public List<Map<String,Object>> managedCameras() {
        return jdbc.queryForList("SELECT protocol, CAST(device_row_id AS CHAR) AS id FROM vls_cloud_managed_camera "
            + "WHERE tenant_id=? AND actor_id=? AND scope=? ORDER BY added_at DESC,protocol,device_row_id",
            tenant(), actor(), executionScope());
    }

    void includeCamera(String tenant, String actor, String scope, String protocol, String id) {
        jdbc.update("INSERT IGNORE INTO vls_cloud_managed_camera(tenant_id,actor_id,scope,protocol,device_row_id) VALUES(?,?,?,?,?)",
            tenant, actor, scope, protocol, rowId(protocol, id));
    }

    @Transactional(rollbackFor = Exception.class)
    public void addCameras(List<CameraRef> cameras) {
        if (cameras == null || cameras.isEmpty() || cameras.size() > 20 || cameras.contains(null))
            throw new ServiceException("请选择 1 至 20 台摄像机", 400);
        String tenant = tenant(), actor = actor(), scope = executionScope();
        lockOwner(tenant, actor, scope);
        for (CameraRef camera : cameras) includeCamera(tenant, actor, scope, camera.protocol, camera.id);
    }

    @Transactional(rollbackFor = Exception.class)
    public void removeCamera(String protocol, String id) {
        long deviceRowId = rowId(protocol, id);
        String tenant = tenant(), actor = actor(), scope = executionScope();
        lockOwner(tenant, actor, scope);
        Integer enabled = jdbc.queryForObject("SELECT COUNT(*) FROM vls_cloud_device_binding "
            + "WHERE tenant_id=? AND actor_id=? AND scope=? AND enabled=1 AND deleted_at=0 "
            + "AND JSON_UNQUOTE(JSON_EXTRACT(camera_json,'$.protocol'))=? "
            + "AND JSON_UNQUOTE(JSON_EXTRACT(camera_json,'$.deviceRowId'))=?",
            Integer.class, tenant, actor, scope, protocol, id);
        if (enabled != null && enabled > 0)
            throw new ServiceException("请先在「已配置算法」中停用这台摄像机的所有算法", 409);
        // A disabled or reassigned binding may still be running in its previous GPU group.
        List<String> snapshots = jdbc.queryForList("SELECT r.snapshot_json FROM vls_cloud_device_group g "
            + "JOIN vls_cloud_device_run r ON r.id=g.run_id WHERE g.tenant_id=? AND g.actor_id=? AND g.scope=? "
            + "AND r.state NOT IN ('COMPLETED','CANCELLED','FAILED','SKIPPED')", String.class, tenant, actor, scope);
        for (String snapshot : snapshots) {
            for (JsonNode camera : read(snapshot).path("cameras")) {
                if (protocol.equals(camera.path("protocol").asText()) && id.equals(camera.path("deviceRowId").asText()))
                    throw new ServiceException("摄像机检测正在停止，请稍后再移出", 409);
            }
        }
        Integer live = jdbc.queryForObject("SELECT COUNT(*) FROM vls_cloud_vision_rule WHERE tenant_id=? AND actor_id=? "
            + "AND scope=? AND protocol=? AND device_row_id=? AND ((enabled=1 AND deleted_at=0) OR lease_until>?)",
            Integer.class, tenant, actor, scope, protocol, deviceRowId, System.currentTimeMillis());
        if (live != null && live > 0)
            throw new ServiceException("请先停用大模型检测，并等待检测结束", 409);
        jdbc.update("DELETE FROM vls_cloud_managed_camera WHERE tenant_id=? AND actor_id=? AND scope=? AND protocol=? AND device_row_id=?",
            tenant, actor, scope, protocol, deviceRowId);
    }

    private static String cameraKey(JsonNode camera) {
        return com.ruoyi.vlstream.test.vlstream.service.ModelArtifactObjectStore.hash(camera.path("protocol").asText()+":"+camera.path("deviceRowId").asText()+":"+camera.path("streamId").asText());
    }
    @Transactional(rollbackFor=Exception.class)
    public Map<String,Object> apply(Batch input) {
        if(input==null || input.operationId==null || !input.operationId.matches("[a-f0-9-]{36}") || input.config==null) throw new ServiceException("批量请求无效");
        String tenant=tenant(),actor=actor(),scope=executionScope();
        String request;
        try { request=json.writeValueAsString(input); } catch(Exception e) { throw new ServiceException("批量请求无效"); }
        String hash=com.ruoyi.vlstream.test.vlstream.service.ModelArtifactObjectStore.hash(request);
        lockOwner(tenant, actor, scope);
        List<Map<String,Object>> prior=jdbc.queryForList("SELECT * FROM vls_cloud_device_operation WHERE tenant_id=? AND actor_id=? AND scope=? AND id=?",tenant,actor,scope,input.operationId);
        if(!prior.isEmpty()) {
            if(!hash.equals(prior.get(0).get("request_hash"))) throw new ServiceException("同一操作编号不能提交不同配置",409);
            return Collections.singletonMap("accepted",true);
        }
        ObjectNode config=validate(input.config);
        if (input.reviews != null && !input.reviews.isEmpty()) {
            Set<String> selected = new HashSet<>();
            for (JsonNode model : config.path("models")) selected.add(model.path("modelId").asText());
            if (!selected.containsAll(input.reviews.keySet())) throw new ServiceException("复核设置与所选算法不匹配");
            for (Review review : input.reviews.values()) validateReview(review);
        }
        List<Map<String,Object>> conflicts=new ArrayList<>();
        for(JsonNode camera:config.path("cameras")) for(JsonNode model:config.path("models")) {
            List<Map<String,Object>> existing=jdbc.queryForList("SELECT id,revision FROM vls_cloud_device_binding WHERE tenant_id=? AND actor_id=? AND scope=? AND camera_key=? AND algorithm_id=? AND deleted_at=0",tenant,actor,scope,cameraKey(camera),model.path("algorithmId").asText());
            if(!existing.isEmpty()) {
                Map<String,Object> old=existing.get(0);
                if(input.updates==null || !Objects.equals(input.updates.get(String.valueOf(old.get("id"))),((Number)old.get("revision")).intValue())) {
                    Map<String,Object> conflict=new LinkedHashMap<>(old); conflict.put("camera",camera.path("name").asText()); conflict.put("model",model.path("name").asText()); conflicts.add(conflict);
                }
            }
        }
        if(!conflicts.isEmpty()) return Collections.singletonMap("conflicts",conflicts);
        for (JsonNode camera : config.path("cameras"))
            includeCamera(tenant, actor, scope, camera.path("protocol").asText(), camera.path("deviceRowId").asText());
        long node=config.path("nodeId").asLong();
        String group=ensureGroup(tenant,actor,scope,node,config);
        Set<String> changed = new TreeSet<>();
        if (input.config.enabled) changed.add(group);
        for(JsonNode camera:config.path("cameras")) for(JsonNode model:config.path("models")) {
            List<Map<String,Object>> existing=jdbc.queryForList("SELECT id,group_id,rule_json,enabled FROM vls_cloud_device_binding WHERE tenant_id=? AND actor_id=? AND scope=? AND camera_key=? AND algorithm_id=? AND deleted_at=0",tenant,actor,scope,cameraKey(camera),model.path("algorithmId").asText());
            ObjectNode rule=((ObjectNode)model).deepCopy();rule.put("sampleFps",input.config.sampleFps);rule.put("preSeconds",input.config.preSeconds);rule.put("postSeconds",input.config.postSeconds);
            String bindingId = existing.isEmpty() ? UUID.randomUUID().toString() : String.valueOf(existing.get(0).get("id"));
            if(existing.isEmpty()) jdbc.update("INSERT INTO vls_cloud_device_binding(id,tenant_id,actor_id,scope,group_id,camera_key,algorithm_id,camera_json,rule_json,enabled) VALUES(?,?,?,?,?,?,?,?,?,?)",bindingId,tenant,actor,scope,group,cameraKey(camera),model.path("algorithmId").asText(),camera.toString(),rule.toString(),input.config.enabled);
            else {
                Map<String,Object> old = existing.get(0);
                retainLine(read(String.valueOf(old.get("rule_json"))), rule);
                if (bindingEnabled(old)) changed.add(String.valueOf(old.get("group_id")));
                jdbc.update("UPDATE vls_cloud_device_binding SET group_id=?,camera_json=?,rule_json=?,enabled=?,revision=revision+1 WHERE id=?",
                    group,camera.toString(),rule.toString(),input.config.enabled,bindingId);
            }
            Review review = input.reviews == null ? null : input.reviews.get(model.path("modelId").asText());
            if (review != null) {
                jdbc.update("UPDATE vls_cloud_device_binding SET review_provider_id=?,review_prompt=? WHERE id=? AND tenant_id=? AND actor_id=? AND scope=?",
                    review.enabled ? review.providerId : null, review.enabled ? StringUtils.trimToNull(review.promptTemplate) : null,
                    bindingId, tenant, actor, scope);
            }
        }
        for(String id:changed) changed(id);
        // Enforce aggregate capacity as well as per-batch limits, before committing any change.
        for(String id:changed) aggregate(id);
        jdbc.update("INSERT INTO vls_cloud_device_operation(id,tenant_id,actor_id,scope,request_hash) VALUES(?,?,?,?,?)",input.operationId,tenant,actor,scope,hash);
        return Collections.singletonMap("accepted",true);
    }
    static void retainLine(JsonNode previous, ObjectNode next) {
        if (!previous.hasNonNull("lineCrossing")) return;
        JsonNode line = previous.path("lineCrossing");
        checkPassageClass(previous, next, line);
        for (JsonNode zone : line.path("zones")) checkPassageClass(previous, next, zone);
        next.set("lineCrossing", CloudPassageRules.validate(line, next.path("labels")));
    }

    private static void checkPassageClass(JsonNode previous, JsonNode next, JsonNode rule) {
        String id = rule.path("classId").asText();
        if (!previous.path("labels").path(id).equals(next.path("labels").path(id)))
            throw new ServiceException("新模型的通行目标类别已变化，请先关闭该摄像机的通行规则，再按新模型重新配置");
    }

    @Transactional(rollbackFor = Exception.class)
    public void setLine(String bindingId, int revision, JsonNode line) {
        String tenant = tenant(), actor = actor(), scope = executionScope();
        jdbc.queryForList("SELECT tenant_id FROM vls_cloud_device_owner WHERE tenant_id=? AND actor_id=? AND scope=? FOR UPDATE",
            tenant, actor, scope);
        List<Map<String,Object>> rows = jdbc.queryForList("SELECT group_id,revision,rule_json,enabled FROM vls_cloud_device_binding "
            + "WHERE id=? AND tenant_id=? AND actor_id=? AND scope=? AND deleted_at=0 FOR UPDATE", bindingId, tenant, actor, scope);
        if (rows.isEmpty()) throw new ServiceException("配置不存在或无权操作", 403);
        Map<String,Object> binding = rows.get(0);
        if (((Number)binding.get("revision")).intValue() != revision) throw new ServiceException("配置已变更，请刷新后操作", 409);
        ObjectNode rule = (ObjectNode)read(String.valueOf(binding.get("rule_json")));
        if (line.isNull()) {
            if (rule.remove("lineCrossing") == null) return;
        } else {
            ObjectNode validated = CloudPassageRules.validate(line, rule.path("labels"));
            if (validated.equals(rule.get("lineCrossing"))) return;
            rule.set("lineCrossing", validated);
        }
        jdbc.update("UPDATE vls_cloud_device_binding SET rule_json=?,revision=revision+1 WHERE id=?", rule.toString(), bindingId);
        if (bindingEnabled(binding))
            changed(String.valueOf(binding.get("group_id")));
    }

    private static boolean bindingEnabled(Map<String, Object> binding) {
        return Boolean.TRUE.equals(binding.get("enabled")) || "1".equals(String.valueOf(binding.get("enabled")));
    }

    private String ensureGroup(String tenant,String actor,String scope,long node,ObjectNode config) {
        List<String> ids=jdbc.queryForList("SELECT id FROM vls_cloud_device_group WHERE tenant_id=? AND actor_id=? AND scope=? AND node_id=?",String.class,tenant,actor,scope,node);
        String id=ids.isEmpty()?UUID.randomUUID().toString():ids.get(0);
        ObjectNode resource=config.deepCopy();resource.remove(Arrays.asList("cameras","models"));
        if(ids.isEmpty()) jdbc.update("INSERT INTO vls_cloud_device_group(id,tenant_id,actor_id,scope,node_id,resource_json) VALUES(?,?,?,?,?,?)",id,tenant,actor,scope,node,resource.toString());
        else if (config.path("enabled").asBoolean()) jdbc.update("UPDATE vls_cloud_device_group SET resource_json=? WHERE id=?",resource.toString(),id);
        return id;
    }
    private void changed(String group) {
        jdbc.update("UPDATE vls_cloud_device_group SET revision=revision+1,retry_at=0 WHERE id=?",group);
        jdbc.update("UPDATE vls_cloud_device_run SET cancel_requested=1,message='配置已变更，正在收尾并重新应用' WHERE scene_id=? AND state NOT IN ('COMPLETED','FAILED','CANCELLED','SKIPPED')",group);
    }
    @Transactional(rollbackFor=Exception.class)
    public void enabled(String id,int revision,boolean enabled) {
        String tenant=tenant(),actor=actor(),scope=executionScope();
        jdbc.queryForMap("SELECT * FROM vls_cloud_device_owner WHERE tenant_id=? AND actor_id=? AND scope=? FOR UPDATE",tenant,actor,scope);
        List<Map<String,Object>> rows=jdbc.queryForList("SELECT * FROM vls_cloud_device_binding WHERE id=? AND tenant_id=? AND actor_id=? AND scope=? AND deleted_at=0 FOR UPDATE",id,tenant,actor,scope);
        if(rows.isEmpty()) throw new ServiceException("配置不存在或无权操作",403);
        Map<String,Object> row=rows.get(0);if(((Number)row.get("revision")).intValue()!=revision) throw new ServiceException("配置已变更，请刷新后操作",409);
        if (enabled) {
            JsonNode camera = read(String.valueOf(row.get("camera_json")));
            includeCamera(tenant, actor, scope, camera.path("protocol").asText(), camera.path("deviceRowId").asText());
        }
        jdbc.update("UPDATE vls_cloud_device_binding SET enabled=?,revision=revision+1 WHERE id=?",enabled,id);
        aggregate(String.valueOf(row.get("group_id")));
        changed(String.valueOf(row.get("group_id")));
    }

    @Transactional(rollbackFor = Exception.class)
    public void deleteBinding(String id, int revision) {
        String tenant = tenant(), actor = actor(), scope = executionScope();
        lockOwner(tenant, actor, scope);
        List<Map<String,Object>> rows = jdbc.queryForList("SELECT id,group_id,camera_key,algorithm_id,enabled,revision FROM vls_cloud_device_binding "
            + "WHERE id=? AND tenant_id=? AND actor_id=? AND scope=? AND deleted_at=0 FOR UPDATE", id, tenant, actor, scope);
        if (rows.isEmpty()) throw new ServiceException("配置不存在或无权操作", 403);
        Map<String,Object> row = rows.get(0);
        if (((Number) row.get("revision")).intValue() != revision) throw new ServiceException("配置已变更，请刷新后操作", 409);
        Long previous = jdbc.queryForObject("SELECT COALESCE(MAX(deleted_at),0) FROM vls_cloud_device_binding "
            + "WHERE tenant_id=? AND actor_id=? AND scope=? AND camera_key=? AND algorithm_id=?",
            Long.class, tenant, actor, scope, row.get("camera_key"), row.get("algorithm_id"));
        long deletedAt = Math.max(System.currentTimeMillis(), (previous == null ? 0L : previous) + 1L);
        jdbc.update("UPDATE vls_cloud_device_binding SET deleted_at=?,enabled=0,revision=revision+1 WHERE id=?", deletedAt, id);
        if (bindingEnabled(row)) {
            String groupId = String.valueOf(row.get("group_id"));
            aggregate(groupId);
            changed(groupId);
        }
    }

    public Map<String,Object> page(int page,int size,boolean canReview) {
        size=Math.min(100,Math.max(1,size));String tenant=tenant(),actor=actor(),scope=executionScope();
        List<Map<String,Object>> rows=jdbc.queryForList("SELECT b.*,g.node_id,g.resource_json,g.revision AS desired_revision,r.snapshot_json,r.cancel_requested,r.state,r.message,r.detail_json FROM vls_cloud_device_binding b JOIN vls_cloud_device_group g ON g.id=b.group_id LEFT JOIN vls_cloud_device_run r ON r.id=g.run_id WHERE b.tenant_id=? AND b.actor_id=? AND b.scope=? AND b.deleted_at=0 ORDER BY b.create_time DESC,b.id LIMIT ? OFFSET ?",tenant,actor,scope,size,(Math.max(1,page)-1L)*size);
        for(Map<String,Object> row:rows) {
            row.put("camera",read(String.valueOf(row.remove("camera_json"))));ObjectNode rule=(ObjectNode)read(String.valueOf(row.remove("rule_json")));rule.remove(Arrays.asList("path","sha256","size"));row.put("rule",rule);
            row.put("campusRules", CloudCampusRules.choices(rule.path("labels")));
            Object providerId = row.remove("review_provider_id"), prompt = row.remove("review_prompt");
            row.put("reviewEnabled", providerId != null);
            if (canReview) {
                row.put("reviewProviderId", providerId == null ? null : providerId.toString());
                row.put("reviewPrompt", prompt);
            }
            row.put("nodeName",read(String.valueOf(row.remove("resource_json"))).path("nodeName").asText());
            boolean enabled = bindingEnabled(row);
            row.put("enabled",enabled);
            JsonNode running = row.get("snapshot_json") == null ? json.createObjectNode() : read(String.valueOf(row.get("snapshot_json")));
            boolean active = row.get("state") != null && !TERMINAL.contains(String.valueOf(row.get("state")));
            boolean current = running.path("sceneRevision").asInt(-1) == ((Number)row.get("desired_revision")).intValue();
            boolean included = false;
            for (JsonNode binding : running.path("rules")) if (String.valueOf(row.get("id")).equals(binding.path("bindingId").asText())) included = true;
            if (!enabled) active = active && included;
            if(!current || !enabled) {
                row.put("state",active ? "STOPPING" : enabled ? "QUEUED" : "DISABLED");
                row.put("message",active ? "正在收尾旧配置，确认退出后应用最新配置" : enabled ? "等待应用最新配置" : "配置已停用");
            }
            row.remove("snapshot_json");row.remove("cancel_requested");row.remove("desired_revision");
            row.remove("tenant_id");row.remove("actor_id");row.remove("camera_key");row.remove("scope");row.remove("detail_json");
        }
        Map<String,Object> result=new LinkedHashMap<>();result.put("records",rows);result.put("total",jdbc.queryForObject("SELECT COUNT(*) FROM vls_cloud_device_binding WHERE tenant_id=? AND actor_id=? AND scope=? AND deleted_at=0",Long.class,tenant,actor,scope));return result;
    }
    ObjectNode aggregate(String group) {
        Map<String,Object> row=jdbc.queryForMap("SELECT * FROM vls_cloud_device_group WHERE id=?",group);
        ObjectNode result=(ObjectNode)read(String.valueOf(row.get("resource_json")));
        Map<String,JsonNode> cameras=new LinkedHashMap<>(),models=new LinkedHashMap<>();ArrayNode rules=json.createArrayNode();int pre=0,post=1;
        for(Map<String,Object> binding:jdbc.queryForList("SELECT * FROM vls_cloud_device_binding WHERE group_id=? AND enabled=1 AND deleted_at=0 ORDER BY id",group)) {
            JsonNode camera=read(String.valueOf(binding.get("camera_json")));ObjectNode rule=(ObjectNode)read(String.valueOf(binding.get("rule_json")));
            // Canonical camera key prevents separate grants from decoding the same stream twice.
            String key=String.valueOf(binding.get("camera_key"));cameras.putIfAbsent(key,camera);rule.put("cameraKey",cameras.get(key).path("grantId").asText());rule.put("bindingId",String.valueOf(binding.get("id")));
            String model=rule.path("modelId").asText();JsonNode old=models.putIfAbsent(model,rule);
            if(old!=null && !old.path("sha256").equals(rule.path("sha256"))) throw new ServiceException("同一模型版本内容冲突");
            rules.add(rule);pre=Math.max(pre,rule.path("preSeconds").asInt());post=Math.max(post,rule.path("postSeconds").asInt());
        }
        if(cameras.size()>32 || models.size()>16) throw new ServiceException("同一GPU最多配置32路摄像机和16个模型，请分配到其他GPU");
        result.set("cameras",json.valueToTree(cameras.values()));result.set("models",json.valueToTree(models.values()));result.set("rules",rules);
        result.put("preSeconds",pre);result.put("postSeconds",post);result.put("sceneName","云端算法配置");result.put("taskName","持续检测");result.put("executionScope",String.valueOf(row.get("scope")));result.put("sceneRevision",((Number)row.get("revision")).intValue());return result;
    }
}
