package com.ruoyi.vlstream.test.vlstream.cloudai;

import cn.dev33.satoken.SaManager;
import cn.dev33.satoken.context.*;
import cn.dev33.satoken.servlet.model.*;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.common.helper.LoginHelper;
import com.ruoyi.common.helper.TenantContextHolder;
import com.ruoyi.vlstream.test.vlstream.compute.*;
import com.ruoyi.vlstream.test.vlstream.pojo.entity.LlmProvider;
import com.ruoyi.vlstream.test.vlstream.service.LlmReviewManagementService;
import org.junit.jupiter.api.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** Exercises the real storage transitions without starting a camera, contacting a GPU or sending any image. */
@Tag("dev")
public class CloudFlowPersistenceTest {
    private final DriverManagerDataSource db = new DriverManagerDataSource(
        "jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=MySQL;DB_CLOSE_DELAY=-1;DATABASE_TO_LOWER=TRUE", "sa", "");
    private final JdbcTemplate jdbc = new JdbcTemplate(db);
    private final TransactionTemplate tx = new TransactionTemplate(new DataSourceTransactionManager(db));
    private final ObjectMapper json = new ObjectMapper();
    private final CloudAiSources sources = mock(CloudAiSources.class);
    private final ComputeSharedQueueService queue = mock(ComputeSharedQueueService.class);
    private final ComputeNodeService nodes = mock(ComputeNodeService.class);
    private final ConfiguredComputeRegistry registry = mock(ConfiguredComputeRegistry.class);
    private final CloudGpuAllocator allocator = mock(CloudGpuAllocator.class);
    private final LlmReviewManagementService providers = mock(LlmReviewManagementService.class);
    private final CloudDeviceService devices = new CloudDeviceService(jdbc, json, nodes, registry, queue, sources,
        null, null, providers, null);
    private final CloudVisionRules direct = new CloudVisionRules(devices, sources, providers, jdbc);
    private final CloudFlowService service = new CloudFlowService(jdbc, devices, direct, sources, providers);
    private final ObjectNode weight = json.createObjectNode().put("modelId", "-15").put("name", "面板")
        .put("path", "/archive/weight").put("sha256", "frozen").put("annotationType", "semantic_segmentation");
    private SaTokenContext previous;

    public static String extract(String value, String path) throws Exception {
        return new ObjectMapper().readTree(value).path(path.substring(2)).asText();
    }

    public static String unquote(String value) { return value; }

    private void login(String tenant, String actor) {
        TenantContextHolder.setTenantId(tenant);
        SaHolder.getStorage().set(LoginHelper.USER_KEY, actor);
    }

