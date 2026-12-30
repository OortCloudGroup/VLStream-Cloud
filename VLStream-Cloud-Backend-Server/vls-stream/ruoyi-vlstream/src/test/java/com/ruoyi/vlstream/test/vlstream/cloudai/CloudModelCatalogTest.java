package com.ruoyi.vlstream.test.vlstream.cloudai;

import cn.dev33.satoken.SaManager;
import cn.dev33.satoken.context.*;
import cn.dev33.satoken.servlet.model.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.common.helper.LoginHelper;
import com.ruoyi.common.helper.TenantContextHolder;
import com.ruoyi.vlstream.test.vlstream.compute.*;
import com.ruoyi.vlstream.test.vlstream.service.ModelArtifactObjectStore;
import com.ruoyi.vlstream.test.vlstream.service.ModelClassFileService;
import org.junit.jupiter.api.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.*;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@Tag("dev")
public class CloudModelCatalogTest {
    // H2 fixture for MySQL's label projection. Only the fixture snapshot's labels are read.
    public static boolean valid(String snapshot) {
        try { return snapshot != null && new ObjectMapper().readTree(snapshot) != null; }
        catch (Exception invalid) { return false; }
    }

    public static String extract(String snapshot, String path) throws Exception {
        if (snapshot == null) return null;
        if (!"$.labels".equals(path)) throw new IllegalArgumentException();
        return new ObjectMapper().readTree(snapshot).path("labels").toString();
    }
    private final JdbcTemplate jdbc = new JdbcTemplate(new DriverManagerDataSource(
        "jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=MySQL;DB_CLOSE_DELAY=-1;DATABASE_TO_LOWER=TRUE", "sa", ""));
    private final CloudAiModels modelFiles = mock(CloudAiModels.class);
    private final CloudAiTrustedModels trusted = new CloudAiTrustedModels();
    private final ObjectMapper json = new ObjectMapper();
    private final CloudModelCatalog catalog = new CloudModelCatalog(jdbc, json, modelFiles, trusted);
    private final ComputeSharedQueueService queue = mock(ComputeSharedQueueService.class);
    private final ComputeNodeService nodes = mock(ComputeNodeService.class);
    private final ConfiguredComputeRegistry registry = mock(ConfiguredComputeRegistry.class);
    private final ComputeHealthRefreshService probes = mock(ComputeHealthRefreshService.class);
    private final CloudGpuAllocator allocator = spy(new CloudGpuAllocator(registry, nodes, queue, null, probes, null, catalog, json));
    private SaTokenContext previous;

    @BeforeEach void prepare() {
        previous = SaManager.getSaTokenContext();
        SaManager.setSaTokenContext(new SaTokenContextForThreadLocal());
        MockHttpServletRequest http = new MockHttpServletRequest();
        SaTokenContextForThreadLocalStorage.setBox(new SaRequestForServlet(http),
            new SaResponseForServlet(new MockHttpServletResponse()), new SaStorageForServlet(http));
        login("A", "first");
        jdbc.execute("CREATE ALIAS JSON_VALID FOR '" + CloudModelCatalogTest.class.getName() + ".valid'");
        jdbc.execute("CREATE ALIAS JSON_EXTRACT FOR '" + CloudModelCatalogTest.class.getName() + ".extract'");
        jdbc.execute("CREATE TABLE vls_algorithm_training(id BIGINT, tenant_id VARCHAR,algorithm_id BIGINT,task_name VARCHAR,"
            + " model_output_path VARCHAR,train_status VARCHAR,is_deleted INT,create_time INT)");
        jdbc.execute("CREATE TABLE vls_cloud_training_job(id VARCHAR,node_id BIGINT,training_id BIGINT,tenant_id VARCHAR,"
            + " annotation_type VARCHAR,job_state VARCHAR,options_json VARCHAR,run_dir VARCHAR,snapshot_json VARCHAR)");
        jdbc.execute("CREATE TABLE vls_algorithm_model(id BIGINT,tenant_id VARCHAR,algorithm_id BIGINT,model_name VARCHAR,"
            + " training_id BIGINT,version INT,annotation_type VARCHAR,model_path VARCHAR,is_deleted INT,create_time INT)");
        jdbc.execute("CREATE TABLE vls_model_artifact_storage(tenant_id VARCHAR,path_hash VARCHAR,remote_path VARCHAR,"
            + " file_size BIGINT,sha256 VARCHAR,storage_state VARCHAR)");
        when(modelFiles.labels(anyString())).thenReturn(Collections.singletonMap(0, "person"));
        when(queue.executionEnvironment()).thenReturn("local");
        when(queue.viewer()).thenReturn("opaque");
    }

