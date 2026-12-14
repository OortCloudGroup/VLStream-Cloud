package com.ruoyi.vlstream.test.vlstream.data;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.vlstream.test.vlstream.compute.ComputePublicTaskAccess;
import com.ruoyi.vlstream.test.vlstream.enums.AlgorithmTrainingStatusEnum;
import com.ruoyi.vlstream.test.vlstream.mapper.VlsAlgorithmTrainingMapper;
import com.ruoyi.vlstream.test.vlstream.pojo.entity.AlgorithmTraining;
import com.ruoyi.vlstream.test.vlstream.pojo.entity.AnnotationImage;
import com.ruoyi.vlstream.test.vlstream.pojo.entity.AnnotationInstance;
import com.ruoyi.vlstream.test.vlstream.pojo.entity.AnnotationLabel;
import lombok.RequiredArgsConstructor;
import org.apache.commons.codec.digest.DigestUtils;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.util.*;
import java.util.stream.Collectors;
import static com.ruoyi.vlstream.test.vlstream.data.DataManagementService.map;

@Service
@RequiredArgsConstructor
public class IterationAnalysisService {
    private final DataManagementService data;
    private final VlsAlgorithmTrainingMapper trainings;
    private final ComputePublicTaskAccess access;
    private final TrainingDatasetArtifactService artifacts;
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;

    private static final class Run {
        AlgorithmTraining task;
        String id, algorithm;
        Date finished;
        Long versionId;
        Object metrics;
    }

    public List<Map<String, Object>> runs(Long dataset) {
        return visible(dataset).values().stream()
            .sorted(Comparator.comparing((Run run) -> run.finished, Comparator.nullsLast(Comparator.reverseOrder())))
            .map(run -> map("id", run.id, "taskName", run.task.getTaskName(), "algorithmId", run.algorithm, "finishedAt", run.finished))
            .collect(Collectors.toList());
    }

    private Map<String, Run> visible(Long dataset) {
        data.project(dataset);
        QueryWrapper<AlgorithmTraining> query = new QueryWrapper<AlgorithmTraining>()
            .select("id", "task_name", "algorithm_id", "dataset_id", "train_status", "end_time", "config_params", "accuracy",
                "precision_value", "recall_value", "map_value", "loss_value")
            .eq("tenant_id", data.tenant()).isNotNull("algorithm_id")
            // Retraining updates the task's current dataset, but the original job belongs to its frozen input.
            .and(q -> q.eq("dataset_id", dataset).or().exists("SELECT 1 FROM vls_cloud_training_job history "
                + "WHERE history.training_id=vls_algorithm_training.id AND history.tenant_id={0} "
                + "AND history.dataset_id={1} AND history.job_state='COMPLETED'", data.tenant(), dataset));
        access.filter(query, "vls_algorithm_training.id");
        Map<Long, AlgorithmTraining> tasks = trainings.selectList(query).stream()
            .collect(Collectors.toMap(AlgorithmTraining::getId, t -> t));
        Map<String, Run> result = new LinkedHashMap<>();
        if (tasks.isEmpty()) return result;
        // Each job ID identifies one run. Never use a task's current scores for an older job.
        jdbc.query("SELECT id,training_id,version_id,update_time,validation_metrics,"
            + "CASE WHEN JSON_VALID(options_json) THEN JSON_UNQUOTE(JSON_EXTRACT(options_json,'$.runAlgorithmId')) END AS algorithm FROM vls_cloud_training_job "
            + "WHERE tenant_id=? AND dataset_id=? AND job_state='COMPLETED' AND training_id IS NOT NULL", rs -> {
            AlgorithmTraining task = tasks.get(rs.getLong("training_id"));
            if (task == null) return;
            Run run = new Run();
            run.task = task;
            run.id = rs.getString("id");
            run.versionId = rs.getLong("version_id");
            run.algorithm = rs.getString("algorithm");
            if (run.algorithm == null) {
                // A legacy job can only be attributed while still bound to its task.
                if (!run.id.equals(tree(task.getConfigParams()).path("cloudJobId").asText())) return;
                run.algorithm = task.getAlgorithmId().toString();
            }
            run.finished = rs.getTimestamp("update_time");
            run.metrics = tree(rs.getString("validation_metrics"));
            result.put(run.id, run);
        }, data.tenant(), dataset);
        for (AlgorithmTraining task : tasks.values()) {
            if (!dataset.equals(task.getDatasetId()) || task.getTrainStatus() != AlgorithmTrainingStatusEnum.completed
                || tree(task.getConfigParams()).has("cloudJobId")) continue;
            Run run = new Run();
            run.id = "task-" + task.getId();
            run.task = task;
            run.algorithm = task.getAlgorithmId().toString();
            run.finished = task.getEndTime();
            run.metrics = map("accuracy", task.getAccuracy(), "precision", task.getPrecisionValue(),
                "recall", task.getRecallValue(), "legacyMap", task.getMapValue(), "loss", task.getLossValue());
            result.put(run.id, run);
        }
        return result;
    }

    private JsonNode tree(String value) {
        if (value != null) {
            try {
                JsonNode node = json.readTree(value);
                if (node != null && node.isObject()) return node;
            } catch (IOException ignored) { /* Historical tasks can lack structured metadata. */ }
        }
        return json.createObjectNode();
    }

