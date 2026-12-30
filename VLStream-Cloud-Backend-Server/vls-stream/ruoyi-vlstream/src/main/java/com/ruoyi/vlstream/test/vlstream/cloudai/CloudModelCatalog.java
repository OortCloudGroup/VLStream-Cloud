package com.ruoyi.vlstream.test.vlstream.cloudai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.vlstream.test.vlstream.compute.ComputeSharedQueueService;
import com.ruoyi.vlstream.test.vlstream.data.TrainingDatasetLayout;
import com.ruoyi.vlstream.test.vlstream.pojo.entity.AnnotationLabel;
import com.ruoyi.vlstream.test.vlstream.service.ModelArtifactObjectStore;
import com.ruoyi.vlstream.test.vlstream.service.ModelClassFileService;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.*;

/**
 * Inference-only references. Positive IDs are library versions, zero is the historical
 * preset and a negative ID refers to a training result even before it is saved as a version.
 * Selecting a result grants neither download nor access to its training job.
 */
@Service
@RequiredArgsConstructor
public class CloudModelCatalog {
    private static final Set<String> VISION = new HashSet<>(Arrays.asList(
        "object_detection", "image_classification", "instance_segmentation", "semantic_segmentation"));
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;
    private final CloudAiModels models;
    private final CloudAiTrustedModels trusted;

    private static final String TRAINING =
        "SELECT t.id AS tid,t.task_name AS training_name,t.model_output_path AS artifact,t.algorithm_id AS algorithm,"
        + " j.id AS job_id,j.node_id AS node_id,j.annotation_type AS kind,j.options_json AS options,"
        + " m.id AS mid,m.model_name AS model_name,m.version AS version,m.annotation_type AS saved_kind";
    private static final String TRAINING_LABELS = ",j.run_dir AS training_root,"
        + "CASE WHEN JSON_VALID(j.snapshot_json) THEN JSON_EXTRACT(j.snapshot_json,'$.labels') END AS frozen_labels";
    private static final String TRAINING_FROM =
        " FROM vls_algorithm_training t JOIN vls_cloud_training_job j ON j.training_id=t.id"
        + " AND CAST(j.tenant_id AS BINARY)=CAST(t.tenant_id AS BINARY)"
        + " LEFT JOIN vls_algorithm_model m ON m.training_id=t.id AND m.is_deleted=0"
        + " AND CAST(m.tenant_id AS BINARY)=CAST(t.tenant_id AS BINARY)"
        + " AND CAST(m.model_path AS BINARY)=CAST(t.model_output_path AS BINARY)"
        + " WHERE CAST(t.tenant_id AS BINARY)=CAST(? AS BINARY) AND t.is_deleted=0"
        + " AND t.train_status='completed' AND j.job_state='COMPLETED'";
    private static final String LIBRARY =
        "SELECT m.id AS mid,m.model_name AS model_name,m.version AS version,m.annotation_type AS kind,"
        + " m.algorithm_id AS algorithm,m.model_path AS artifact,m.training_id AS tid"
        + " FROM vls_algorithm_model m WHERE CAST(m.tenant_id AS BINARY)=CAST(? AS BINARY) AND m.is_deleted=0"
        + " AND (m.training_id IS NULL OR NOT EXISTS (SELECT 1 FROM vls_cloud_training_job j WHERE j.training_id=m.training_id))";

    static boolean segmentation(String type) {
        return "instance_segmentation".equals(type) || "semantic_segmentation".equals(type);
    }

    public List<ObjectNode> choices() {
        List<ObjectNode> result = new ArrayList<>();
        for (ObjectNode row : load(null)) {
            row.remove(Arrays.asList("path", "sha256", "size", "sharedAllowed"));
            result.add(row);
        }
        return result;
    }

    void checkWeights(Collection<ObjectNode> selected) {
        for (ObjectNode model : selected) {
            if (model != null) models.requireReadable(model); // the built-in preset lives on the GPU
        }
    }

