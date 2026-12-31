package com.ruoyi.vlstream.test.vlstream.cloudai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.ruoyi.common.helper.TenantContextHolder;
import com.ruoyi.vlstream.test.vlstream.compute.*;
import com.ruoyi.vlstream.test.vlstream.service.CloudAiEvidenceStore;
import com.ruoyi.vlstream.test.vlstream.service.ModelArtifactObjectStore;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.StreamUtils;
import javax.annotation.PreDestroy;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.*;
import static com.ruoyi.vlstream.test.vlstream.compute.ComputeSsh.quote;

/** Durable reconciliation: losing SSH is never evidence that a GPU process ended. */
@Component
@Slf4j
@RequiredArgsConstructor
public class CloudDeviceWorker {
    private final JdbcTemplate jdbc;
    private final CloudDeviceService service;
    private final CloudAiSources sources;
    private final CloudDeviceEvents events;
    private final CloudDevicePassages passages;
    private final CloudAiEvidenceStore evidence;
    private final ModelArtifactObjectStore models;
    private final ComputeNodeService nodes;
    private final ConfiguredComputeRegistry configured;
    private final ComputeSharedQueueService queue;
    private final ComputeSsh ssh;
    private final CloudExecutionGuard guard;
    private final ExecutionScopeWatch scopeWatch = new ExecutionScopeWatch("Cloud device worker", 60000);
    @Autowired private PlatformTransactionManager transactions;
    @Autowired private CloudFlowRelay flowRelay;
    @Autowired private CloudDetectionHistory history;
    @Autowired private DeviceReviewEvidence reviewEvidence;
    @Autowired(required = false) private ComputeExecutionCoordinator executionCoordinator;
    private final String worker = UUID.randomUUID().toString();
    private final Set<String> active = ConcurrentHashMap.newKeySet();
    private final ExecutorService executor = Executors.newFixedThreadPool(4, runnable -> {
        Thread thread = new Thread(runnable, "cloud-device-reconcile"); thread.setDaemon(true); return thread;
    });

    @Scheduled(fixedDelay = 5000, initialDelay = 12000)
    public void scan() {
        long now = System.currentTimeMillis();
        for (String id : active) jdbc.update("UPDATE vls_cloud_device_run SET lease_until=? WHERE id=? AND lease_owner=?", now + 120000, id, worker);
        if (active.size() >= 4) return;
        String scope = scopeWatch.scope(service::executionScope);
        if (scope == null) return;
        String eligible = "JSON_UNQUOTE(JSON_EXTRACT(snapshot_json,'$.executionScope'))=?" + guard.runFilter(scope)
            + " AND state NOT IN ('COMPLETED','CANCELLED','FAILED','SKIPPED') AND (lease_until IS NULL OR lease_until<?)";
        List<String> pending = jdbc.queryForList("SELECT id FROM vls_cloud_device_run WHERE " + eligible
            + " ORDER BY create_time,id LIMIT 20", String.class, scope, now);
        for (String id : pending) {
            if (active.size() >= 4) break;
            if (active.contains(id) || jdbc.update("UPDATE vls_cloud_device_run SET lease_owner=?,lease_until=? WHERE id=? AND "
                    + eligible, worker, now + 120000, id, scope, now) != 1) continue;
            active.add(id); executor.submit(() -> reconcile(id));
        }
    }