    public Map<String, Object> compare(Long dataset, String beforeId, String afterId) {
        Map<String, Run> runs = visible(dataset);
        Run a = runs.get(beforeId), b = runs.get(afterId);
        if (a == null || b == null || a == b || !a.algorithm.equals(b.algorithm))
            throw new ServiceException("请选择当前数据集下同一算法的两次不同训练");
        access.training(a.task.getId());
        access.training(b.task.getId());
        Map<String, Object> before = describe(dataset, a), after = describe(dataset, b);
        Object left = before.remove("validationDigest"), right = after.remove("validationDigest");
        String validation = left == null || right == null ? "unknown" : left.equals(right) ? "same" : "different";
        return map("before", before, "after", after, "validation", validation);
    }

    private Map<String, Object> describe(Long dataset, Run run) {
        Map<String, Object> result = map("taskName", run.task.getTaskName(), "metrics", run.metrics);
        if (run.metrics instanceof JsonNode && ((JsonNode) run.metrics).size() == 0) {
            List<String> tails = jdbc.queryForList("SELECT RIGHT(log_tail,16000) FROM vls_cloud_training_job "
                + "WHERE tenant_id=? AND dataset_id=? AND id=? AND job_state='COMPLETED' AND annotation_type='object_detection'",
                String.class, data.tenant(), dataset, run.id);
            if (!tails.isEmpty()) result.put("metrics", finalDetectionMetrics(tails.get(0)));
        }
        Long version = run.versionId;
        if (version == null) {
            String ref = tree(run.task.getConfigParams()).path("datasetArtifactRef").asText();
            if (!TrainingDatasetArtifactService.isReference(ref)) return result;
            try { version = artifacts.require(dataset, ref).getVersionId(); }
            catch (ServiceException unavailable) { return result; }
        }
        DatasetVersion frozen = data.version(dataset, version);
        result.put("version", frozen.getVersionNumber());
        result.putAll(usage(data.readSnapshot(frozen.getSnapshotJson())));
        return result;
    }

    /** Earlier runners only retained the printed final best.pt validation table. Ignore epoch results. */
    static Map<String, Object> finalDetectionMetrics(String tail) {
        if (tail == null) return Collections.emptyMap();
        boolean validating = false, header = false;
        Map<String, Object> scores = Collections.emptyMap();
        for (String raw : tail.split("[\\r\\n]+")) {
            String line = raw.replaceAll("\\x1B\\[[0-9;]*[mK]", "").trim();
            if (line.startsWith("Validating ")) {
                validating = line.endsWith("/best.pt...");
                header = false;
                scores = Collections.emptyMap();
            } else if (validating && line.startsWith("Class ")) {
                header = line.replaceAll("\\s+", " ").startsWith("Class Images Instances Box(P R mAP50 mAP50-95):");
            } else if (header && line.startsWith("all ")) {
                String[] cols = line.split("\\s+");
                if (cols.length != 7 || !scores.isEmpty()) return Collections.emptyMap();
                double[] values = new double[4];
                for (int i = 0; i < values.length; i++) {
                    try { values[i] = Double.parseDouble(cols[i + 3]); }
                    catch (NumberFormatException e) { return Collections.emptyMap(); }
                    if (!Double.isFinite(values[i]) || values[i] < 0 || values[i] > 1) return Collections.emptyMap();
                }
                scores = map("precision", values[0], "recall", values[1], "map50", values[2], "map", values[3]);
            } else if (line.equals("Training complete") && header) return scores;
        }
        return Collections.emptyMap();
    }

    /** Compare content, labels and targets, even when validation sets happen to have the same size. */
    static Map<String, Object> usage(DatasetSnapshot snapshot) {
        Map<Long, List<AnnotationInstance>> labels = snapshot.getInstances().stream()
            .collect(Collectors.groupingBy(AnnotationInstance::getImageId));
        List<String> validation = new ArrayList<>();
        boolean complete = true;
        int train = 0, returned = 0, augmented = 0, synthetic = 0;
        for (AnnotationImage sample : snapshot.getSamples()) {
            if (!DatasetPartitioner.usable(sample) || !labels.containsKey(sample.getId())) continue;
            if ("train".equals(sample.getDatasetSplit())) {
                train++;
                if (sample.getReturnKind() != null) returned++;
                if (sample.getAugmentation() != null) augmented++;
                if (sample.getSyntheticReviewId() != null) synthetic++;
            } else if ("val".equals(sample.getDatasetSplit())) {
                if (!DataManagementService.hasText(sample.getContentSha256())
                    || labels.get(sample.getId()).stream().anyMatch(a -> a.getAnnotationData() == null)) {
                    complete = false;
                    validation.add("");
                    continue;
                }
                List<String> targets = labels.get(sample.getId()).stream().map(a ->
                    a.getLabelId() + ":" + a.getAnnotationType() + ":" + DigestUtils.sha256Hex(a.getAnnotationData()))
                    .sorted().collect(Collectors.toList());
                validation.add(sample.getContentSha256() + ":" + targets);
            }
        }
        Collections.sort(validation);
        List<String> classes = snapshot.getLabels().stream().sorted(Comparator.comparing(AnnotationLabel::getId))
            .map(l -> l.getId() + ":" + DigestUtils.sha256Hex(l.getName())).collect(Collectors.toList());
        String digest = complete && !validation.isEmpty()
            ? DigestUtils.sha256Hex(snapshot.getAnnotationType() + ":" + classes + ":" + validation) : null;
        boolean tracked = snapshot.isIterationTracked();
        return map("trainCount", train, "valCount", validation.size(), "returned", tracked ? returned : null,
            "augmented", tracked ? augmented : null, "synthetic", tracked ? synthetic : null, "validationDigest", digest);
    }
}
