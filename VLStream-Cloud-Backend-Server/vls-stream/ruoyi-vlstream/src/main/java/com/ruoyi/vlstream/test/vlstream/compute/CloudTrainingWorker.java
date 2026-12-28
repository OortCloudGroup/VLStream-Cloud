package com.ruoyi.vlstream.test.vlstream.compute;

import com.ruoyi.oss.factory.OssFactory.StorageTarget;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.common.helper.TenantContextHolder;
import com.ruoyi.vlstream.test.vlstream.data.DataManagementService;
import com.ruoyi.vlstream.test.vlstream.data.TrainingDatasetLayout;
import com.ruoyi.vlstream.test.vlstream.service.ModelArtifactObjectStore;
import com.ruoyi.vlstream.test.vlstream.service.ModelClassFileService;
import com.ruoyi.vlstream.test.vlstream.service.RemoteModelArtifactService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.BeanPropertyRowMapper;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import javax.annotation.PreDestroy;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.*;
import static com.ruoyi.vlstream.test.vlstream.compute.ComputeSsh.quote;

/** Node-scoped durable queue. DB advisory locks and remote process locks make restart/retry safe. */
@Service
@Slf4j
@RequiredArgsConstructor
public class CloudTrainingWorker {
    private final JdbcTemplate jdbc;
    private final PlatformTransactionManager transactions;
    private final ComputeNodeService nodes;
    private final ComputeSsh ssh;
    private final CloudTrainingDatasetWriter datasets;
    private final DataManagementService data;
    private final ModelArtifactObjectStore objects;
    private final RemoteModelArtifactService artifacts;
    private final ObjectMapper json;
    private final Set<Long> inFlight = ConcurrentHashMap.newKeySet();
    private final ExecutorService executor = Executors.newFixedThreadPool(2, runnable -> {
        Thread thread = new Thread(runnable, "autodl-training-worker"); thread.setDaemon(true); return thread;
    });
    @Value("${vlstream.model-storage.temp-dir:${java.io.tmpdir}/vls-model-storage}") private String tempDir;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private ComputeSharedQueueService sharedQueue;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private ComputePaidArchiveRecoveryService paidArchives;
    @org.springframework.beans.factory.annotation.Autowired
    private SmartAnnotationComputeService annotations;
    @org.springframework.beans.factory.annotation.Autowired
    private SmartAnnotationComputeDatasetWriter annotationDatasets;
    @org.springframework.beans.factory.annotation.Autowired
    private org.springframework.beans.factory.ObjectProvider<com.ruoyi.vlstream.test.vlstream.data.SmartAnnotationWorker> annotationWorker;
    @org.springframework.beans.factory.annotation.Autowired
    private ComputeCatalogProperties catalogProperties;
    @org.springframework.beans.factory.annotation.Autowired
    private ComputeSharedQueueProperties sharedQueueProperties;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private ComputeExecutionCoordinator executionCoordinator;
    @org.springframework.beans.factory.annotation.Autowired
    private SharedTrainingWorkspaceCleanup workspaceCleanup;

    @Scheduled(fixedDelay = 5000, initialDelay = 20000)
    public void scan() {
        List<CloudTrainingJob> routes;
        try {
            routes = jdbc.query("SELECT node_id,options_json FROM vls_cloud_training_job "
                + "WHERE job_state NOT IN ('COMPLETED','FAILED','CANCELLED') ORDER BY update_time",
                new BeanPropertyRowMapper<>(CloudTrainingJob.class));
        }
        catch (RuntimeException e) { log.debug("Cloud training migrations not available"); return; }
        Set<Long> visited = new HashSet<>();
        for (CloudTrainingJob route : routes) {
            if (inFlight.size() >= 2) break;
            if (!ownsExecution(route)) continue;
            Long id = route.getNodeId();
            Long resolved=nodes.queueId(id);
            Long queueId=resolved==null?id:resolved;
            if (visited.add(queueId) && inFlight.add(queueId))
                executor.submit(() -> { try { tick(queueId); } finally { inFlight.remove(queueId); } });
        }
    }
    @PreDestroy public void shutdown() { executor.shutdownNow(); }

    private boolean ownsExecution(CloudTrainingJob job) {
        String value = job.getOptionsJson();
        if (value == null || value.trim().isEmpty()) return true;
        try {
            JsonNode options = json.readTree(value);
            String catalogEnvironment = options.path("configuredResource").path("executionEnvironment").asText("");
            String sharedEnvironment = options.path("sharedQueue").path("environment").asText("");
            return (catalogEnvironment.isEmpty() || catalogProperties != null && catalogProperties.configured()
                && catalogEnvironment.equals(catalogProperties.getEnvironmentId()))
                && (sharedEnvironment.isEmpty() || sharedQueueProperties != null && sharedEnvironment.equals(sharedQueueProperties.getEnvironmentId()));
        } catch (IOException invalid) {
            // Retain legacy processing and its existing validation for jobs without readable routing metadata.
            return true;
        }
    }

