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
        CloudDetectionPlan edited = plan(false);
        edited.revision = gpu.path("revision").asInt();
        tx.executeWithoutResult(ignored -> service.save(gpu.path("id").asText(), edited, true));
        assertEquals(1, one().path("steps").size());
        assertThrows(ServiceException.class, () -> change(gpu, true, false));
        ReflectionTestUtils.setField(devices, "executionMode","single");
        assertTrue(service.list("RTSP","7",true).isEmpty());
    }
}