    private void reconcile(String id) {
        String previous = TenantContextHolder.getTenantId();
        Map<String,Object> run = null;
        Long deploymentNodeId = null;
        String phase = "RESOURCE";
        try {
            run = jdbc.queryForMap("SELECT * FROM vls_cloud_device_run WHERE id=? AND lease_owner=?", id, worker);
            TenantContextHolder.setTenantId(String.valueOf(run.get("tenant_id")));
            int dispatched = ((Number) run.get("dispatched")).intValue();
            boolean cancel = CloudAiService.flag(run.get("cancel_requested"));
            Long end = run.get("planned_end") == null ? null : ((Number) run.get("planned_end")).longValue();
            ObjectNode snapshot = (ObjectNode) service.read(String.valueOf(run.get("snapshot_json")));
            String scope = service.executionScope();
            if (!scope.equals(snapshot.path("executionScope").asText()) || !guard.allows(scope, snapshot)) return;
            Long nodeId = ((Number) run.get("node_id")).longValue();
            boolean shared = snapshot.path("shared").asBoolean();
            boolean coordinated = executionCoordinator != null && executionCoordinator.managed();
            if (executionCoordinator != null)
                deploymentNodeId = CloudAiWorker.sharedCatalogNode(snapshot);
            if (dispatched < 2 && (cancel || end != null && end <= System.currentTimeMillis())) {
                if (deploymentNodeId == null && coordinated && shared) deploymentNodeId = configured.canonicalId(nodeId);
                terminal(id, cancel ? "CANCELLED" : "SKIPPED", cancel ? "在执行前停止" : "排队期间执行窗口已结束", System.currentTimeMillis(), deploymentNodeId);
                return;
            }
            ComputeNode node = nodes.get(nodeId);
            if (!Objects.equals(snapshot.path("resource").path("targetFingerprint").asText(), configured.snapshot(node).get("targetFingerprint"))
                    || !Objects.equals(snapshot.path("managementOwner").asText(""), Objects.toString(node.getManagementOwnerSubject(), "")))
                throw new IOException("RESOURCE_IDENTITY_CHANGED");
            String root = node.getWorkDir() + "/" + ModelArtifactObjectStore.hash(String.valueOf(run.get("tenant_id"))).substring(0,16) + "/" + id;
            if (run.get("run_dir") != null && !root.equals(run.get("run_dir"))) throw new IOException("RUN_DIRECTORY_CHANGED");
            if (deploymentNodeId != null && (!node.isPlatformCatalogManaged() || !deploymentNodeId.equals(node.getId())))
                throw new IOException("RESOURCE_IDENTITY_CHANGED");
            if (coordinated && node.isPlatformCatalogManaged()) {
                if (!shared || !queue.isShared(node)) throw new IOException("RESOURCE_IDENTITY_CHANGED");
                deploymentNodeId = node.getId();
                phase = "GPU_LEASE";
                if (!executionCoordinator.acquire(node, executionRef(id))) {
                    jdbc.update("UPDATE vls_cloud_device_run SET message='统一平台算力正被占用，等待任务释放' WHERE id=? AND lease_owner=?", id, worker);
                    return;
                }
            }
            phase = "GPU_CONNECT";
            try (ComputeSsh.Connection connection = ssh.open(node)) {
                String python = python(connection, node);
                if (dispatched < 2) {
                    if (snapshot.path("shared").asBoolean()) node = nodes.restoreSharedRuntimeProof(node);
                    jdbc.update("UPDATE vls_cloud_device_run SET dispatched=1,run_dir=?,state='PREPARING',message='准备固定模型与视频源' WHERE id=? AND lease_owner=?", root, id, worker);
                    phase = "PREPARING";
                    prepare(connection, node, python, root, run, snapshot);
                    // Admission is durable BEFORE the command: a lost reply must be reconciled, never duplicated.
                    if (jdbc.update("UPDATE vls_cloud_device_run SET dispatched=2 WHERE id=? AND lease_owner=?", id, worker) != 1) return;
                    dispatched = 2;
                }
                boolean authorized = true;
                try {
                    for (JsonNode camera : snapshot.path("cameras")) sources.resolve(camera.path("grantId").asText(), String.valueOf(run.get("tenant_id")), CloudAiSources.grantOwner(camera, run.get("actor_id")));
                } catch (RuntimeException error) {
                    authorized = false;
                    jdbc.update("UPDATE vls_cloud_device_run SET cancel_requested=1,message='视频源授权无法继续核验，正在停止' WHERE id=? AND lease_owner=?", id, worker);
                }
                JsonNode state = command(connection, python, root, cancel || !authorized ? "cancel" : "start", null);
                if(authorized && !cancel && !state.path("exited").asBoolean() && state.path("detail").path("needsSources").asBoolean()) {
                    ArrayNode prepared=(ArrayNode)service.read("[]");
                    for(JsonNode camera:snapshot.path("cameras"))prepared.add(sources.resolve(camera.path("grantId").asText(),String.valueOf(run.get("tenant_id")),CloudAiSources.grantOwner(camera, run.get("actor_id")),id));
                    String content=prepared.toString();
                    String checksum=connection.execute("if test -f "+quote(root+"/sources.json")+"; then sha256sum -- "+quote(root+"/sources.json")+"; fi",15);
                    if(!checksum.startsWith(ModelArtifactObjectStore.hash(content)+" "))putAtomic(connection,root+"/sources.json",content);
                }
                if (authorized && !cancel && !state.path("exited").asBoolean() && state.path("detail").has("flowRequests"))
                    flowRelay.process(node, root, run, snapshot, state.path("detail").path("flowRequests"));
                if (authorized && state.path("detail").path("samplesReady").asBoolean())
                    history.collect(connection, root, run, snapshot);
                state = archivePassages(connection, python, root, run, snapshot, state);
                archive(connection, python, root, run, snapshot, state);
                String status = state.path("state").asText("UNKNOWN");
                JsonNode detail = state.path("detail");
                jdbc.update("UPDATE vls_cloud_device_run SET detail_json=?,started_at=COALESCE(started_at,?),heartbeat_at=? WHERE id=? AND lease_owner=?",
                    detail.toString(), nullableLong(detail,"startedAt"), nullableLong(detail,"heartbeatAt"), id, worker);
                if (CloudAiService.TERMINAL.contains(status) && state.path("exited").asBoolean()) {
                    if (state.path("passages").size() + state.path("passageCoverage").size() > 0) {
                        jdbc.update("UPDATE vls_cloud_device_run SET state='STOPPING',message='正在归档剩余通行记录' WHERE id=? AND lease_owner=?", id, worker);
                        return;
                    }
                    for(JsonNode camera:snapshot.path("cameras"))sources.release(camera.path("grantId").asText(),String.valueOf(run.get("tenant_id")),CloudAiSources.grantOwner(camera, run.get("actor_id")),id);
                    if (shared) release(connection, python, root, state);
                    terminal(id, status, state.path("message").asText("执行已结束"), state.path("endedAt").asLong(System.currentTimeMillis()), deploymentNodeId);
                } else {
                    if (!Arrays.asList("QUEUED","PREPARING","RUNNING","DEGRADED","STOPPING","UNKNOWN").contains(status)) status = "UNKNOWN";
                    jdbc.update("UPDATE vls_cloud_device_run SET state=?,message=? WHERE id=? AND lease_owner=?",
                        status, state.path("message").asText("等待执行器确认"), id, worker);
                }
            }
        } catch (Exception error) {
            // No third-party message/stack trace here: SSH / FFmpeg errors can contain credentials.
            if ("GPU_LEASE".equals(phase)) {
                jdbc.update("UPDATE vls_cloud_device_run SET message='统一平台算力使用权待确认，后台将重试' WHERE id=? AND lease_owner=?", id, worker);
                return;
            }
            if (error instanceof com.ruoyi.common.exception.ServiceException
                && Objects.equals(ConfiguredComputeRegistry.UNAVAILABLE, ((com.ruoyi.common.exception.ServiceException) error).getCode())) {
                jdbc.update("UPDATE vls_cloud_device_run SET state=CASE WHEN state IN ('RUNNING','DEGRADED') THEN 'UNKNOWN' ELSE state END,"
                    + "message='统一平台算力原执行目录待恢复，保留任务等待同步' WHERE id=? AND lease_owner=?", id, worker);
                return;
            }
            Integer admitted = jdbc.queryForObject("SELECT dispatched FROM vls_cloud_device_run WHERE id=?", Integer.class, id);
            if (admitted != null && admitted >= 2) jdbc.update("UPDATE vls_cloud_device_run SET state='UNKNOWN',message='执行或证据归档状态待确认，后台将重试；不会重复启动或提前释放GPU' WHERE id=? AND lease_owner=?", id, worker);
            else terminal(id, "FAILED", "RESOURCE".equals(phase) ? "执行资源校验失败，请核对当前后台的YAML资源绑定与运行快照"
                : "GPU_CONNECT".equals(phase) ? "GPU连接失败，请核对后台SSH身份与网络"
                : error instanceof ModelArtifactObjectStore.ArchiveReadException ? "当前环境无法读取所选模型权重，请检查原归档存储连接"
                : "MODEL_ARCHIVE_CHANGED".equals(error.getMessage()) || "MODEL_CHECKSUM_MISMATCH".equals(error.getMessage())
                    ? "所选模型权重与保存的版本不一致，已停止推理"
                : "准备失败，请核对检测运行环境、模型归档和摄像机授权", System.currentTimeMillis(), deploymentNodeId);
            log.warn("Cloud AI reconciliation {} at {}: {} origin={}", id, phase, error.getClass().getSimpleName(),
                error.getStackTrace().length == 0 ? "unknown" : error.getStackTrace()[0].toString());
        } finally {
            if (previous == null) TenantContextHolder.clear(); else TenantContextHolder.setTenantId(previous);
            jdbc.update("UPDATE vls_cloud_device_run SET lease_owner=NULL,lease_until=? WHERE id=? AND lease_owner=?", System.currentTimeMillis()+5000, id, worker);
            active.remove(id);
        }
    }