    @AfterEach void after() {
        TenantContextHolder.clear();
        SaTokenContextForThreadLocalStorage.clearBox();
        SaManager.setSaTokenContext(previous);
    }

    private void login(String tenant, String actor) {
        TenantContextHolder.setTenantId(tenant);
        SaHolder.getStorage().set(LoginHelper.USER_KEY, actor);
    }

    private void archive(String tenant, String path) {
        jdbc.update("INSERT INTO vls_model_artifact_storage VALUES(?,?,?,42,?,'READY')",
            tenant, ModelArtifactObjectStore.hash(path), path, ModelArtifactObjectStore.hash("bytes:" + path));
    }

    private String training(String tenant, long id, String kind, boolean shared) {
        String path = "cloud-training/7/job" + id + "/weights/best.pt";
        jdbc.update("INSERT INTO vls_algorithm_training VALUES(?,?,7,?,?,'completed',0,1)", id, tenant, "task" + id, path);
        jdbc.update("INSERT INTO vls_cloud_training_job VALUES(?,7,?,?,?,'COMPLETED',?,null,null)", "job" + id, id, tenant, kind,
            shared ? "{\"sharedQueue\":{\"mode\":\"SHARED_GPU_QUEUE\"}}" : "{}");
        archive(tenant, path);
        archive(tenant, ModelClassFileService.storagePath(path));
        return path;
    }

    @Test void presetIsSelectableInDisplayOnlyEnvironmentsButNeverClaimsCapacity() {
        when(registry.publicMarketOnly()).thenReturn(true);
        ObjectNode preset = allocator.withRegionPreset().get(0);
        assertEquals("0", preset.path("modelId").asText());
        assertTrue(preset.path("available").asBoolean());
        assertEquals(80, allocator.labels(0L).size());
        assertEquals("car", preset.at("/labels/2").asText());
        assertFalse(preset.has("sha256"));
        assertTrue(allocator.admissionNotice().contains("查看权限"));
        assertThrows(ServiceException.class, () -> allocator.select(Collections.singletonMap(0L, null)));
        verifyNoInteractions(probes);
    }

    @Test void trainingCatalogueIsIndependentOfServersAndSavedVersions() {
        String pt = training("A", 9007199254740993L, "object_detection", true);
        training("A", 2, "image_classification", true);
        training("A", 3, "instance_segmentation", false);
        training("A", 4, "semantic_segmentation", true);
        training("A", 5, "audio_classification", true);
        training("B", 6, "object_detection", true);
        training("A", 7, "object_detection", true);
        jdbc.update("UPDATE vls_cloud_training_job SET job_state='CANCELLED' WHERE training_id=7");
        training("A", 8, "object_detection", true);
        jdbc.update("UPDATE vls_algorithm_training SET model_output_path='arbitrary.pt' WHERE id=8");
        List<ObjectNode> first = allocator.catalog();
        assertEquals(4, first.size());
        assertEquals("-9007199254740993", first.get(0).path("modelId").asText());
        assertTrue(first.stream().allMatch(m -> m.path("available").asBoolean() && !m.has("sha256")
            && !m.has("path") && !m.has("labels") && !m.has("sharedAllowed")));
        login("A", "second");
        assertEquals(first, allocator.catalog());
        verifyNoInteractions(modelFiles, nodes, probes, registry);
        jdbc.update("INSERT INTO vls_algorithm_model VALUES(55,'A',7,'saved',9007199254740993,2,'object_detection',?,0,2)", pt);
        assertEquals(4, allocator.catalog().size());
        ObjectNode selected = catalog.snapshot(-9007199254740993L);
        verify(modelFiles).labels(pt);
        assertEquals(pt, selected.get("path").asText());
        assertEquals(ModelArtifactObjectStore.hash("bytes:" + pt), selected.get("sha256").asText());
        assertEquals("saved", selected.path("name").asText());
        assertEquals(2, selected.path("version").asInt());
        assertEquals(selected.path("sha256"), catalog.snapshot(55L).path("sha256"));
        assertThrows(ServiceException.class, () -> catalog.snapshot(-7L));
        assertThrows(ServiceException.class, () -> catalog.snapshot(-6L));
        assertThrows(ServiceException.class, () -> catalog.snapshot(-8L));
        assertThrows(ServiceException.class, () -> catalog.snapshot(Long.MIN_VALUE));
        login("B", "first");
        assertEquals(1, allocator.catalog().size());
        assertThrows(ServiceException.class, () -> catalog.snapshot(55L));
    }