    void tick(Long nodeId) {
        String previous = TenantContextHolder.getTenantId();
        List<Long> queueIds=nodes.queueIds(nodeId);
        if(queueIds==null || queueIds.isEmpty())queueIds=Collections.singletonList(nodeId);
        String queueFilter="node_id IN ("+ConfiguredComputeRegistry.placeholders(queueIds.size())+")";
        String lock = "vls-cloud-node-" + nodes.queueId(nodeId);
        try (Connection db = Objects.requireNonNull(jdbc.getDataSource()).getConnection()) {
            if (!lock(db, "SELECT GET_LOCK(?,0)", lock)) return;
            try {
                List<CloudTrainingJob> jobs = jdbc.query("SELECT * FROM vls_cloud_training_job WHERE "+queueFilter+" AND job_state NOT IN ('COMPLETED','FAILED','CANCELLED') ORDER BY create_time,container_record_id LIMIT 1", new BeanPropertyRowMapper<>(CloudTrainingJob.class), queueIds.toArray());
                if (jobs.isEmpty()) return;
                CloudTrainingJob job = jobs.get(0);
                if (!ownsExecution(job)) return;
                TenantContextHolder.setTenantId(job.getTenantId());
                try {
                    if (sharedQueue!=null && sharedQueue.isSharedJob(job)) {
                        ComputeNode node=nodes.get(nodeId);
                        if (managedSharedNode(node)) {
                            nodes.verifyJob(job,node);
                            if (!nodes.isCompanyShared(node))
                                throw new IOException("节点调度类型与本轮冻结配置不一致，不能切换执行路径");
                            if (!job.isCancelRequested() || !"QUEUED".equals(job.getJobState())) {
                                if (!node.isEnabled() && "QUEUED".equals(job.getJobState())) return;
                                sharedQueue.requireTarget(node);
                                if (!executionCoordinator.acquire(node, executionRef(job))) {
                                    jdbc.update("UPDATE vls_cloud_training_job SET message=?,update_time=NOW() WHERE tenant_id=? AND id=?",
                                        "统一平台算力正被占用，等待任务释放", job.getTenantId(), job.getId());
                                    return;
                                }
                                registerShared(node, Collections.singletonList(job));
                            }
                        } else {
                            List<CloudTrainingJob> queue=jdbc.query("SELECT id,tenant_id,node_id,public_owner_subject,options_json,run_dir,job_state,cancel_requested FROM vls_cloud_training_job WHERE "+queueFilter+" AND job_state NOT IN ('COMPLETED','FAILED','CANCELLED') ORDER BY create_time,container_record_id",new BeanPropertyRowMapper<>(CloudTrainingJob.class),queueIds.toArray());
                            List<CloudTrainingJob> ownHead = new ArrayList<>();
                            // A foreign head keeps its place. Register only the contiguous local prefix.
                            for (CloudTrainingJob queued : queue) {
                                if (!ownsExecution(queued)) break;
                                nodes.verifyJob(queued,node);
                                ownHead.add(queued);
                            }
                            registerShared(node, ownHead);
                        }
                    }
                    process(job);
                }
                catch (ServiceException e) {
                    if (Objects.equals(ConfiguredComputeRegistry.UNAVAILABLE, e.getCode())) {
                        boolean missingLegacyTarget = ConfiguredComputeRegistry.LEGACY_NODE_UNAVAILABLE.equals(e.getMessage())
                            && sharedQueue != null && sharedQueue.isSharedJob(job);
                        boolean activeCatalogJob = ConfiguredComputeRegistry.CATALOG_NODE_UNAVAILABLE.equals(e.getMessage())
                            && Arrays.asList("RUNNING", "ARCHIVING", "ARCHIVE_PENDING").contains(job.getJobState());
                        if (missingLegacyTarget || activeCatalogJob) {
                            log.debug("Local compute target lookup deferred for shared or active job {}", job.getId());
                        } else {
                            jdbc.update("UPDATE vls_cloud_training_job SET message=?,update_time=NOW() WHERE tenant_id=? AND id=?",
                                limited(e.getMessage()), job.getTenantId(), job.getId());
                        }
                    }
                    else if(sharedQueue!=null && sharedQueue.isSharedJob(job)) {
                        String reason=limited(e.getMessage());
                        jdbc.update("UPDATE vls_cloud_training_job SET message=?,update_time=NOW() WHERE tenant_id=? AND id=?","共享任务等待处理，使用权未释放："+reason,job.getTenantId(),job.getId());
                        log.warn("Shared compute awaiting confirmation: job={}, reason={}",job.getId(),reason);
                    }
                    else if(paidArchives!=null && paidArchives.hasCheckpoint(job)) jdbc.update("UPDATE vls_cloud_training_job SET message=?,update_time=NOW() WHERE tenant_id=? AND id=?","原任务归档待恢复，退出证据及原盘产物保留",job.getTenantId(),job.getId());
                    else finish(job, "FAILED", limited(e.getMessage()), null);
                }
                catch (Exception e) {
                    // A broken connection does not prove that a remote process has stopped.
                    jdbc.update("UPDATE vls_cloud_training_job SET message=?,update_time=NOW() WHERE tenant_id=? AND id=?",
                        "连接、数据传输或产物回存暂未完成，将自动重试；请检查实例和对象存储", job.getTenantId(), job.getId());
                    log.warn("Cloud training awaiting retry: job={}, stage={}, error={}", job.getId(), job.getJobState(), e.getClass().getSimpleName(), e);
                }
            } finally { lock(db, "SELECT RELEASE_LOCK(?)", lock); }
        } catch (Exception e) { log.warn("Cloud training queue unavailable: {}", e.getClass().getSimpleName()); }
        finally { if (previous == null) TenantContextHolder.clear(); else TenantContextHolder.setTenantId(previous); }
    }