    private String python(ComputeSsh.Connection connection, ComputeNode node) throws IOException {
        String isolated = node.getWorkDir() + "/.cloud-ai-runtime-v1/bin/python";
        String selected = connection.execute("if test -x " + quote(isolated) + "; then printf isolated; else printf base; fi",20).trim();
        return "env -u PYTHONHOME PYTHONPATH='' PYTHONNOUSERSITE=1 " + quote("isolated".equals(selected) ? isolated : node.getPythonPath()) + " -B";
    }
    private void prepare(ComputeSsh.Connection connection, ComputeNode node, String python, String root, Map<String,Object> run, ObjectNode snapshot) throws IOException {
        connection.execute(python + " -c " + quote("import aiortc,aiohttp,av,cv2,torch,ultralytics; assert aiortc.__version__=='1.14.0'; assert ultralytics.__version__=='8.3.240'"),30);
        for (JsonNode rule : snapshot.path("rules")) {
            if (CloudPassageRules.tracked(rule)) {
                connection.execute(python + " -c " + quote("import sqlite3; from scipy.optimize import linear_sum_assignment"), 30);
                break;
            }
        }
        connection.mkdir(root + "/models");
        connection.execute("chmod 700 -- " + quote(root) + " " + quote(root+"/models"),20);
        for (String script : Arrays.asList("cloud_ai_runner.py","cloud_ai_media.py","detection_flow.py","flow_inference.py","four_task_runtime.py","line_crossing.py","stage_detect_preset.py","camera_rtc_receiver.py","camera_rtc_tls.py","gpu_shared_queue.py")) {
            String resource = ("gpu_shared_queue.py".equals(script) || "four_task_runtime.py".equals(script) ? "training/" : "cloud_ai_runner.py".equals(script) ? "clouddevice/" : "cloudai/") + script;
            try (InputStream input = new ClassPathResource(resource).getInputStream()) { putAtomic(connection, root+"/"+script, StreamUtils.copyToString(input,StandardCharsets.UTF_8)); }
        }
        for (JsonNode model : snapshot.path("models")) {
            if (!model.path("modelId").asText().matches("-?[0-9]{1,19}")) throw new IOException("INVALID_MODEL_ID");
            if (Long.toString(CloudDevicePreset.MODEL_ID).equals(model.path("modelId").asText())) {
                if (!CloudDevicePreset.ALGORITHM_ID.equals(model.path("algorithmId").asText())
                        || !CloudDevicePreset.validArtifact(model)) throw new IOException("INVALID_DETECT_PRESET");
                connection.execute(python + " " + quote(root + "/stage_detect_preset.py") + " " + quote(node.getWorkDir())
                    + " " + quote(root) + " " + quote(model.path("sha256").asText()) + " " + model.path("size").asLong(), 90);
                continue;
            }
            ModelArtifactObjectStore.StoredArtifact artifact = models.inferenceArtifact(
                model.path("path").asText(), model.path("sha256").asText(), model.path("size").asLong());
            if (artifact == null) throw new IOException("MODEL_ARCHIVE_CHANGED");
            Path temporary = Files.createTempFile("cloud-ai-model-", ".pt");
            try {
                try (OutputStream output = Files.newOutputStream(temporary)) { models.stream(artifact, output); }
                if (Files.size(temporary) != artifact.getFileSize() || !model.path("sha256").asText().equals(sha(temporary))) throw new IOException("MODEL_CHECKSUM_MISMATCH");
                String target = root + "/models/" + model.path("modelId").asText() + ".pt";
                try (InputStream input = Files.newInputStream(temporary)) { connection.put(target+".tmp",input); }
                connection.execute("chmod 600 -- " + quote(target+".tmp") + " && mv -- " + quote(target+".tmp") + " " + quote(target),20);
            } finally { Files.deleteIfExists(temporary); }
        }
        ObjectNode config = snapshot.deepCopy();
        for (JsonNode model : config.path("models")) ((ObjectNode)model).remove("path");
        for (JsonNode rule : config.path("rules")) {
            ((ObjectNode)rule).remove("path");
            for (JsonNode step : rule.path("steps")) {
                ((ObjectNode)step).remove(Arrays.asList("providerIdentity", "prompt"));
                for (JsonNode member : step.path("models")) ((ObjectNode)member).remove(Arrays.asList("providerIdentity", "prompt"));
            }
        }
        config.put("kind","CLOUD_AI"); config.put("runId",String.valueOf(run.get("id"))); config.put("gpuIndex",node.getGpuIndex());
        boolean singleFrame = snapshot.has("reviewStep");
        config.put("sourceHandshake", !singleFrame);
        if (singleFrame) {
            byte[] image = reviewEvidence.forGpu(snapshot.path("reviewTask").asLong(), String.valueOf(run.get("id")));
            try (ByteArrayInputStream bytes = new ByteArrayInputStream(image)) {
                connection.put(root + "/review.jpg", bytes);
            }
            try {
                byte[] sum = MessageDigest.getInstance("SHA-256").digest(image);
                StringBuilder hash = new StringBuilder();
                for (byte b : sum) hash.append(String.format("%02x", b & 0xff));
                config.put("frameDigest", hash.toString());
            } catch (java.security.NoSuchAlgorithmException unavailable) { throw new IOException("SHA256_UNAVAILABLE"); }
        }
        config.put("plannedEnd",run.get("planned_end") == null ? null : ((Number)run.get("planned_end")).longValue());
        config.put("durationSeconds",run.get("duration_seconds") == null ? null : ((Number)run.get("duration_seconds")).intValue());
        ArrayNode cameras = config.putArray("cameras");
        for (JsonNode camera : snapshot.path("cameras")) cameras.add(sources.resolve(camera.path("grantId").asText(), String.valueOf(run.get("tenant_id")), CloudAiSources.grantOwner(camera, run.get("actor_id"))));
        if (snapshot.path("shared").asBoolean()) config.set("sharedQueue", service.read(service.write(queue.configuration(node,String.valueOf(run.get("id")),snapshot.path("queueOwner").asText()))));
        config.put("dispatchedAt",System.currentTimeMillis());
        putAtomic(connection,root+"/job.json",config.toString());
    }
    private JsonNode archivePassages(ComputeSsh.Connection connection, String python, String root,
                                     Map<String,Object> run, JsonNode snapshot, JsonNode state) throws IOException {
        // Each acknowledgement follows a committed transaction. Leave large backlogs for the next scan.
        for (int batch = 0; batch < 4; batch++) {
            long sequence = passages.ingest(run, snapshot, state);
            if (sequence == 0) break;
            state = command(connection, python, root, "ack-passages", Long.toString(sequence));
        }
        return state;
    }