    @BeforeEach void setup() {
        previous = SaManager.getSaTokenContext();
        SaManager.setSaTokenContext(new SaTokenContextForThreadLocal());
        MockHttpServletRequest http = new MockHttpServletRequest();
        SaTokenContextForThreadLocalStorage.setBox(new SaRequestForServlet(http),
            new SaResponseForServlet(new MockHttpServletResponse()), new SaStorageForServlet(http));
        login("A", "creator");
        jdbc.execute("CREATE ALIAS JSON_EXTRACT FOR '" + getClass().getName() + ".extract'");
        jdbc.execute("CREATE ALIAS JSON_UNQUOTE FOR '" + getClass().getName() + ".unquote'");
        String owner = "tenant_id VARCHAR,actor_id VARCHAR,scope VARCHAR,";
        String camera = "protocol VARCHAR,device_row_id BIGINT,";
        String snapshot = "camera_json VARCHAR,enabled INT,revision INT DEFAULT 1,deleted_at BIGINT DEFAULT 0,create_time TIMESTAMP DEFAULT CURRENT_TIMESTAMP";
        jdbc.execute("CREATE TABLE vls_cloud_device_owner(" + owner + "PRIMARY KEY(tenant_id,actor_id,scope))");
        jdbc.execute("CREATE TABLE vls_cloud_managed_camera(" + owner + camera + "added_at BIGINT DEFAULT 0,"
            + "PRIMARY KEY(tenant_id,actor_id,scope,protocol,device_row_id))");
        jdbc.execute("CREATE TABLE vls_cloud_device_operation(" + owner + "id VARCHAR,request_hash VARCHAR,PRIMARY KEY(tenant_id,actor_id,scope,id))");
        jdbc.execute("CREATE TABLE vls_cloud_device_group(" + owner + "id VARCHAR PRIMARY KEY,node_id BIGINT,resource_json VARCHAR,"
            + "revision INT DEFAULT 1,retry_at BIGINT DEFAULT 0,run_id VARCHAR)");
        jdbc.execute("CREATE TABLE vls_cloud_device_binding(" + owner + "id VARCHAR PRIMARY KEY,group_id VARCHAR,camera_key VARCHAR,"
            + "algorithm_id VARCHAR(32),rule_json VARCHAR,review_provider_id BIGINT,review_prompt VARCHAR," + snapshot + ")");
        jdbc.execute("CREATE TABLE vls_cloud_device_run(id VARCHAR,tenant_id VARCHAR,actor_id VARCHAR,scene_id VARCHAR,"
            + "snapshot_json VARCHAR,cancel_requested INT DEFAULT 0,state VARCHAR,message VARCHAR,detail_json VARCHAR,ended_at BIGINT)");
        jdbc.execute("CREATE TABLE vls_cloud_vision_rule(" + owner + "id VARCHAR PRIMARY KEY," + camera
            + "fingerprint VARCHAR,provider_id BIGINT,model_name VARCHAR,prompt VARCHAR,change_only INT,interval_seconds INT,"
            + "origin VARCHAR,state VARCHAR,input_mode VARCHAR,matched INT,message VARCHAR,last_check BIGINT,last_event_id BIGINT,"
            + "lease_until BIGINT DEFAULT 0,retry_at BIGINT,delay_seconds INT,missed_windows INT,target_interval_ms INT,"
            + "confidence_percent INT," + snapshot + ")");
        ReflectionTestUtils.setField(devices, "executionMode", "multi");
        ReflectionTestUtils.setField(devices, "allocator", allocator);
        when(queue.executionEnvironment()).thenReturn("local");
        ObjectNode source = json.createObjectNode().put("grantId", "source").put("name", "东门")
            .put("protocol","RTSP").put("deviceRowId","7").put("streamId","main");
        when(sources.owned("source")).thenReturn(source);
        when(sources.owned("source","A","creator")).thenReturn(source);
        LlmProvider jev = new LlmProvider();
        jev.setBaseUrl("https://example.invalid/v1");
        jev.setModelName("jev-1.14.0");
        jev.setEnabled(true);
        when(providers.requireAvailable(5L)).thenReturn(jev);
        weight.putObject("labels").put("0","background").put("1","panel");
        when(allocator.weights(anyList())).thenReturn(Collections.singletonMap(-15L, weight));
        when(allocator.select(anyMap())).thenReturn(3L);
        ComputeNode node = mock(ComputeNode.class);
        when(node.getBillingType()).thenReturn("FREE");
        when(node.getProvider()).thenReturn("self");
        when(node.getId()).thenReturn(3L);
        when(node.getName()).thenReturn("GPU");
        when(registry.canonicalId(3L)).thenReturn(3L);
        when(nodes.get(3L)).thenReturn(node);
        when(nodes.requireReady(3L)).thenReturn(node);
        when(nodes.canUsePrivate(node)).thenReturn(true);
    }

    @AfterEach void tearDown() {
        TenantContextHolder.clear();
        SaTokenContextForThreadLocalStorage.clearBox();
        SaManager.setSaTokenContext(previous);
    }

    private CloudDetectionPlan plan(boolean useGpu) throws Exception {
        CloudDetectionPlan input = json.readValue("{\"name\":\"门口\",\"cameras\":[\"source\"],\"steps\":["
            + (useGpu ? "{\"kind\":\"SMALL\",\"modelId\":\"-15\",\"classes\":[1]}," : "")
            + "{\"kind\":\"JEV\",\"providerId\":\"5\",\"prompt\":\"面板是否可见\"}]}", CloudDetectionPlan.class);
        input.operationId = UUID.randomUUID().toString();
        return input;
    }

    private ObjectNode one() {
        List<ObjectNode> rows = service.list("RTSP","7",true);
        assertEquals(1, rows.size());
        ObjectNode item = rows.get(0);
        for (String internal : Arrays.asList("weights", "_grantOwner", "providerIdentity", "grantId", "/archive/", "nodeId"))
            assertFalse(item.toString().contains(internal), internal);
        return item;
    }