    private boolean managedSharedNode(ComputeNode node) {
        return node.isPlatformCatalogManaged() && executionCoordinator != null && executionCoordinator.managed();
    }

    private String executionRef(CloudTrainingJob job) {
        return "training:" + job.getId();
    }

    private void registerShared(ComputeNode node, List<CloudTrainingJob> jobs) throws IOException {
        try (ComputeSsh.Connection connection = ssh.open(node)) {
            sharedQueue.register(connection, node, jobs);
        }
    }

    private boolean lock(Connection db, String sql, String name) throws java.sql.SQLException {
        try (PreparedStatement statement = db.prepareStatement(sql)) {
            statement.setString(1, name);
            try (ResultSet result = statement.executeQuery()) { return result.next() && result.getInt(1) == 1; }
        }
    }

    private void process(CloudTrainingJob job) throws Exception {
        ComputeNode node = nodes.get(job.getNodeId());
        nodes.verifyJob(job,node);
        boolean company=sharedQueue!=null && sharedQueue.isSharedJob(job);
        if(nodes.isCompanyShared(node)!=company)throw new IOException("节点调度类型与本轮冻结配置不一致，不能切换执行路径");
        Long deploymentNodeId = company && node.isPlatformCatalogManaged() && executionCoordinator != null ? node.getId() : null;
        boolean archiveOnly=paidArchives!=null && paidArchives.hasCheckpoint(job);
        if(archiveOnly) {
            requireArchiveClaim(job,node);
            if(!paidArchives.mayArchive(job,node,archiveTarget(node),System.currentTimeMillis()))return;
        }
        if (job.isCancelRequested() && "QUEUED".equals(job.getJobState())) {
            JsonNode acknowledgement = null;
            if (company) try (ComputeSsh.Connection connection = ssh.open(node)) {
                acknowledgement = releaseCancelled(connection, node, job);
            }
            finish(job, "CANCELLED", "训练已取消", null, false, deploymentNodeId, acknowledgement);
            return;
        }
        if (!node.isEnabled() && (!node.isConfigurationManaged() || "QUEUED".equals(job.getJobState()) && !cancelled(job))) return;
        if ("QUEUED".equals(job.getJobState())) phase(job, "PREPARING", "正在上传固定版本的数据集", 0, 0);
        if (!job.isAnnotation() && "PREPARING".equals(job.getJobState()) && !cancelled(job)) persistDatasetReference(job, datasets.ensureArtifact(job));
        try (ComputeSsh.Connection connection = ssh.open(node)) {
            String configPath = job.getRunDir() + "/job.json";
            String prepared = connection.execute("test -s " + quote(configPath) + " && echo READY || echo MISSING", 20).trim();
            if (!"READY".equals(prepared)) {
                if(archiveOnly)throw new IOException("原归档任务文件缺失，保留退出证明等待核对");
                if (cancelled(job)) {
                    JsonNode acknowledgement = company ? releaseCancelled(connection, node, job) : null;
                    finish(job, "CANCELLED", "训练已取消", null, false, deploymentNodeId, acknowledgement);
                    return;
                }
                if (!"PREPARING".equals(job.getJobState())) throw new ServiceException("实例中的本轮任务文件已缺失，无法恢复运行状态");
                connection.mkdir(job.getRunDir());
                List<Map<String,Object>> predictionImages = job.isAnnotation()
                    ? annotationDatasets.upload(job, data.readSnapshot(job.getSnapshotJson()), connection) : null;
                if (!job.isAnnotation()) datasets.upload(job, data.readSnapshot(job.getSnapshotJson()), connection);
                Map<String, Object> config = json.readValue(job.getOptionsJson(), new com.fasterxml.jackson.core.type.TypeReference<Map<String, Object>>() { });
                config.remove("executionUserId");
                config.remove("archiveStorage");
                config.remove("runAlgorithmId");
                if (predictionImages != null) config.put("images", predictionImages);
                config.put("annotationType", job.getAnnotationType()); config.put("datasetId", String.valueOf(job.getDatasetId()));
                config.put("workDir", node.getWorkDir()); config.put("gpuIndex", company ? json.readTree(job.getOptionsJson()).path("sharedQueue").path("gpuIndex").asInt(-1) : node.getGpuIndex());
                config.put("model", prepareBaseModel(job, connection));
                connection.putText(configPath + ".tmp", json.writeValueAsString(config));
                connection.execute("mv -- " + quote(configPath + ".tmp") + " " + quote(configPath), 20);
            }
            String command = (company?sharedQueue.pythonCommand(node):quote(node.getPythonPath())) + " " + quote(job.getRunDir() + "/cloud_training_runner.py");
            JsonNode result = remoteStatus(connection.execute(command + (cancelled(job) ? " cancel " : " status ") + quote(configPath), 45));
            jdbc.update("UPDATE vls_cloud_training_job SET log_tail=? WHERE tenant_id=? AND id=?", result.path("logs").asText(""), job.getTenantId(), job.getId());
            if (job.isAnnotation() && Arrays.asList("TRAINING","PREDICTING").contains(result.path("stage").asText())
                && result.path("total").asInt()>0 && result.path("current").asInt()>=0 && result.path("current").asInt()<=result.path("total").asInt())
                jdbc.update("UPDATE vls_smart_annotation_round SET progress_stage=?,progress_current=?,progress_total=? WHERE tenant_id=? AND id=?",
                    result.path("stage").asText(),result.path("current").asInt(),result.path("total").asInt(),job.getTenantId(),job.getSmartRoundId());
            String state = result.path("state").asText();
            if(archiveOnly && !"SUCCEEDED".equals(state))throw new IOException("原归档任务终态已变化，不能重新训练或覆盖证据");
            if ("SUCCEEDED".equals(state)) {
                if(!archiveOnly)phase(job, "ARCHIVING", "训练已完成，正在校验并回存 PT 和类别文件", 99, result.path("epoch").asInt());
                if(nodes.officialConfigured(node) && !company && paidArchives!=null) {
                    JsonNode proof=archiveExitProof(connection,node,job);
                    if(!proof.path("sha256").asText().equals(result.path("sha256").asText()) || proof.path("size").asLong()!=result.path("size").asLong())
                        throw new IOException("原训练结果与进程退出证明不一致");
                    ComputePublicInventoryService.Instance claim=requireArchiveClaim(job,node);
                    paidArchives.recordExit(job,node,archiveTarget(node),claim.getClaimId(),claim.getOwnerSubject(),proof,System.currentTimeMillis());
                    job.setOptionsJson(jdbc.queryForObject("SELECT options_json FROM vls_cloud_training_job WHERE id=?",String.class,job.getId()));
                    if(paidArchives.hasCheckpoint(job) && !paidArchives.mayArchive(job,node,archiveTarget(node),System.currentTimeMillis()))return;
                }
                String classes = archive(job, connection, result, company);
                boolean autoConfirm = job.isAnnotation() && importAnnotationResults(job, connection, result);
                JsonNode acknowledgement = company ? sharedQueue.release(connection, node, job, result, ModelArtifactObjectStore.hash(classes)) : null;
                boolean audioJob = com.ruoyi.vlstream.test.vlstream.data.AnnotationTaskType.isAudioCode(job.getAnnotationType());
                finish(job, "COMPLETED", audioJob ? "PT、ONNX 和类别文件已校验并回存平台" : "PT 和类别文件已校验并回存平台", job.modelKey(), autoConfirm, deploymentNodeId, acknowledgement, result.path("metrics"));
            } else if ("FAILED".equals(state) || "CANCELLED".equals(state)) {
                JsonNode acknowledgement = company ? sharedQueue.release(connection, node, job, result, null) : null;
                finish(job, state, limited(result.path("message").asText("训练进程结束")), null, false, deploymentNodeId, acknowledgement);
            } else if ("NOT_STARTED".equals(state) || "WAITING".equals(state)) {
                phase(job, "PREPARING", result.path("message").asText("等待 GPU 资源"), 0, 0);
                if (!cancelled(job)) connection.execute("nohup " + command + " run " + quote(configPath)
                    + " </dev/null >>" + quote(job.getRunDir() + "/launcher.log") + " 2>&1 &", 20);
            } else if ("RUNNING".equals(state)) {
                phase(job, "RUNNING", cancelled(job) ? "等待任务进程确认停止" : "所选 GPU 节点执行中", Math.min(98, result.path("progress").asInt()), result.path("epoch").asInt());
            } else throw new IOException("实例返回了未知任务状态");
        }
    }