    @Test void trainingSnapshotCanOnlyReplaceAnIdenticalCategoryArchive() {
        String pt = training("A", 9L, "semantic_segmentation", true);
        String snapshot = "{\"labels\":[{\"id\":\"9\",\"name\":\"面板\"},{\"id\":\"2\",\"name\":\"background\"}]}";
        String yaml = "path: \"/job/dataset\"\ntrain: images/train\nval: images/val\nnc: 2\n"
            + "names: [\"background\",\"面板\"]\nannotation_type: semantic_segmentation\nvls_format: 2\n";
        jdbc.update("UPDATE vls_cloud_training_job SET run_dir='/job',snapshot_json=? WHERE training_id=9", snapshot);
        jdbc.update("UPDATE vls_model_artifact_storage SET file_size=?,sha256=? WHERE remote_path=?",
            yaml.getBytes(java.nio.charset.StandardCharsets.UTF_8).length, ModelArtifactObjectStore.hash(yaml),
            ModelClassFileService.storagePath(pt));
        assertFalse(catalog.choices().get(0).has("labels"));
        ObjectNode selected = catalog.snapshot(-9L);
        assertEquals("background", selected.path("labels").path("0").asText());
        assertEquals("面板", selected.path("labels").path("1").asText());
        verifyNoInteractions(modelFiles);
        jdbc.update("UPDATE vls_cloud_training_job SET snapshot_json=?", snapshot.replace("面板","目标"));
        assertEquals("person", catalog.snapshot(-9L).path("labels").path("0").asText());
        verify(modelFiles).labels(pt);
        jdbc.update("UPDATE vls_cloud_training_job SET snapshot_json=?", snapshot);
        jdbc.update("UPDATE vls_model_artifact_storage SET file_size=file_size+1 WHERE remote_path=?", ModelClassFileService.storagePath(pt));
        assertEquals("person", catalog.snapshot(-9L).path("labels").path("0").asText());
        verify(modelFiles, times(2)).labels(pt);
        jdbc.update("UPDATE vls_model_artifact_storage SET storage_state='LOST' WHERE remote_path=?", pt);
        assertThrows(ServiceException.class, () -> catalog.snapshot(-9L));
    }

    @Test void missingArchiveRemainsVisibleAndCannotFallBackToAnotherWeight() {
        String pt = training("A", 1L, "object_detection", true);
        jdbc.update("UPDATE vls_model_artifact_storage SET storage_state='COPYING' WHERE remote_path=?", pt);
        assertFalse(catalog.choices().get(0).path("available").asBoolean());
        assertThrows(ServiceException.class, () -> catalog.snapshot(-1L));
        verifyNoInteractions(modelFiles);
    }

    @Test void onlyVerifiedSharedTrainingCanRunOnAFreeSharedHost() {
        training("A", 1L, "object_detection", true);
        training("A", 2L, "object_detection", false);
        jdbc.execute("INSERT INTO vls_algorithm_model VALUES(5,'A',7,'imported',NULL,1,'object_detection','user.pt',0,2)");
        archive("A", "user.pt");
        archive("A", ModelClassFileService.storagePath("user.pt"));
        Map<Long,ObjectNode> weights = new HashMap<>();
        weights.put(-1L, catalog.snapshot(-1L));
        assertTrue(CloudGpuAllocator.compatible(weights, true));
        weights.put(-2L, catalog.snapshot(-2L));
        assertFalse(CloudGpuAllocator.compatible(weights, true));
        assertTrue(CloudGpuAllocator.compatible(weights, false));
        weights.remove(-2L);
        weights.put(5L, catalog.snapshot(5L));
        assertFalse(CloudGpuAllocator.compatible(weights, true));
    }