    private void change(ObjectNode row, boolean enabled, boolean delete) {
        tx.executeWithoutResult(ignored -> service.change(row.path("id").asText(), row.path("revision").asInt(), enabled, delete, true));
    }

    @Test void secondarySpatialRuleAndLongConditionSurviveDraftEditAndRunnerPreparation() throws Exception {
        weight.put("annotationType", "object_detection");
        ObjectNode second = weight.deepCopy().put("modelId", "-16").put("name", "第二个模型").put("sha256", "frozen2");
        Map<Long,ObjectNode> weights = new LinkedHashMap<>();
        weights.put(-15L, weight);
        weights.put(-16L, second);
        when(allocator.weights(anyList())).thenReturn(weights);
        CloudDetectionPlan input = plan(true);
        CloudDetectionPlan.Step first = input.steps.get(0);
        CloudDetectionPlan.Step other = new CloudDetectionPlan.Step();
        other.kind = "SMALL";
        other.modelId = -16L;
        other.lineCrossing = json.createObjectNode().put("classId", 1).put("positiveIn", true)
            .put("ax", .2).put("ay", .5).put("bx", .8).put("by", .5);
        CloudDetectionPlan.Step group = new CloudDetectionPlan.Step();
        group.kind = "SMALL";
        group.models = Arrays.asList(first, other);
        input.steps.set(0, group);
        String prompt = String.join("", Collections.nCopies(1999, "甲")) + "乙";
        input.steps.get(1).prompt = prompt;
        tx.executeWithoutResult(ignored -> service.save(null, input, true));
        ObjectNode saved = one();
        assertTrue(saved.at("/steps/0/models/0/lineCrossing").isMissingNode());
        assertEquals(.5, saved.at("/steps/0/models/1/lineCrossing/ay").asDouble());
        assertEquals("HIT", saved.at("/steps/1/when").asText());
        assertEquals(prompt, saved.at("/steps/1/prompt").asText());
        input.operationId = UUID.randomUUID().toString();
        input.revision = saved.path("revision").asInt();
        first.lineCrossing = ((ObjectNode)other.lineCrossing).deepCopy().put("ay", .3);
        tx.executeWithoutResult(ignored -> service.save(saved.path("id").asText(), input, true));
        change(one(), true, false);
        ObjectNode run = devices.aggregate(jdbc.queryForObject("SELECT id FROM vls_cloud_device_group", String.class));
        assertEquals(2, run.path("models").size());
        assertEquals(.3, run.at("/rules/0/steps/0/models/0/lineCrossing/ay").asDouble());
        assertEquals(.5, run.at("/rules/0/steps/0/models/1/lineCrossing/ay").asDouble());
        assertEquals(prompt, run.at("/rules/0/steps/1/prompt").asText());
    }

    @Test void spatialPresetCanBeDraftedOfflineAndOnlyRunsAfterItsArtifactIsVerified() throws Exception {
        CloudDetectionPlan input = plan(true);
        CloudDetectionPlan.Step first = input.steps.get(0);
        first.modelId = 0L;
        first.lineCrossing = json.createObjectNode().put("classId", 0).put("positiveIn", true)
            .put("ax", .2).put("ay", .5).put("bx", .8).put("by", .5);
        when(allocator.weights(anyList())).thenReturn(Collections.singletonMap(0L, null));
        tx.executeWithoutResult(ignored -> service.save(null, input, true));
        ObjectNode draft = one();
        assertFalse(draft.has("nodeName"));
        assertEquals(.5, draft.at("/steps/0/lineCrossing/ay").asDouble());
        verify(allocator, never()).select(anyMap());
        assertThrows(ServiceException.class, () -> change(draft, true, false));
        assertEquals(draft, one());
        ComputeNode node = nodes.get(3L);
        when(node.isEnabled()).thenReturn(true);
        when(node.getProbeState()).thenReturn("READY");
        ObjectNode proof = json.createObjectNode().put("contractVersion", 1).put("ready", true).put("ultralytics", "8.3.240");
        proof.putObject("detectPreset").put("filename", "yolov8m.pt").put("size", 100)
            .put("sha256", String.join("", Collections.nCopies(64, "a"))).set("labels", CloudDevicePreset.definition(json).get("labels"));
        when(node.getProbeJson()).thenReturn(proof.toString());
        change(draft, true, false);
        ObjectNode active = one();
        assertEquals("GPU", active.path("nodeName").asText());
        ObjectNode aggregate = devices.aggregate(jdbc.queryForObject("SELECT id FROM vls_cloud_device_group", String.class));
        assertEquals(64, aggregate.at("/models/0/sha256").asText().length());
        assertTrue(aggregate.at("/rules/0/lineCrossing/positiveIn").asBoolean());
        assertEquals("HIT", aggregate.at("/rules/0/steps/1/when").asText());
        assertFalse(aggregate.at("/rules/0").has("modelId"));
    }