    private JsonNode releaseCancelled(ComputeSsh.Connection connection, ComputeNode node, CloudTrainingJob job) throws IOException {
        return sharedQueue.release(connection, node, job, json.createObjectNode().put("state", "CANCELLED"), null);
    }

    private String archiveTarget(ComputeNode node) { return String.valueOf(nodes.configurationSnapshot(node).get("targetFingerprint")); }
    private ComputePublicInventoryService.Instance requireArchiveClaim(CloudTrainingJob job,ComputeNode node) throws IOException {
        if(!nodes.officialConfigured(node)||nodes.isCompanyShared(node))throw new IOException("原任务归档恢复仅支持官方付费独占实例");
        ComputePublicInventoryService.Instance claim=nodes.publicInventory().read(node,false);
        if(claim==null||!"OCCUPIED".equals(claim.getPublicState())||!Objects.equals(job.getPublicClaimId(),claim.getClaimId())
            ||!Objects.equals(job.getPublicOwnerSubject(),claim.getOwnerSubject())||!Objects.equals(job.getPublicInstanceKey(),node.getPublicInstanceKey()))
            throw new IOException("原任务归档占用身份已变化");
        return claim;
    }
    private JsonNode archiveExitProof(ComputeSsh.Connection connection,ComputeNode node,CloudTrainingJob job) throws IOException {
        String source;
        try(InputStream input=new org.springframework.core.io.ClassPathResource("training/paid_archive_exit_probe.py").getInputStream()) {
            source=Base64.getEncoder().encodeToString(org.springframework.util.StreamUtils.copyToByteArray(input));
        }
        String command="import base64;exec(compile(base64.b64decode('"+source+"'),'<vls-paid-archive-exit>','exec'))";
        String output=connection.execute(quote(node.getPythonPath())+" -c "+quote(command)+" "+quote(job.getRunDir()),30);
        int marker=output.lastIndexOf("VLS_ARCHIVE_EXIT=");
        if(marker<0)throw new IOException("实例未返回原训练进程退出证明");
        return json.readTree(output.substring(marker+17).trim());
    }

