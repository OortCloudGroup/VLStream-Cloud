package com.ruoyi.vlstream.test.vlstream.audio;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.vlstream.test.vlstream.cloudai.CloudAiService;
import com.ruoyi.vlstream.test.vlstream.cloudai.CloudAiSources;
import com.ruoyi.vlstream.test.vlstream.cloudai.CloudDataScope;
import com.ruoyi.vlstream.test.vlstream.cloudai.CloudDeviceService;
import org.springframework.transaction.annotation.Transactional;
import com.ruoyi.vlstream.test.vlstream.compute.ComputeSharedQueueService;
import com.ruoyi.vlstream.test.vlstream.data.SampleMediaInspector;
import com.ruoyi.vlstream.test.vlstream.mapper.VlsAlgorithmMapper;
import com.ruoyi.vlstream.test.vlstream.pojo.entity.Algorithm;
import com.ruoyi.vlstream.test.vlstream.pojo.entity.AlgorithmModel;
import com.ruoyi.vlstream.test.vlstream.service.VlsEventReportApplicationService;
import lombok.RequiredArgsConstructor;
import org.apache.commons.lang3.StringUtils;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.util.FileSystemUtils;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class AudioMonitorService {
    static final String OWNER = " WHERE id=? AND tenant_id=? AND actor_id=? AND scope=? AND is_deleted=0";
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;
    private final ComputeSharedQueueService queue;
    private final VlsEventReportApplicationService application;
    private final VlsAlgorithmMapper algorithms;
    private final CloudAiSources sources;
    private final AudioLocalModelRuntime runtime;
    private final SampleMediaInspector inspector;
    private final AudioMonitorEvents events;
    private final CloudDeviceService devices;

    public static class Rule {
        public String name;
        public String sourceMode = "CAMERA";
        public String grantId;
        public Long algorithmId;
        public Long modelId;
        public String keywordsText;
        @JsonFormat(with = JsonFormat.Feature.ACCEPT_SINGLE_VALUE_AS_ARRAY)
        public List<String> targetLabels = Collections.emptyList();
        public double confidence = 0.5;
        public int cooldownSeconds = 30;
        public int preSeconds = 5;
        public int postSeconds = 5;
        public boolean enabled = true;
        public Integer revision;
    }

    public String executionScope() {
        return executionScope(queue, application);
    }

    static String executionScope(ComputeSharedQueueService queue, VlsEventReportApplicationService application) {
        String environment = StringUtils.defaultIfBlank(queue.executionEnvironment(), "local");
        if (!environment.matches("[A-Za-z0-9_-]{1,64}")) throw new ServiceException("音频监听执行环境无效");
        return environment + (application.isMultiTenant() ? ":multi" : ":single");
    }

    public List<Algorithm> listAlgorithms() {
        return algorithms.selectAudioMonitorTargets(CloudAiService.tenant(), null);
    }

    public Map<String, Object> listRules(int page, int size) {
        return listRules(page, size, null, null, null);
    }

    public Map<String, Object> listRules(int page, int size, String protocol, String deviceRowId, String sourceMode) {
        CloudDataScope access = CloudDataScope.current(executionScope());
        List<Object> args = new ArrayList<>(Arrays.asList(access.args()));
        String filter = " FROM vls_audio_monitor_rule WHERE " + access.where() + " AND is_deleted=0";
        if (protocol != null || deviceRowId != null) {
            CloudDeviceService.rowId(protocol, deviceRowId);
            filter += " AND source_mode='CAMERA' AND JSON_UNQUOTE(JSON_EXTRACT(camera_json,'$.protocol'))=?"
                + " AND JSON_UNQUOTE(JSON_EXTRACT(camera_json,'$.deviceRowId'))=?";
            Collections.addAll(args, protocol, deviceRowId);
        } else if (sourceMode != null) {
            if (!Arrays.asList("SIMULATION", "CAMERA").contains(sourceMode)) throw new ServiceException("音频来源无效");
            filter += " AND source_mode=?";
            args.add(sourceMode);
        }
        int limit = Math.max(1, Math.min(100, size));
        Long total = jdbc.queryForObject("SELECT COUNT(*)" + filter, Long.class, args.toArray());
        Collections.addAll(args, limit, (Math.max(1, page) - 1L) * limit);
        List<Map<String, Object>> records = jdbc.queryForList("SELECT id,name,source_mode AS sourceMode,grant_id AS grantId,"
            + "camera_json,CAST(algorithm_id AS CHAR) AS algorithmId,CAST(model_id AS CHAR) AS modelId,task_type AS taskType,"
            + "model_json,keywords_text AS keywordsText,target_labels_json,confidence,cooldown_seconds AS cooldownSeconds,"
            + "pre_seconds AS preSeconds,post_seconds AS postSeconds,enabled,runtime_state AS runtimeState,"
            + "runtime_message AS runtimeMessage,last_heartbeat_at AS lastHeartbeatAt,revision" + filter
            + " ORDER BY create_time DESC,id DESC LIMIT ? OFFSET ?", args.toArray());
        for (Map<String, Object> record : records) {
            Object enabled = record.get("enabled");
            if (enabled instanceof Number) record.put("enabled", ((Number) enabled).intValue() == 1);
            record.put("camera", parse(record.remove("camera_json")));
            record.put("model", parse(record.remove("model_json")));
            record.put("targetLabels", parse(record.remove("target_labels_json")));
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("records", records);
        result.put("total", total);
        return result;
    }

    JsonNode parse(Object value) {
        try {
            return json.readTree(String.valueOf(value));
        } catch (IOException failure) {
            throw new ServiceException("音频监听配置格式无效");
        }
    }

    private Map<String, Object> owned(String id) {
        CloudDataScope access = CloudDataScope.current(executionScope());
        List<Map<String, Object>> rows = jdbc.queryForList("SELECT * FROM vls_audio_monitor_rule WHERE id=? AND "
            + access.where() + " AND is_deleted=0", access.forId(id));
        if (rows.isEmpty()) throw new ServiceException("音频规则不存在或无权操作", 403);
        return rows.get(0);
    }

    @Transactional(rollbackFor = Exception.class)
    public String createRule(Rule input) {
        return save(null, input);
    }

    @Transactional(rollbackFor = Exception.class)
    public String updateRule(String id, Rule input) {
        return save(id, input);
    }

    private String save(String id, Rule input) {
        String tenant = CloudAiService.tenant(), actor = CloudAiService.actor(), scope = executionScope();
        if (input == null || StringUtils.isBlank(input.name) || input.name.length() > 120 || input.algorithmId == null
                || input.modelId == null || StringUtils.length(input.keywordsText) > 500) throw new ServiceException("音频规则名称、算法、模型或关键词无效");
        if (!(input.confidence > 0 && input.confidence <= 1) || input.cooldownSeconds < 1 || input.cooldownSeconds > 3600
                || input.preSeconds < 0 || input.preSeconds > 30 || input.postSeconds < 1 || input.postSeconds > 30) {
            throw new ServiceException("置信度须在 (0,1]，冷却 1–3600 秒，前录 0–30 秒，后录 1–30 秒");
        }
        List<String> labels = new ArrayList<>();
        if (input.targetLabels != null) {
            for (String value : input.targetLabels) {
                for (String label : StringUtils.defaultString(value).split("[,，\\r\\n]")) {
                    if (StringUtils.isNotBlank(label)) labels.add(label.trim());
                }
            }
        }
        if (labels.size() > 100 || labels.stream().anyMatch(label -> StringUtils.isBlank(label) || label.length() > 120)) {
            throw new ServiceException("目标标签须为最多 100 个非空短名称");
        }
        boolean simulation = "SIMULATION".equals(input.sourceMode);
        if (!simulation && (!"CAMERA".equals(input.sourceMode) || StringUtils.isBlank(input.grantId))) {
            throw new ServiceException("请选择已授权摄像机或模拟音频");
        }
        Map<String, Object> previous = id == null ? null : owned(id);
        Object revision = previous == null ? null : previous.get("revision");
        if (input.revision != null && id != null && !input.revision.equals(revision)) throw changed();
        // A shared edit can keep the existing grant. It cannot attach another user's grant to a different rule.
        boolean sameSource = !simulation && previous != null && input.grantId.equals(previous.get("grant_id"));
        String owner = sameSource ? (String) previous.get("actor_id") : actor;
        JsonNode camera = simulation ? null : sameSource
            ? sources.owned(input.grantId, tenant, owner) : sources.owned(input.grantId);
        if (!simulation && (camera == null || !camera.isObject())) throw new ServiceException("无效的摄像机授权", 403);
        List<Algorithm> candidates = algorithms.selectAudioMonitorTargets(tenant, input.algorithmId);
        if (candidates.isEmpty() || candidates.get(0).getCategory() == null) throw new ServiceException("请选择有权使用的音频算法");
        Algorithm algorithm = candidates.get(0);
        String task = AudioLocalModelRuntime.task(algorithm.getCategory().getCode());
        if (!Arrays.asList(AudioLocalModelRuntime.WAKEUP, AudioLocalModelRuntime.CLASSIFICATION, AudioLocalModelRuntime.VOICEPRINT).contains(task)) {
            throw new ServiceException("实时音频监听仅支持语音唤醒、声音分类和声纹识别");
        }
        AlgorithmModel model = runtime.requireModel(input.modelId, task);
        ObjectNode snapshot = json.createObjectNode().put("modelId", String.valueOf(model.getId()))
            .put("modelName", model.getModelName()).put("version", model.getVersion()).put("algorithmName", algorithm.getName());
        String state = input.enabled ? (simulation ? "READY_SIMULATION" : "STARTING") : "DISABLED";
        List<Object> values = new ArrayList<>(Arrays.asList(input.name.trim(), input.sourceMode, simulation ? null : input.grantId,
            simulation ? null : CloudAiSources.safe(camera).toString(), input.algorithmId, input.modelId, task, snapshot.toString(),
            input.keywordsText, json.valueToTree(labels).toString(), input.confidence, input.cooldownSeconds, input.preSeconds,
            input.postSeconds, input.enabled, state));
        String key = id == null ? UUID.randomUUID().toString() : id;
        if (!simulation) devices.includeAudioCamera(camera, scope);
        if (previous != null) values.add(owner);
        Collections.addAll(values, key, tenant, previous == null ? actor : previous.get("actor_id"), scope);
        String sql;
        if (id == null) {
            sql = "INSERT INTO vls_audio_monitor_rule(name,source_mode,grant_id,camera_json,algorithm_id,model_id,task_type,model_json,"
                + "keywords_text,target_labels_json,confidence,cooldown_seconds,pre_seconds,post_seconds,enabled,runtime_state,id,tenant_id,actor_id,scope)"
                + " VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)";
        } else {
            sql = "UPDATE vls_audio_monitor_rule SET name=?,source_mode=?,grant_id=?,camera_json=?,algorithm_id=?,model_id=?,task_type=?,"
                + "model_json=?,keywords_text=?,target_labels_json=?,confidence=?,cooldown_seconds=?,pre_seconds=?,post_seconds=?,enabled=?,"
                + "runtime_state=?,actor_id=?,runtime_message=NULL,last_heartbeat_at=NULL,revision=revision+1" + OWNER + " AND revision=?";
            values.add(revision);
        }
        if (jdbc.update(sql, values.toArray()) != 1) throw changed();
        return key;
    }

    private ServiceException changed() {
        return new ServiceException("音频规则已变更或无权操作，请刷新重试");
    }

    @Transactional(rollbackFor = Exception.class)
    public void toggleRule(String id, boolean enabled) {
        toggleRule(id, enabled, null);
    }

    @Transactional(rollbackFor = Exception.class)
    public void toggleRule(String id, boolean enabled, Integer revision) {
        Map<String, Object> row = owned(id);
        if (revision != null && !revision.equals(row.get("revision"))) throw changed();
        boolean simulation = "SIMULATION".equals(row.get("source_mode"));
        if (enabled) {
            if (!simulation) {
                JsonNode camera = sources.owned((String) row.get("grant_id"), CloudAiService.tenant(), (String) row.get("actor_id"));
                devices.includeAudioCamera(camera, executionScope());
            }
            modelFor(row);
        }
        String state = enabled ? (simulation ? "READY_SIMULATION" : "STARTING") : "DISABLED";
        if (jdbc.update("UPDATE vls_audio_monitor_rule SET enabled=?,runtime_state=?,runtime_message=NULL,last_heartbeat_at=NULL,"
                + "revision=revision+1" + OWNER + " AND revision=?", enabled, state, id, CloudAiService.tenant(), row.get("actor_id"),
                executionScope(), row.get("revision")) != 1) throw changed();
    }

    public void deleteRule(String id) {
        Map<String,Object> row = owned(id);
        if (jdbc.update("UPDATE vls_audio_monitor_rule SET is_deleted=1,enabled=0,runtime_state='DISABLED',revision=revision+1" + OWNER
                + " AND revision=?", id, CloudAiService.tenant(), row.get("actor_id"), executionScope(), row.get("revision")) != 1)
            throw changed();
    }

    AlgorithmModel modelFor(Map<String, Object> row) {
        return runtime.requireModel(((Number) row.get("model_id")).longValue(), (String) row.get("task_type"));
    }

    public Map<String, Object> simulateTrigger(String ruleId, MultipartFile audioFile, boolean createEvent) {
        Map<String, Object> row = owned(ruleId);
        AlgorithmModel model = modelFor(row);
        List<String> labels = new ArrayList<>();
        parse(row.get("target_labels_json")).forEach(label -> labels.add(label.asText()));
        try {
            Path temporary = Files.createTempDirectory(runtime.workDir(), "simulation-");
            try {
                Path input = temporary.resolve("input.audio"), clip = temporary.resolve("clip.wav");
                AudioLocalModelRuntime.inspect(audioFile, input, inspector);
                JsonNode output = runtime.runFileInference(model, (String) row.get("task_type"), input,
                    (String) row.get("keywords_text"), labels, ((Number) row.get("confidence")).doubleValue(), clip,
                    ((Number) row.get("pre_seconds")).intValue(), ((Number) row.get("post_seconds")).intValue());
                Map<String, Object> result = new LinkedHashMap<>();
                result.put("triggered", output.path("triggered").asBoolean());
                result.put("matches", output.path("matches"));
                result.put("durationMs", output.path("durationMs").asLong());
                result.put("actualPreSeconds", output.path("actualPreSeconds").asDouble());
                result.put("actualPostSeconds", output.path("actualPostSeconds").asDouble());
                result.put("eventId", null);
                result.put("audioMonitorEventId", null);
                if (output.path("triggered").asBoolean()) {
                    if (Files.size(clip) > 16L * 1024 * 1024 || Files.size(clip) != output.path("clipSize").asLong()) {
                        throw new ServiceException("音频片段大小无效");
                    }
                    result.put("audioBase64", Base64.getEncoder().encodeToString(Files.readAllBytes(clip)));
                    result.put("audioMimeType", "audio/wav");
                    result.put("audioDurationMs", output.path("clipDurationMs").asInt());
                    if (createEvent) {
                        JsonNode first = output.path("matches").path(0);
                        String id = UUID.randomUUID().toString();
                        ObjectNode alert = output.deepCopy();
                        alert.put("eventId", id).put("detectedAt", System.currentTimeMillis()).put("matchedLabel", first.path("label").asText());
                        alert.set("confidence", first.get("confidence"));
                        result.put("eventId", String.valueOf(events.ingest(row, "SIMULATION", alert, clip)));
                        result.put("audioMonitorEventId", id);
                    }
                }
                return result;
            } finally {
                FileSystemUtils.deleteRecursively(temporary);
            }
        } catch (IOException failure) {
            throw new ServiceException("音频模拟或证据归档失败");
        }
    }
}