    @Test void editingALegacyBindingRequiresItsRevisionAndReviewPermission() throws Exception {
        CloudDetectionPlan input = plan(true);
        input.enabled = true;
        tx.executeWithoutResult(ignored -> service.save(null, input, true));
        ObjectNode saved = one();
        String id = saved.path("id").asText();
        jdbc.update("UPDATE vls_cloud_device_binding SET algorithm_id='old',review_provider_id=5,rule_json='{}' WHERE id=?", id);
        input.legacyBinding = true;
        input.operationId = UUID.randomUUID().toString();
        input.steps.remove(1);
        input.revision = saved.path("revision").asInt();
        assertThrows(ServiceException.class, () -> tx.executeWithoutResult(ignored -> service.save(id, input, false)));
        input.revision++;
        assertThrows(ServiceException.class, () -> tx.executeWithoutResult(ignored -> service.save(id, input, true)));
        input.revision--;
        tx.executeWithoutResult(ignored -> service.save(id, input, true));
        assertEquals(id, one().path("id").asText());
        assertNull(jdbc.queryForObject("SELECT review_provider_id FROM vls_cloud_device_binding WHERE id=?", Long.class, id));
    }

    @Test void teammateActivatesDraftAndRelaysOnlyThroughOriginalGrant() throws Exception {
        CloudDetectionPlan input = plan(true);
        tx.executeWithoutResult(ignored -> service.save(null, input, true));
        tx.executeWithoutResult(ignored -> service.save(null, input, true)); // lost response
        verify(allocator, never()).select(anyMap());
        ObjectNode draft = one();
        assertFalse(draft.path("enabled").asBoolean());
        assertFalse(draft.at("/steps/0/alert").asBoolean());
        assertTrue(draft.at("/steps/1/alert").asBoolean());
        assertTrue(service.list("RTSP", "7", false).isEmpty());
        login("B", "teammate");
        assertTrue(service.list("RTSP","7",true).isEmpty());
        assertThrows(ServiceException.class, () -> change(draft, true, false));
        login("A","teammate");
        assertEquals(draft, one());
        weight.put("sha256", "new version");
        assertThrows(ServiceException.class, () -> change(draft, true, false));
        assertEquals(draft, one());
        weight.put("sha256", "frozen");
        change(draft, true, false);
        ObjectNode running = one();
        assertTrue(running.path("enabled").asBoolean());
        assertEquals("QUEUED", running.path("state").asText());
        assertThrows(ServiceException.class, () -> change(draft, true, false));
        String group = jdbc.queryForObject("SELECT id FROM vls_cloud_device_group", String.class);
        ObjectNode aggregate = devices.aggregate(group);
        assertEquals("creator", aggregate.at("/cameras/0/_grantOwner").asText());
        assertEquals(1, aggregate.path("models").size());
        jdbc.update("INSERT INTO vls_cloud_device_run(id,tenant_id,actor_id,scene_id,state) VALUES('run','A','teammate',?,'RUNNING')", group);
        Map<String,Object> run = jdbc.queryForMap("SELECT * FROM vls_cloud_device_run WHERE id='run'");
        CloudFlowRelay relay = new CloudFlowRelay(jdbc,json,null,sources,null);
        try {
            ReflectionTestUtils.invokeMethod(relay, "checkActive", run, aggregate, aggregate.at("/rules/0"));
            verify(sources).resolve("source","A","creator");
            change(running, false, false);
            assertThrows(ServiceException.class, () -> ReflectionTestUtils.invokeMethod(relay, "checkActive", run,
                aggregate, aggregate.at("/rules/0")));
            verify(sources, times(1)).resolve(anyString(), anyString(), anyString());
            assertEquals("DISABLED", one().path("state").asText());
        } finally { relay.shutdown(); }
    }