    private void persistDatasetReference(CloudTrainingJob job, String reference) throws IOException {
        if (!com.ruoyi.vlstream.test.vlstream.data.TrainingDatasetArtifactService.isReference(reference)) throw new IOException("线上数据集未完成 MinIO 归档");
        Map<String, Object> options = json.readValue(job.getOptionsJson(), new com.fasterxml.jackson.core.type.TypeReference<Map<String, Object>>() { });
        options.put("datasetArtifactRef", reference);
        String serialized = json.writeValueAsString(options);
        new TransactionTemplate(transactions).execute(tx -> {
            String config = jdbc.queryForObject("SELECT config_params FROM vls_algorithm_training WHERE tenant_id=? AND id=? FOR UPDATE", String.class, job.getTenantId(), job.getTrainingId());
            try {
                com.fasterxml.jackson.databind.node.ObjectNode current = (com.fasterxml.jackson.databind.node.ObjectNode) json.readTree(config);
                if (!job.getId().equals(current.path("cloudJobId").asText())) throw new ServiceException("本轮线上训练配置已被替换，已停止执行");
                current.put("datasetArtifactRef", reference); current.put("runtimeDatasetPath", job.getRunDir() + "/dataset/dataset.yaml");
                jdbc.update("UPDATE vls_cloud_training_job SET options_json=? WHERE tenant_id=? AND id=?", serialized, job.getTenantId(), job.getId());
                jdbc.update("UPDATE vls_algorithm_training SET config_params=? WHERE tenant_id=? AND id=?", current.toString(), job.getTenantId(), job.getTrainingId());
            } catch (IOException e) { throw new ServiceException("线上训练配置无法读取"); }
            return null;
        });
        job.setOptionsJson(serialized);
    }

    private String prepareBaseModel(CloudTrainingJob job, ComputeSsh.Connection connection) throws IOException {
        if (job.getBaseModel().startsWith("@preset/")) return job.getBaseModel();
        Path root = Paths.get(tempDir); Files.createDirectories(root);
        Path local = Files.createTempFile(root, "cloud-base-", ".pt");
        try {
            ModelArtifactObjectStore.StoredArtifact stored = objects.find(job.getBaseModel());
            if (stored == null) throw new ServiceException("指定起始模型尚未在当前租户 MinIO 中就绪，无法准备新算力任务");
            try (OutputStream output = Files.newOutputStream(local)) { objects.stream(stored, output); }
            if (Files.size(local) != stored.getFileSize() || !digest(local).equals(stored.getSha256())) throw new IOException("起始模型下载校验失败");
            try (InputStream input = Files.newInputStream(local)) { connection.put(job.getRunDir() + "/base.pt", input); }
            return job.getRunDir() + "/base.pt";
        } finally { Files.deleteIfExists(local); }
    }