    ObjectNode snapshot(Long id) {
        if (id == null || id == 0 || id == Long.MIN_VALUE) throw new ServiceException("请选择小模型");
        List<ObjectNode> rows = load(id);
        if (rows.size() != 1) throw new ServiceException("模型不存在、训练未完成或无权访问", 403);
        ObjectNode row = rows.get(0);
        if (!row.path("available").asBoolean()) throw new ServiceException(row.path("reason").asText());
        if (!row.has("labels")) row.set("labels", json.valueToTree(models.labels(row.path("path").asText())));
        return row;
    }

    /** Archive metadata is batched. Neither weights nor category files are streamed for listing. */
    private List<ObjectNode> load(Long id) {
        String tenant = CloudAiService.tenant();
        CloudAiService.actor();
        Map<Long,Map<String,Object>> entries = new LinkedHashMap<>();
        String filter = id == null ? "" : id < 0 ? " AND t.id=?" : " AND m.id=?";
        Object[] args = id == null ? new Object[]{tenant} : new Object[]{tenant, Math.abs(id)};
        // Do not fetch full training snapshots (including images and annotations) for this view.
        String selection = TRAINING + (id == null ? "" : TRAINING_LABELS) + TRAINING_FROM;
        for (Map<String,Object> row : jdbc.queryForList(selection + filter
                + " ORDER BY t.create_time DESC,t.id DESC,m.version DESC,m.id DESC", args)) {
            String path = "cloud-training/" + row.get("node_id") + "/" + row.get("job_id") + "/weights/best.pt";
            if (!path.equals(row.get("artifact")) || !VISION.contains(row.get("kind"))) continue;
            if (id != null && id > 0 && !Objects.equals(row.get("saved_kind"), row.get("kind"))) continue;
            long key = id != null && id > 0 ? id : -((Number)row.get("tid")).longValue();
            entries.putIfAbsent(key, row);
        }
        if (id == null || id > 0) {
            for (Map<String,Object> row : jdbc.queryForList(LIBRARY + (id == null ? "" : " AND m.id=?")
                    + " ORDER BY m.create_time DESC,m.id DESC", args)) {
                long key = ((Number)row.get("mid")).longValue();
                // Legacy, explicitly approved detection weights predate annotation_type.
                if (row.get("kind") == null && trusted.find(key) != null) row.put("kind", "object_detection");
                if (VISION.contains(row.get("kind")) && String.valueOf(row.get("artifact")).toLowerCase(Locale.ROOT).endsWith(".pt"))
                    entries.putIfAbsent(key, row);
            }
        }
        Map<String,Map<String,Object>> files = archives(tenant, entries.values());
        List<ObjectNode> result = new ArrayList<>();
        entries.forEach((key, row) -> result.add(describe(key, row, files)));
        return result;
    }

    private Map<String,Map<String,Object>> archives(String tenant, Collection<Map<String,Object>> entries) {
        List<String> hashes = new ArrayList<>();
        for (Map<String,Object> row : entries) {
            String path = (String)row.get("artifact");
            hashes.add(ModelArtifactObjectStore.hash(path));
            hashes.add(ModelArtifactObjectStore.hash(ModelClassFileService.storagePath(path)));
        }
        Map<String,Map<String,Object>> files = new HashMap<>();
        for (int start = 0; start < hashes.size(); start += 500) {
            List<String> batch = hashes.subList(start, Math.min(start + 500, hashes.size()));
            List<Object> args = new ArrayList<>();
            args.add(tenant);
            args.addAll(batch);
            for (Map<String,Object> row : jdbc.queryForList("SELECT remote_path,path_hash,file_size,sha256"
                    + " FROM vls_model_artifact_storage WHERE CAST(tenant_id AS BINARY)=CAST(? AS BINARY) AND storage_state='READY' AND path_hash IN ("
                    + String.join(",", Collections.nCopies(batch.size(), "?")) + ")", args.toArray())) {
                String path = (String)row.get("remote_path");
                if (ModelArtifactObjectStore.hash(path).equals(row.get("path_hash"))
                        && row.get("file_size") instanceof Number && ((Number)row.get("file_size")).longValue() > 0
                        && String.valueOf(row.get("sha256")).matches("[a-f0-9]{64}")) files.put(path, row);
            }
        }
        return files;
    }