    @Test void offlineIsReversibleAndNeverOverridesManualStopOrAnotherScope() throws Exception {
        jdbc.execute("ALTER TABLE vls_cloud_vision_rule ADD lease_key VARCHAR");
        jdbc.execute("CREATE TABLE vls_audio_monitor_rule(id VARCHAR,tenant_id VARCHAR,actor_id VARCHAR,revision INT,"
            + "camera_json VARCHAR,runtime_state VARCHAR,scope VARCHAR,enabled INT,is_deleted INT,source_mode VARCHAR,"
            + "runtime_message VARCHAR,last_heartbeat_at BIGINT)");
        CloudCameraPresence presence = new CloudCameraPresence(jdbc, devices, sources, tx);
        CloudDetectionPlan a = plan(false);
        a.enabled = true;
        tx.executeWithoutResult(ignored -> service.save(null,a,true));
        jdbc.update("UPDATE vls_cloud_vision_rule SET state='RUNNING',lease_key='test',lease_until=?", System.currentTimeMillis()+50000);
        jdbc.update("INSERT INTO vls_audio_monitor_rule SELECT id,tenant_id,actor_id,revision,camera_json,'RUNNING',scope,1,0,'CAMERA',NULL,NULL FROM vls_cloud_vision_rule");
        jdbc.update("INSERT INTO vls_audio_monitor_rule SELECT id,tenant_id,actor_id,revision,camera_json,'RUNNING','other:multi',1,0,'CAMERA',NULL,NULL FROM vls_cloud_vision_rule");
        when(sources.resolve("source","A","creator")).thenThrow(new ServiceException("授权不可用"))
            .thenThrow(new ServiceException("设备离线")).thenReturn(json.createObjectNode().put("online",true))
            .thenReturn(json.createObjectNode().put("online",false)).thenReturn(json.createObjectNode().put("state","ONLINE"));
        presence.synchronize();
        assertEquals("RUNNING",one().path("state").asText());
        presence.synchronize();
        assertEquals("PAUSED_OFFLINE",one().path("state").asText());
        assertTrue(one().path("enabled").asBoolean());
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM vls_audio_monitor_rule WHERE runtime_state='PAUSED_OFFLINE'",Integer.class));
        assertEquals(0, jdbc.queryForObject("SELECT lease_until FROM vls_cloud_vision_rule",Long.class));
        presence.synchronize();
        assertEquals("QUEUED",one().path("state").asText());
        presence.synchronize();
        assertEquals("PAUSED_OFFLINE",one().path("state").asText());
        change(one(),false,false);
        presence.synchronize();
        assertEquals("DISABLED",one().path("state").asText());
        assertEquals("QUEUED",jdbc.queryForObject("SELECT runtime_state FROM vls_audio_monitor_rule WHERE scope='local:multi'",String.class));
        assertEquals("RUNNING",jdbc.queryForObject("SELECT runtime_state FROM vls_audio_monitor_rule WHERE scope='other:multi'",String.class));
    }

    @Test void aRetriedClipKeepsOneFrameHistoryAndBothAttempts() throws Exception {
        CloudDetectionPlan input = plan(false);
        tx.executeWithoutResult(ignored -> service.save(null, input, true));
        String flow = one().path("id").asText();
        Map<String,Object> row = jdbc.queryForMap("SELECT * FROM vls_cloud_vision_rule WHERE id=?", flow);
        jdbc.execute("CREATE TABLE vls_cloud_detection_sample(id BIGINT AUTO_INCREMENT PRIMARY KEY,tenant_id VARCHAR,"
            + "actor_id VARCHAR,scope VARCHAR,flow_id VARCHAR,revision INT,sample_key VARCHAR,needs_review INT,detail_json VARCHAR,"
            + "finished_at BIGINT,preview_slot VARCHAR,preview_at BIGINT,preview_ready INT DEFAULT 0, UNIQUE(scope,sample_key))");
        CloudDetectionHistory history = new CloudDetectionHistory(jdbc,json,devices,sources,new CloudSamplePreviews(jdbc,json));
        ObjectNode model = json.createObjectNode().put("kind","VISION").put("inputMode","VIDEO");
        long at = System.currentTimeMillis() - 9000;
        try (com.ruoyi.vlstream.test.vlstream.service.VisionWindow window = new com.ruoyi.vlstream.test.vlstream.service.VisionWindow()) {
            java.nio.file.Path folder = window.imagePath().getParent();
            java.nio.file.Files.write(folder.resolve("ready"), Long.toString(at).getBytes(java.nio.charset.StandardCharsets.US_ASCII));
            ObjectNode stats = json.createObjectNode().put("videoFrames", 2).put("spanMs", 1100);
            stats.putArray("video").add(at - 1100).add(at);
            java.nio.file.Files.write(folder.resolve("frames.json"), json.writeValueAsBytes(stats));
            history.direct(row, "lease", window, 0, 0, model, FlowNode.failure(model), at, at + 8100, true);
        }
        JsonNode records = json.valueToTree(history.list(flow, null, null, true)).path("records");
        assertEquals(1, records.size());
        assertEquals(2, records.at("/0/calls").asInt());
        assertEquals(2, records.at("/0/failed").asInt());
        assertEquals(2, records.at("/0/frames").asInt());
        assertEquals(2, records.at("/0/frameCounts").size());
        assertTrue(records.at("/0/retried").asBoolean());
    }