    private String archive(CloudTrainingJob job, ComputeSsh.Connection connection, JsonNode result, boolean shared) throws IOException {
        String sha = result.path("sha256").asText(); long size = result.path("size").asLong();
        if (!sha.matches("[a-f0-9]{64}") || size < 1) throw new IOException("实例产物缺少校验信息");
        boolean audioJob = com.ruoyi.vlstream.test.vlstream.data.AnnotationTaskType.isAudioCode(job.getAnnotationType());
        JsonNode options = job.getOptionsJson() == null ? null : json.readTree(job.getOptionsJson());
        StorageTarget target = null;
        if (options != null && options.has("archiveStorage")) {
            if (!options.get("archiveStorage").isObject()) throw new IOException("归档存储目标无效");
            target = json.treeToValue(options.get("archiveStorage"), StorageTarget.class);
        }
        boolean verifyOriginal = target != null || shared || job.isAnnotation() || paidArchives != null && paidArchives.hasCheckpoint(job);
        if (audioJob) {
            String onnxSha = result.path("onnxSha256").asText(); long onnxSize = result.path("onnxSize").asLong();
            String classesSha = result.path("classesSha256").asText(); long classesSize = result.path("classesSize").asLong();
            if (!onnxSha.matches("[a-f0-9]{64}") || onnxSize < 1 || !classesSha.matches("[a-f0-9]{64}") || classesSize < 1 || classesSize > 1024 * 1024) {
                throw new IOException("音频训练产物缺少有效的 ONNX 或类别文件校验信息");
            }
            Path root = Paths.get(tempDir); Files.createDirectories(root);
            Path localYaml = Files.createTempFile(root, "audio-classes-", ".yaml");
            String yaml;
            byte[] classBytes;
            try {
                connection.downloadBounded(job.getRunDir() + "/output/weights/data.yaml", localYaml, 1024 * 1024);
                classBytes = Files.readAllBytes(localYaml);
                if (classBytes.length != classesSize || !digest(localYaml).equals(classesSha)) {
                    throw new IOException("音频类别 YAML 从实例取回后校验不一致");
                }
                yaml = StandardCharsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(classBytes)).toString();
                ModelClassFileService.validateAudioYaml(yaml);
            } finally { Files.deleteIfExists(localYaml); }
            String ptClassPath = ModelClassFileService.storagePath(job.modelKey());
            String onnxClassPath = ModelClassFileService.storagePath(job.onnxModelKey());
            if (verifyOriginal) {
                requireOriginalStoredArtifact(job.modelKey(), sha, size, false, target);
                requireOriginalStoredArtifact(job.onnxModelKey(), onnxSha, onnxSize, false, target);
                requireOriginalStoredArtifact(ptClassPath, classesSha, classBytes.length, false, target);
                requireOriginalStoredArtifact(onnxClassPath, classesSha, classBytes.length, false, target);
            }
            if (!archiveOutput(ptClassPath, "data.yaml", target, file -> Files.write(file, classBytes))) throw new IOException("类别归档等待重试");
            if (!archiveOutput(onnxClassPath, "data.yaml", target, file -> Files.write(file, classBytes))) throw new IOException("ONNX 类别归档等待重试");
            if (!archiveOutput(job.modelKey(), "best.pt", target, file -> {
                connection.download(job.getRunDir() + "/output/weights/best.pt", file);
                if (Files.size(file) != size || !digest(file).equals(sha)) throw new IOException("PT 从实例取回后校验不一致");
            })) throw new IOException("PT 归档等待重试");
            if (!archiveOutput(job.onnxModelKey(), "best.onnx", target, file -> {
                connection.download(job.getRunDir() + "/output/weights/best.onnx", file);
                if (Files.size(file) != onnxSize || !digest(file).equals(onnxSha)) throw new IOException("ONNX 从实例取回后校验不一致");
            })) throw new IOException("ONNX 归档等待重试");
            if (verifyOriginal) {
                requireOriginalStoredArtifact(job.modelKey(), sha, size, true, target);
                requireOriginalStoredArtifact(job.onnxModelKey(), onnxSha, onnxSize, true, target);
                requireOriginalStoredArtifact(ptClassPath, classesSha, classBytes.length, true, target);
                requireOriginalStoredArtifact(onnxClassPath, classesSha, classBytes.length, true, target);
            }
            return yaml;
        }
        String yaml = new TrainingDatasetLayout(job.getAnnotationType(), data.readSnapshot(job.getSnapshotJson()).getLabels()).yaml(job.getRunDir() + "/dataset");
        String classPath = ModelClassFileService.storagePath(job.modelKey());
        byte[] classBytes = yaml.getBytes(StandardCharsets.UTF_8);
        String classSha = ModelArtifactObjectStore.hash(yaml);
        if (verifyOriginal) {
            requireOriginalStoredArtifact(job.modelKey(),sha,size,false,target);
            requireOriginalStoredArtifact(classPath, classSha, classBytes.length, false, target);
        }
        if (!archiveOutput(classPath, "data.yaml", target, file -> Files.write(file, classBytes))) throw new IOException("类别归档等待重试");
        if (!archiveOutput(job.modelKey(), "best.pt", target, file -> {
            connection.download(job.getRunDir() + "/output/weights/best.pt", file);
            if (Files.size(file) != size || !digest(file).equals(sha)) throw new IOException("PT 从实例取回后校验不一致");
        })) throw new IOException("PT 归档等待重试");
        // archive() may observe a concurrent READY row after the preflight. Completion must
        // still match this original result and classes, including that short-circuit path.
        if (verifyOriginal) {
            requireOriginalStoredArtifact(job.modelKey(),sha,size,true,target);
            requireOriginalStoredArtifact(classPath, classSha, classBytes.length, true, target);
        }
        return yaml;
    }

    private boolean archiveOutput(String path, String fileName, StorageTarget target, ModelArtifactObjectStore.Source source) throws IOException {
        return target == null ? objects.archive(path, fileName, source) : objects.archive(path, fileName, target, source);
    }

    private void requireOriginalStoredArtifact(String path, String sha, long size, boolean requireReady, StorageTarget target) throws IOException {
        ModelArtifactObjectStore.StoredArtifact stored = objects.find(path);
        if (stored == null) {
            if (requireReady) throw new IOException("原任务的产物尚未归档");
            return;
        }
        if (target != null && !target.getConfigKey().equals(stored.getConfigKey()))
            throw new IOException("已登记的归档对象与本轮冻结的存储配置不符");
        if (!sha.equals(stored.getSha256()) || size != stored.getFileSize())
            throw new IOException("原任务已归档对象与冻结的产物证明不一致");
    }

    private boolean cancelled(CloudTrainingJob job) {
        return jdbc.queryForObject("SELECT cancel_requested FROM vls_cloud_training_job WHERE tenant_id=? AND id=?", Boolean.class, job.getTenantId(), job.getId());
    }
    private boolean importAnnotationResults(CloudTrainingJob job, ComputeSsh.Connection connection, JsonNode result) throws IOException {
        String sha=result.path("predictionsSha256").asText(); long size=result.path("predictionsSize").asLong();
        if(!sha.matches("[a-f0-9]{64}") || size<1 || size>64*1024*1024)throw new IOException("预标注结果缺少有效摘要或超过限制");
        Path root=Paths.get(tempDir);Files.createDirectories(root);
        Path local=Files.createTempFile(root,"annotation-result-",".json");
        try {
            connection.downloadBounded(job.getRunDir()+"/results.json",local,64*1024*1024);
            if(Files.size(local)!=size || !digest(local).equals(sha))throw new IOException("预标注结果传输校验失败");
            JsonNode predictions=json.readTree(local.toFile());
            if(!result.path("sha256").asText().equals(predictions.path("modelSha256").asText()) || !job.getAnnotationType().equals(predictions.path("annotationType").asText()))throw new IOException("预标注结果与模型或任务类型不匹配");
            boolean autoConfirm = json.readTree(job.getOptionsJson()).path("autoConfirm").asBoolean(false)
                && predictions.path("autoConfirm").isBoolean() && predictions.path("autoConfirm").asBoolean();
            annotationWorker.getObject().importComputeResults(job.getSmartRoundId(), predictions, job.modelKey(),
                result.path("sha256").asText(), autoConfirm);
            return autoConfirm;
        } finally { Files.deleteIfExists(local); }
    }
    private void phase(CloudTrainingJob job, String state, String message, int progress, int epoch) {
        new TransactionTemplate(transactions).execute(tx -> {
            jdbc.update("UPDATE vls_cloud_training_job SET job_state=?,message=?,progress=?,epoch_current=?,update_time=NOW() WHERE tenant_id=? AND id=?", state, message, progress, epoch, job.getTenantId(), job.getId());
            jdbc.update("UPDATE vls_container_instance SET instance_status=?,error_message=NULL WHERE tenant_id=? AND id=?", "PREPARING".equals(state) ? "starting" : "running", job.getTenantId(), job.getContainerRecordId());
            if (job.isAnnotation()) annotations.phase(job,state,message);
            else jdbc.update("UPDATE vls_algorithm_training SET train_status=?,progress=?,epoch_current=?,start_time=COALESCE(start_time,NOW()),error_message=NULL WHERE tenant_id=? AND id=?", "PREPARING".equals(state) ? "pending" : "training", progress, epoch, job.getTenantId(), job.getTrainingId());
            return null;
        });
        job.setJobState(state);
    }

    private void finish(CloudTrainingJob job, String state, String message, String model) {
        finish(job, state, message, model, false, null, null);
    }

    private void finish(CloudTrainingJob job, String state, String message, String model, boolean autoConfirm,
                        Long releasedNodeId, JsonNode acknowledgement) {
        finish(job, state, message, model, autoConfirm, releasedNodeId, acknowledgement, null);
    }

    static String validationMetrics(JsonNode raw) {
        if (raw == null || !raw.isObject()) return null;
        com.fasterxml.jackson.databind.node.ObjectNode filtered = com.fasterxml.jackson.databind.node.JsonNodeFactory.instance.objectNode();
        for (String name : Arrays.asList("precision", "recall", "map50", "map", "accuracy", "miou", "f1")) {
            JsonNode value = raw.path(name);
            if (value.isNumber() && Double.isFinite(value.asDouble()) && value.asDouble() >= 0 && value.asDouble() <= 1)
                filtered.put(name, value.asDouble());
        }
        for (String name : Arrays.asList("cer", "mel_l1", "val_loss")) {
            JsonNode value = raw.path(name);
            if (value.isNumber() && Double.isFinite(value.asDouble()) && value.asDouble() >= 0)
                filtered.put(name, value.asDouble());
        }
        return filtered.size() == 0 ? null : filtered.toString();
    }

    private void finish(CloudTrainingJob job, String state, String message, String model, boolean autoConfirm,
                        Long releasedNodeId, JsonNode acknowledgement, JsonNode metrics) {
        new TransactionTemplate(transactions).execute(tx -> {
            boolean success = "COMPLETED".equals(state);
            String scores = validationMetrics(metrics);
            if (success && !job.isAnnotation() && scores != null)
                jdbc.update("UPDATE vls_cloud_training_job SET validation_metrics=? WHERE tenant_id=? AND id=?", scores, job.getTenantId(), job.getId());
            String trainingState = success ? "completed" : "CANCELLED".equals(state) ? "stop" : "failed";
            jdbc.update("UPDATE vls_cloud_training_job SET job_state=?,message=?,progress=CASE WHEN ?='COMPLETED' THEN 100 ELSE progress END,update_time=NOW() WHERE tenant_id=? AND id=?", state, message, state, job.getTenantId(), job.getId());
            jdbc.update("UPDATE vls_container_instance SET instance_status=?,stop_time=NOW(),error_message=? WHERE tenant_id=? AND id=?", success ? "completed" : "CANCELLED".equals(state) ? "cancelled" : "error", success ? null : message, job.getTenantId(), job.getContainerRecordId());
            if (job.isAnnotation()) annotations.finished(job,state,message,autoConfirm);
            else if (success && com.ruoyi.vlstream.test.vlstream.data.AnnotationTaskType.isAudioCode(job.getAnnotationType())) {
                java.math.BigDecimal accuracyPct = null;
                java.math.BigDecimal lossValue = null;
                if (metrics != null && metrics.isObject()) {
                    JsonNode acc = metrics.path("accuracy");
                    if (acc.isNumber() && Double.isFinite(acc.asDouble()) && acc.asDouble() >= 0 && acc.asDouble() <= 1) {
                        accuracyPct = java.math.BigDecimal.valueOf(acc.asDouble() * 100.0).setScale(2, java.math.RoundingMode.HALF_UP);
                    }
                    JsonNode loss = metrics.path("val_loss");
                    if (loss.isNumber() && Double.isFinite(loss.asDouble()) && loss.asDouble() >= 0) {
                        lossValue = java.math.BigDecimal.valueOf(Math.min(999.9999, loss.asDouble())).setScale(4, java.math.RoundingMode.HALF_UP);
                    }
                }
                jdbc.update("UPDATE vls_algorithm_training SET train_status=?,model_output_path=?,onnx_model_output_path=?,onnx_conversion_status='completed',om_conversion_status='not_required',accuracy=COALESCE(?,accuracy),loss_value=COALESCE(?,loss_value),progress=100,error_message=NULL,end_time=NOW() WHERE tenant_id=? AND id=?",
                    trainingState, model, job.onnxModelKey(), accuracyPct, lossValue, job.getTenantId(), job.getTrainingId());
            } else jdbc.update("UPDATE vls_algorithm_training SET train_status=?,model_output_path=?,progress=CASE WHEN ?='completed' THEN 100 ELSE progress END,error_message=?,end_time=NOW() WHERE tenant_id=? AND id=?", trainingState, model, trainingState, success ? null : message, job.getTenantId(), job.getTrainingId());
            if (acknowledgement != null) workspaceCleanup.enqueue(job, acknowledgement, releasedNodeId);
            return null;
        });
    }
    static JsonNode remoteStatus(String text) throws IOException {
        int marker = text.lastIndexOf("VLS_CLOUD=");
        if (marker < 0) throw new IOException("实例未返回任务状态");
        return new ObjectMapper().readTree(text.substring(marker + 10).trim());
    }
    private static String limited(String value) { return value == null ? "训练未完成" : value.substring(0, Math.min(450, value.length())); }
    private static String digest(Path path) throws IOException {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            try (InputStream input = Files.newInputStream(path)) { byte[] buffer = new byte[65536]; int size; while ((size = input.read(buffer)) != -1) digest.update(buffer, 0, size); }
            StringBuilder hex = new StringBuilder(); for (byte value : digest.digest()) hex.append(String.format("%02x", value & 255)); return hex.toString();
        } catch (java.security.NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }
}