    private void archive(ComputeSsh.Connection connection, String python, String root, Map<String,Object> run, JsonNode snapshot, JsonNode state) throws IOException {
        for (JsonNode entry : state.path("manifest").path("events")) {
            String id = entry.path("id").asText(); if (!id.matches("[a-f0-9-]{36}")) throw new IOException("INVALID_EVENT_ID");
            List<String> archived = jdbc.queryForList("SELECT media_state FROM vls_cloud_device_event WHERE id=? AND run_id=? AND tenant_id=?",String.class,id,run.get("id"),run.get("tenant_id"));
            if (!archived.isEmpty() && !"PENDING".equals(archived.get(0))) { command(connection,python,root,"ack",id); continue; }
            String directory = root+"/events/"+id;
            Path temporary = Files.createTempFile("cloud-ai-evidence-", ".bin");
            try {
                connection.downloadBounded(directory+"/event.json",temporary,1024*1024);
                JsonNode report = service.read(new String(Files.readAllBytes(temporary),StandardCharsets.UTF_8));
                if (!id.equals(report.path("id").asText())) throw new IOException("EVENT_ID_CHANGED");
                JsonNode camera = CloudAiEvents.member(snapshot.path("cameras"),"grantId",report.path("cameraKey").asText());
                Map<String,String> stored = new LinkedHashMap<>();
                for (String role : Arrays.asList("original","annotated","video")) {
                    JsonNode file = report.path("files").path(role); if (file.isMissingNode()) continue;
                    if ("video".equals(role) && "PENDING".equals(report.path("mediaState").asText())) continue;
                    long maximum = "video".equals(role) ? 256L*1024*1024 : 16L*1024*1024;
                    String name = role + ("video".equals(role) ? ".mp4" : ".jpg");
                    connection.downloadBounded(directory+"/"+name,temporary,maximum);
                    stored.put(role,evidence.archive(temporary,String.valueOf(run.get("id")),id,role,camera.path("deviceId").asText(),file.path("size").asLong(),file.path("sha256").asText()));
                }
                events.ingest(run,report,stored);
                if (!"PENDING".equals(report.path("mediaState").asText())) command(connection,python,root,"ack",id);
            } finally { Files.deleteIfExists(temporary); }
        }
    }
    private JsonNode command(ComputeSsh.Connection connection, String python, String root, String action, String eventId) throws IOException {
        String result = connection.execute(python+" "+quote(root+"/cloud_ai_runner.py")+" "+quote(action)+" "+quote(root+"/job.json")+(eventId==null?"":" "+quote(eventId)),45);
        int marker = result.lastIndexOf("VLS_CLOUD_AI="); if (marker < 0) throw new IOException("RUNNER_REPLY_MISSING");
        return service.read(result.substring(marker+13).trim());
    }
    private void release(ComputeSsh.Connection connection, String python, String root, JsonNode state) throws IOException {
        command(connection,python,root,"release",null);
    }
    private String executionRef(String id) { return "device:" + id; }