    @Test void feedbackAndPreviewHaveIndependentStorageAndScopedExpiry() throws Exception {
        CloudDetectionPlan a = plan(false);
        tx.executeWithoutResult(ignored -> service.save(null,a,true));
        String flow = one().path("id").asText();
        String scope = "local:multi";
        jdbc.execute("CREATE TABLE vls_cloud_detection_sample(id BIGINT AUTO_INCREMENT PRIMARY KEY,tenant_id VARCHAR,"
            + "actor_id VARCHAR,scope VARCHAR,flow_id VARCHAR,revision INT,sample_key VARCHAR,needs_review INT,detail_json VARCHAR,"
            + "finished_at BIGINT,preview_slot VARCHAR,preview_target VARCHAR,preview_at BIGINT,preview_retry BIGINT DEFAULT 0,"
            + "preview_ready INT DEFAULT 0, UNIQUE(scope,preview_slot), UNIQUE(scope,sample_key))");
        CloudSamplePreviews previews = spy(new CloudSamplePreviews(jdbc,json));
        CloudDetectionHistory history = new CloudDetectionHistory(jdbc,json,devices,sources,previews);
        com.ruoyi.oss.core.OssClient oss = mock(com.ruoyi.oss.core.OssClient.class);
        String hash = String.join("", Collections.nCopies(64,"a"));
        doReturn(new com.ruoyi.oss.factory.OssFactory.StorageTarget("primary","bucket",hash)).when(previews).target();
        doReturn(oss).when(previews).client(any());
        long now = System.currentTimeMillis() - 3000;
        ObjectNode camera = json.createObjectNode().put("protocol","RTSP").put("deviceRowId","7");
        String slot = CloudSamplePreviews.slot(scope,"A","creator",camera,now);
        assertEquals(slot, CloudSamplePreviews.slot(scope,"A","teammate",camera,now));
        assertNotEquals(slot, CloudSamplePreviews.slot(scope,"B","creator",camera,now));
        assertNotEquals(slot, CloudSamplePreviews.slot(scope,"A","creator",camera,now+3000));
        String payload = json.createObjectNode().put("slot",slot).put("frames",4).put("feedback","reviewed").toString();
        for (int i = 0; i < 43; i++)
            jdbc.update("INSERT INTO vls_cloud_detection_sample(tenant_id,actor_id,scope,flow_id,revision,sample_key,needs_review,detail_json,finished_at)"
                + " VALUES('A','creator',?,?,1,?,1,?,?)",i==42?"other:multi":scope,flow,
                i==0 ? hash : i==1 ? hash.replace('a','b') : "sample"+i,payload,now);
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        javax.imageio.ImageIO.write(new java.awt.image.BufferedImage(160,90,1),"jpg",out);
        byte[] jpg = out.toByteArray();
        previews.upload("A",scope,slot,hash,now,jpg);
        previews.upload("A",scope,slot,hash.replace('a','b'),now,jpg);
        verify(oss, times(1)).upload(any(byte[].class),startsWith("cloud-detection-previews/"),eq("image/jpeg"));
        when(oss.getObjectContent(anyString())).thenReturn(new java.io.ByteArrayInputStream(jpg));
        login("A","teammate");
        JsonNode latest = json.valueToTree(history.list(flow,null,null,true));
        assertTrue(latest.path("more").asBoolean());
        assertEquals(40,latest.path("records").size());
        assertEquals(now,latest.at("/records/0/previewAt").asLong());
        assertFalse(latest.toString().contains("slot"));
        assertEquals(2, json.valueToTree(history.list(flow,now,3L,true)).path("records").size());
        assertEquals(Base64.getEncoder().encodeToString(jpg),history.preview(flow,2L,true));
        assertThrows(ServiceException.class, () -> history.list(flow,null,null,false));
        login("B","teammate");
        assertThrows(ServiceException.class, () -> history.preview(flow,2L,true));
        login("A","creator");
        jdbc.update("UPDATE vls_cloud_detection_sample SET finished_at=1,preview_at=CASE WHEN preview_ready=1 THEN 1 END");
        assertTrue(json.valueToTree(history.list(flow,null,null,true)).path("records").isEmpty());
        doThrow(new RuntimeException()).doNothing().when(oss).delete(anyString());
        previews.clean(scope, now);
        assertEquals("{}",jdbc.queryForObject("SELECT detail_json FROM vls_cloud_detection_sample WHERE id=1",String.class));
        jdbc.update("UPDATE vls_cloud_detection_sample SET preview_retry=0");
        previews.clean(scope, now);
        verify(oss,times(2)).delete(startsWith("cloud-detection-previews/"));
        doNothing().when(previews).expire(anyString(),anyLong());
        history.expire();
        assertEquals("other:multi",jdbc.queryForObject("SELECT scope FROM vls_cloud_detection_sample",String.class));
        previews.stop();
    }