    private ComputeNode node(long id, boolean shared, String billing, String power) {
        ComputeNode n = mock(ComputeNode.class);
        when(n.getId()).thenReturn(id);
        when(n.getProvider()).thenReturn("self");
        when(n.getPowerState()).thenReturn(power);
        when(n.isEnabled()).thenReturn(true);
        when(n.getBillingType()).thenReturn(billing);
        when(n.isCatalogAdmissionAllowed()).thenReturn(true);
        when(nodes.canUsePrivate(n)).thenReturn(!shared);
        when(queue.isShared(n)).thenReturn(shared);
        when(queue.ready(n)).thenReturn(true);
        when(registry.canonicalId(id)).thenReturn(id);
        when(nodes.requireReady(id)).thenReturn(n);
        return n;
    }

    @Test void inaccessibleWeightsDoNotReserveAnyGpuOrSilentlyChangeTheModel() {
        training("A", 8L, "semantic_segmentation", true);
        ObjectNode selected = catalog.snapshot(-8L);
        doThrow(new ServiceException("storage offline")).when(modelFiles).requireReadable(selected);
        assertThrows(ServiceException.class, () -> allocator.select(Collections.singletonMap(-8L, selected)));
        verifyNoInteractions(nodes, registry, probes);
    }

    @Test void prefersIdleOwnedThenIdleFreeThenQueueNeverPaidOrPoweredOff() {
        ComputeNode mine = node(1, false, "FREE", "RUNNING");
        ComputeNode other = node(2, true, "FREE", "RUNNING");
        ComputeNode paid = node(3, true, "POINTS", "RUNNING");
        ComputeNode off = node(4, false, "FREE", "STOPPED");
        when(nodes.list()).thenReturn(Arrays.asList(off, paid, other, mine));
        doReturn(0, 1, 1).when(allocator).load(mine);
        doReturn(0, 3).when(allocator).load(other);
        Map<Long,ObjectNode> weights = Collections.singletonMap(-1L, json.createObjectNode().put("sharedAllowed", true));
        assertEquals(1L, allocator.select(weights).longValue());
        assertEquals(2L, allocator.select(weights).longValue());
        assertEquals(1L, allocator.select(weights).longValue());
        verify(nodes, never()).requireReady(3L);
        verify(nodes, never()).requireReady(4L);
    }

    @Test void sharedRosterIsScopedToTenantAndEnvironmentAndKeepsSingleModeOwnership() {
        jdbc.execute("CREATE TABLE vls_cloud_managed_camera(tenant_id VARCHAR,actor_id VARCHAR,scope VARCHAR,protocol VARCHAR,"
            + " device_row_id BIGINT,added_at BIGINT DEFAULT 0)");
        CloudDeviceService devices = new CloudDeviceService(jdbc,json,nodes,registry,queue,null,null,null,null,null);
        ReflectionTestUtils.setField(devices, "executionMode", "multi");
        devices.includeCamera("A", "first", "local:multi", "ONVIF", "1");
        devices.includeCamera("A", "second", "local:multi", "ONVIF", "1");
        devices.includeCamera("A", "first", "local:multi", "RTSP", "2");
        devices.includeCamera("B", "first", "local:multi", "ISUP", "3");
        devices.includeCamera("A", "first", "prod:multi", "VLSTREAM", "4");
        devices.includeCamera("A", "first", "local:single", "EHOME", "5");
        login("A","second");
        assertEquals(new HashSet<>(Arrays.asList("ONVIF","RTSP")), devices.managedCameras().stream()
            .map(row -> row.get("protocol").toString()).collect(Collectors.toSet()));
        login("B","second");
        assertEquals("ISUP", devices.managedCameras().get(0).get("protocol"));
        ReflectionTestUtils.setField(devices, "executionMode", "single");
        login("A","second");
        assertTrue(devices.managedCameras().isEmpty());
        login("A","first");
        assertEquals("EHOME", devices.managedCameras().get(0).get("protocol"));
    }
}