    private ObjectNode describe(long key, Map<String,Object> row, Map<String,Map<String,Object>> files) {
        String path = (String)row.get("artifact");
        String training = (String)row.get("training_name");
        String name = Objects.toString(row.get("model_name"), training);
        Long versionId = row.get("mid") instanceof Number ? ((Number)row.get("mid")).longValue() : null;
        ObjectNode result = json.createObjectNode().put("modelId", String.valueOf(key))
            .put("annotationType", (String)row.get("kind")).put("name", name)
            .put("algorithmId", String.valueOf(row.get("algorithm"))).put("path", path)
            .put("source", row.get("job_id") == null ? "LIBRARY" : "TRAINING");
        if (row.get("tid") != null) result.put("trainingId", String.valueOf(row.get("tid")));
        if (training != null) result.put("trainingName", training);
        if (versionId != null) result.put("versionId", String.valueOf(versionId));
        if (row.get("version") instanceof Number) result.put("version", ((Number)row.get("version")).intValue());
        Map<String,Object> stored = files.get(path);
        Map<String,Object> classes = files.get(ModelClassFileService.storagePath(path));
        if (stored == null || classes == null || ((Number)classes.get("file_size")).longValue() > 1024 * 1024)
            return result.put("available", false).put("reason", "模型或类别文件尚未完成归档");
        CloudAiTrustedModels.ApprovedModel approved = versionId == null ? null : trusted.find(versionId);
        if (approved != null && !approved.getSha256().equals(stored.get("sha256")))
            return result.put("available", false).put("reason", "模型与已核验版本不一致");
        if (row.get("frozen_labels") != null) {
            Map<Integer, String> labels = verifiedSnapshotLabels(row, classes);
            if (labels != null) result.set("labels", json.valueToTree(labels));
        }
        // The canonical training path and task type were checked above. Raw/private uploads
        // remain excluded from shared execution, even when their display name matches a job.
        return result.put("available", true).put("sha256", (String)stored.get("sha256"))
            .put("size", ((Number)stored.get("file_size")).longValue())
            .put("sharedAllowed", approved != null || sharedTraining(row));
    }

    /**
     * Training archives the YAML produced by TrainingDatasetLayout. A different environment
     * may only have the frozen training snapshot. Accept its projection solely when it
     * reproduces that exact archived file. GPU workers still verify the original weights.
     */
    private Map<Integer, String> verifiedSnapshotLabels(Map<String, Object> row, Map<String, Object> classes) {
        String root = (String) row.get("training_root");
        if (root == null || root.isEmpty()) return null;
        try {
            JsonNode raw = json.readTree(row.get("frozen_labels").toString());
            if (raw == null || !raw.isArray() || raw.size() < 1 || raw.size() > 10000) return null;
            List<AnnotationLabel> labels = new ArrayList<>();
            for (JsonNode item : raw) {
                if (!item.path("name").isTextual()) return null;
                AnnotationLabel label = new AnnotationLabel();
                label.setId(Long.valueOf(item.path("id").asText()));
                label.setName(item.path("name").textValue());
                labels.add(label);
            }
            String yaml = new TrainingDatasetLayout((String) row.get("kind"), labels).yaml(root + "/dataset");
            if (((Number) classes.get("file_size")).longValue() != yaml.getBytes(StandardCharsets.UTF_8).length
                || !ModelArtifactObjectStore.hash(yaml).equals(classes.get("sha256"))) return null;
            return CloudAiModels.parseLabels(yaml);
        } catch (IOException | RuntimeException incompatible) {
            // A missing or older snapshot must use the verified original archive.
            return null;
        }
    }

    private boolean sharedTraining(Map<String,Object> row) {
        if (row.get("job_id") == null || row.get("options") == null) return false;
        try {
            JsonNode options = json.readTree(row.get("options").toString());
            return options != null && ComputeSharedQueueService.MODE.equals(options.path("sharedQueue").path("mode").asText());
        } catch (IOException invalid) {
            return false;
        }
    }
}