    private void terminal(String id, String state, String message, long endedAt, Long releasedNodeId) {
        String sql = "UPDATE vls_cloud_device_run SET state=?,message=?,ended_at=? WHERE id=? AND lease_owner=?";
        if (releasedNodeId == null) {
            jdbc.update(sql, state, message, endedAt, id, worker);
            return;
        }
        new TransactionTemplate(transactions).executeWithoutResult(tx -> {
            if (jdbc.update(sql, state, message, endedAt, id, worker) == 1)
                executionCoordinator.enqueueRelease(releasedNodeId, executionRef(id));
        });
    }
    private static Long nullableLong(JsonNode value, String key) { return value.path(key).isNumber() ? value.path(key).asLong() : null; }
    static void putAtomic(ComputeSsh.Connection connection, String path, String value) throws IOException {
        String temporary = path+"."+UUID.randomUUID()+".tmp"; connection.putText(temporary,value);
        connection.execute("chmod 600 -- "+quote(temporary)+" && mv -- "+quote(temporary)+" "+quote(path),20);
    }
    static String sha(Path path) throws IOException {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256"); byte[] buffer = new byte[65536];
            try (InputStream input = Files.newInputStream(path)) { int length; while((length=input.read(buffer))!=-1) digest.update(buffer,0,length); }
            StringBuilder value = new StringBuilder(); for(byte b:digest.digest()) value.append(String.format("%02x",b&255)); return value.toString();
        } catch(java.security.NoSuchAlgorithmException error) { throw new IOException(error); }
    }
    @PreDestroy public void shutdown() { executor.shutdown(); }
}