    @Test void directFlowsDefaultToRealtimeAndExistingPoliciesSurviveOldClients() throws Exception {
        CloudDetectionPlan created = plan(false);
        tx.executeWithoutResult(ignored -> service.save(null, created, true));
        ObjectNode saved = one();
        String id = saved.path("id").asText();
        assertEquals("REALTIME", saved.path("detectionMode").asText());
        CloudDetectionPlan edited = plan(false);
        edited.revision = saved.path("revision").asInt();
        edited.detectionMode = "COMPLETE";
        tx.executeWithoutResult(ignored -> service.save(id, edited, true));
        assertEquals("COMPLETE", one().path("detectionMode").asText());

        CloudDetectionPlan olderClient = plan(false);
        olderClient.revision = one().path("revision").asInt();
        tx.executeWithoutResult(ignored -> service.save(id, olderClient, true));
        assertEquals("COMPLETE", one().path("detectionMode").asText());

        ObjectNode camera = (ObjectNode)json.readTree(jdbc.queryForObject(
            "SELECT camera_json FROM vls_cloud_vision_rule WHERE id=?", String.class, id));
        ((ObjectNode)camera.get("flow")).remove("detectionMode");
        jdbc.update("UPDATE vls_cloud_vision_rule SET camera_json=? WHERE id=?", camera.toString(), id);
        CloudDetectionPlan legacy = plan(false);
        legacy.revision = one().path("revision").asInt();
        tx.executeWithoutResult(ignored -> service.save(id, legacy, true));
        assertEquals("COMPLETE", one().path("detectionMode").asText());
        CloudDetectionPlan invalid = plan(false);
        invalid.detectionMode = "UNKNOWN";
        assertThrows(ServiceException.class, () -> service.save(null, invalid, true));
    }

    @Test void sameCameraCanOwnMultipleFlowsAndEngineChangesRetireThePreviousVersion() throws Exception {
        CloudDetectionPlan a = plan(false);
        a.enabled = true;
        tx.executeWithoutResult(ignored -> service.save(null, a, true));
        ObjectNode directFlow = one();
        assertEquals("JEV",directFlow.at("/steps/0/kind").asText());
        verifyNoInteractions(allocator);
        CloudDetectionPlan b = plan(true);
        b.enabled = true;
        tx.executeWithoutResult(ignored -> service.save(null, b, true));
        assertEquals(2, service.list("RTSP","7",true).size());
        change(directFlow, false, true);
        ObjectNode gpu = one();
        assertFalse(gpu.has("detectionMode"));
        CloudDetectionPlan edited = plan(false);
        edited.revision = gpu.path("revision").asInt();
        tx.executeWithoutResult(ignored -> service.save(gpu.path("id").asText(), edited, true));
        assertEquals(1, one().path("steps").size());
        assertThrows(ServiceException.class, () -> change(gpu, true, false));
        ReflectionTestUtils.setField(devices, "executionMode","single");
        assertTrue(service.list("RTSP","7",true).isEmpty());
    }
}
