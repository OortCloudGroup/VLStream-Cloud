package com.ruoyi.vlstream.test.vlstream.cloudai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import cn.dev33.satoken.SaManager;
import cn.dev33.satoken.context.SaHolder;
import cn.dev33.satoken.context.SaTokenContext;
import cn.dev33.satoken.context.SaTokenContextForThreadLocal;
import cn.dev33.satoken.context.SaTokenContextForThreadLocalStorage;
import cn.dev33.satoken.servlet.model.SaRequestForServlet;
import cn.dev33.satoken.servlet.model.SaResponseForServlet;
import cn.dev33.satoken.servlet.model.SaStorageForServlet;
import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.common.helper.LoginHelper;
import com.ruoyi.vlstream.test.vlstream.config.VlsLlmReviewProperties;
import com.ruoyi.vlstream.test.vlstream.service.LlmReviewManagementService;
import com.ruoyi.common.helper.TenantContextHolder;
import com.ruoyi.vlstream.test.vlstream.compute.ComputeNode;
import com.ruoyi.vlstream.test.vlstream.compute.ComputeHealthRefreshService;
import com.ruoyi.vlstream.test.vlstream.compute.ComputeNodeService;
import com.ruoyi.vlstream.test.vlstream.compute.ComputeSharedQueueService;
import com.ruoyi.vlstream.test.vlstream.compute.ConfiguredComputeRegistry;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.util.ReflectionTestUtils;
import java.util.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;
import static org.junit.jupiter.api.Assertions.*;

@Tag("dev")
class CloudDeviceServiceTest {
    @Test void changingOnlyReviewIsScopedVersionedAndDoesNotReconfigureGpu() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        ComputeSharedQueueService queue = mock(ComputeSharedQueueService.class);
        when(queue.executionEnvironment()).thenReturn("local");
        VlsLlmReviewProperties properties = new VlsLlmReviewProperties();
        properties.setEnabled(true);
        LlmReviewManagementService models = mock(LlmReviewManagementService.class);
        CloudDeviceService service = new CloudDeviceService(jdbc, new ObjectMapper(), null, null, queue,
            null, null, properties, models, null);
        ReflectionTestUtils.setField(service, "executionMode", "single");
        CloudDeviceService.ReviewBatch batch = new CloudDeviceService.ReviewBatch();
        String id = UUID.randomUUID().toString();
        batch.revisions = Collections.singletonMap(id, 3);
        batch.review = new CloudDeviceService.Review();
        batch.review.enabled = true;
        batch.review.promptTemplate = "  入口  ";
        SaTokenContext previous = SaManager.getSaTokenContext();
        try {
            SaManager.setSaTokenContext(new SaTokenContextForThreadLocal());
            MockHttpServletRequest http = new MockHttpServletRequest();
            SaTokenContextForThreadLocalStorage.setBox(new SaRequestForServlet(http),
                new SaResponseForServlet(new MockHttpServletResponse()), new SaStorageForServlet(http));
            SaHolder.getStorage().set(LoginHelper.USER_KEY, "operator");
            TenantContextHolder.setTenantId("tenant");
            assertThrows(ServiceException.class, () -> service.changeReviews(batch));
            verifyNoInteractions(models, jdbc);
            batch.review.providerId = -1L;
            String sql = "UPDATE vls_cloud_device_binding SET review_provider_id=?,review_prompt=?,revision=revision+1 "
                + "WHERE id=? AND tenant_id=? AND actor_id=? AND scope=? AND deleted_at=0 AND revision=? AND algorithm_id NOT LIKE 'flow:%'";
            when(jdbc.update(sql, -1L, "入口", id, "tenant", "operator", "local:single", 3)).thenReturn(1, 0);
            service.changeReviews(batch);
            verify(models).requireVisual(-1L);
            assertThrows(ServiceException.class, () -> service.changeReviews(batch));
            properties.setEnabled(false);
            batch.review.enabled = false;
            batch.revisions = Collections.singletonMap(id, 4);
            when(jdbc.update(sql, null, null, id, "tenant", "operator", "local:single", 4)).thenReturn(1);
            service.changeReviews(batch);
            verify(jdbc).update(sql, null, null, id, "tenant", "operator", "local:single", 4);
            assertTrue(mockingDetails(jdbc).getInvocations().stream().noneMatch(call ->
                String.valueOf((Object)call.getArgument(0)).contains("vls_cloud_device_group")));
        } finally {
            TenantContextHolder.clear();
            SaTokenContextForThreadLocalStorage.clearBox();
            SaManager.setSaTokenContext(previous);
        }
    }

    @Test void directRulesDeduplicateAcrossOriginsAndRequireDecisiveEvidence() {
        CloudVisionRules.Input input = new CloudVisionRules.Input();
        input.prompt = "检测有人进入";
        input.origin = "SQUARE";
        com.fasterxml.jackson.databind.node.ObjectNode camera = new ObjectMapper().createObjectNode()
            .put("protocol", "VLSTREAM").put("deviceRowId", "27").put("streamId", "9").put("grantId", "one");
        String key = CloudVisionRules.fingerprint(camera, input);
        input.origin = "CLOUD";
        input.changeOnly = true;
        input.seconds = 30;
        assertEquals(key, CloudVisionRules.fingerprint(camera.put("grantId", "two"), input));
        assertNotEquals(key, CloudVisionRules.fingerprint(camera.put("streamId", "10"), input));
        com.ruoyi.vlstream.test.vlstream.service.OpenAiVisionClient.VisionDecision decision =
            new com.ruoyi.vlstream.test.vlstream.service.OpenAiVisionClient.VisionDecision();
        decision.setDecision("CONFIRMED");
        decision.setConfidence(new java.math.BigDecimal("0.78"));
        assertEquals("UNCERTAIN", CloudVisionEvents.outcome(decision, 80));
        decision.setConfidence(new java.math.BigDecimal("0.92"));
        assertEquals("CONFIRMED", CloudVisionEvents.outcome(decision, 80));
        assertEquals("CONFIRMED", CloudVisionEvents.outcome(decision, 92));
        assertEquals("UNCERTAIN", CloudVisionEvents.outcome(decision, 93));
        decision.setDecision("UNCERTAIN");
        assertEquals("UNCERTAIN", CloudVisionEvents.outcome(decision, 1));
    }

    @Test void managedListIsPrivateAndRemovalWaitsForAllStreamsToStop() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        ComputeSharedQueueService queue = mock(ComputeSharedQueueService.class);
        when(queue.executionEnvironment()).thenReturn("local");
        CloudDeviceService service = new CloudDeviceService(jdbc, new ObjectMapper(), null, null, queue,
            null, null, null, null, null);
        ReflectionTestUtils.setField(service, "executionMode", "single");
        CloudDeviceService.CameraRef camera = new CloudDeviceService.CameraRef();
        camera.protocol = "VLSTREAM";
        camera.id = "9007199254740993";
        SaTokenContext previous = SaManager.getSaTokenContext();
        try {
            SaManager.setSaTokenContext(new SaTokenContextForThreadLocal());
            MockHttpServletRequest http = new MockHttpServletRequest();
            SaTokenContextForThreadLocalStorage.setBox(new SaRequestForServlet(http),
                new SaResponseForServlet(new MockHttpServletResponse()), new SaStorageForServlet(http));
            SaHolder.getStorage().set(LoginHelper.USER_KEY, "operator");
            TenantContextHolder.setTenantId("tenant");
            assertThrows(ServiceException.class, () -> service.addCameras(Collections.nCopies(21, camera)));
            assertThrows(ServiceException.class, () -> service.removeCamera("UNKNOWN", "7"));
            assertThrows(ServiceException.class, () -> service.removeCamera("RTSP", "01"));
            service.addCameras(Collections.singletonList(camera));
            verify(jdbc).update(startsWith("INSERT IGNORE INTO vls_cloud_managed_camera"), eq("tenant"),
                eq("operator"), eq("local:single"), eq("VLSTREAM"), eq(9007199254740993L));
            service.managedCameras();
            verify(jdbc).queryForList(contains("FROM vls_cloud_managed_camera"), eq("tenant"), eq("operator"), eq("local:single"));
            when(jdbc.queryForObject(contains("AND enabled=1"), eq(Integer.class), eq("tenant"), eq("operator"),
                eq("local:single"), eq("VLSTREAM"), eq(camera.id))).thenReturn(1, 0, 0);
            String snapshot = "{\"cameras\":[{\"protocol\":\"VLSTREAM\",\"deviceRowId\":\"9007199254740993\"}]}";
            when(jdbc.queryForList(startsWith("SELECT r.snapshot_json"), eq(String.class), eq("tenant"), eq("operator"),
                eq("local:single"))).thenReturn(Collections.singletonList(snapshot), Collections.singletonList(snapshot.replace("VLSTREAM","RTSP")));
            assertThrows(ServiceException.class, () -> service.removeCamera(camera.protocol, camera.id));
            assertThrows(ServiceException.class, () -> service.removeCamera(camera.protocol, camera.id));
            service.removeCamera(camera.protocol, camera.id);
            verify(jdbc, times(1)).update(startsWith("DELETE FROM vls_cloud_managed_camera"), eq("tenant"),
                eq("operator"), eq("local:single"), eq("VLSTREAM"), eq(9007199254740993L));
            assertFalse(mockingDetails(jdbc).getInvocations().stream().anyMatch(call ->
                String.valueOf((Object)call.getArgument(0)).startsWith("DELETE FROM vls_cloud_device_")));
        } finally {
            TenantContextHolder.clear();
            SaTokenContextForThreadLocalStorage.clearBox();
            SaManager.setSaTokenContext(previous);
        }
    }

    @Test void environmentUsesOnlyAuthorizedFreeNodesAndTheLatestAdmission() {
        ComputeNodeService nodes = mock(ComputeNodeService.class);
        ConfiguredComputeRegistry configured = mock(ConfiguredComputeRegistry.class);
        ComputeSharedQueueService queue = mock(ComputeSharedQueueService.class);
        ComputeHealthRefreshService health = mock(ComputeHealthRefreshService.class);
        CloudDeviceService service = new CloudDeviceService(null, new ObjectMapper(), nodes, configured, queue,
            null, null, null, null, health);
        ComputeNode node = new ComputeNode();
        node.setId(7L);
        node.setProvider("self");
        node.setBillingType("POINTS");
        node.setEnabled(true);
        when(configured.canonicalId(7L)).thenReturn(7L);
        when(nodes.get(7L)).thenReturn(node);
        SaTokenContext previous = SaManager.getSaTokenContext();
        try {
            SaManager.setSaTokenContext(new SaTokenContextForThreadLocal());
            MockHttpServletRequest http = new MockHttpServletRequest();
            SaTokenContextForThreadLocalStorage.setBox(new SaRequestForServlet(http),
                new SaResponseForServlet(new MockHttpServletResponse()), new SaStorageForServlet(http));
            SaHolder.getStorage().set(LoginHelper.USER_KEY, "operator");
            TenantContextHolder.setTenantId("tenant");
            assertThrows(ServiceException.class, () -> service.checkEnvironment(7L));
            node.setBillingType("FREE");
            assertThrows(ServiceException.class, () -> service.checkEnvironment(7L));
            when(queue.isShared(node)).thenReturn(true);
            when(queue.viewer()).thenReturn("", "operator");
            assertThrows(ServiceException.class, () -> service.checkEnvironment(7L));
            node.setEnabled(false);
            assertFalse(service.checkEnvironment(7L).path("ready").asBoolean());
            verifyNoInteractions(health);
            node.setEnabled(true);
            when(nodes.requireReady(7L)).thenThrow(new ServiceException("busy")).thenReturn(node);
            assertFalse(service.checkEnvironment(7L).path("ready").asBoolean());
            JsonNode status = service.checkEnvironment(7L);
            assertTrue(status.path("ready").asBoolean());
            assertFalse(status.path("preset").path("available").asBoolean());
            assertEquals(2, status.size());
            verify(health, times(2)).refreshForDetection(eq(node), any());
        } finally {
            TenantContextHolder.clear();
            SaTokenContextForThreadLocalStorage.clearBox();
            SaManager.setSaTokenContext(previous);
        }
    }

    @Test void savingInactiveBindingLeavesRunningGroupAlone() {
        ObjectMapper json = new ObjectMapper();
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        ComputeNodeService nodes = mock(ComputeNodeService.class);
        ConfiguredComputeRegistry configured = mock(ConfiguredComputeRegistry.class);
        ComputeSharedQueueService queue = mock(ComputeSharedQueueService.class);
        CloudAiSources sources = mock(CloudAiSources.class);
        CloudAiModels models = mock(CloudAiModels.class);
        ComputeNode node = new ComputeNode();
        node.setId(7L);
        node.setBillingType("FREE");
        node.setProvider("self");
        when(configured.canonicalId(7L)).thenReturn(7L);
        when(nodes.get(7L)).thenReturn(node);
        when(nodes.requireReady(7L)).thenReturn(node);
        when(nodes.canUsePrivate(node)).thenReturn(true);
        when(queue.executionEnvironment()).thenReturn("local");
        when(sources.owned("grant")).thenReturn(json.createObjectNode().put("protocol","RTSP").put("deviceRowId","1"));
        when(models.snapshot(8L,node)).thenReturn(json.createObjectNode().put("modelId","8").put("algorithmId","9"));
        when(jdbc.queryForList(startsWith("SELECT id FROM vls_cloud_device_group"),eq(String.class),
            eq("tenant"),eq("operator"),eq("local:single"),eq(7L))).thenReturn(Collections.singletonList("existing-group"));
        CloudDeviceService service = new CloudDeviceService(jdbc,json,nodes,configured,queue,sources,models, null, null, null);
        ReflectionTestUtils.setField(service, "executionMode", "single");
        CloudDeviceService.Batch request = new CloudDeviceService.Batch();
        request.operationId = UUID.randomUUID().toString();
        request.config = new CloudAiConfiguration();
        request.config.nodeId = 7L;
        request.config.enabled = false;
        request.config.cameras.add("grant");
        CloudAiConfiguration.ModelRule rule = new CloudAiConfiguration.ModelRule();
        rule.modelId = 8L;
        request.config.models.add(rule);
        SaTokenContext previous = SaManager.getSaTokenContext();
        try {
            SaManager.setSaTokenContext(new SaTokenContextForThreadLocal());
            MockHttpServletRequest http = new MockHttpServletRequest();
            SaTokenContextForThreadLocalStorage.setBox(new SaRequestForServlet(http), new SaResponseForServlet(new MockHttpServletResponse()), new SaStorageForServlet(http));
            SaHolder.getStorage().set(LoginHelper.USER_KEY, "operator");
            TenantContextHolder.setTenantId("tenant");
            assertEquals(true, service.apply(request).get("accepted"));
            List<String> updates = new ArrayList<>();
            mockingDetails(jdbc).getInvocations().stream().filter(call -> "update".equals(call.getMethod().getName()))
                .forEach(call -> updates.add(call.getArgument(0)));
            assertTrue(updates.stream().anyMatch(sql -> sql.startsWith("INSERT INTO vls_cloud_device_binding")));
            assertTrue(updates.stream().anyMatch(sql -> sql.startsWith("INSERT IGNORE INTO vls_cloud_managed_camera")));
            assertFalse(updates.stream().anyMatch(sql -> sql.startsWith("UPDATE vls_cloud_device_group") || sql.startsWith("UPDATE vls_cloud_device_run")));
        } finally {
            TenantContextHolder.clear();
            SaTokenContextForThreadLocalStorage.clearBox();
            SaManager.setSaTokenContext(previous);
        }
    }

    private Map<String,Object> binding(String id,String key,String grant,String model,double confidence) {
        Map<String,Object> b=new HashMap<>();b.put("id",id);b.put("camera_key",key);
        b.put("camera_json","{\"grantId\":\""+grant+"\"}");
        b.put("rule_json","{\"modelId\":\""+model+"\",\"sha256\":\"fixed\",\"confidence\":"+confidence+",\"preSeconds\":5,\"postSeconds\":10}");
        return b;
    }
    @Test void aggregatesWeightsAndStreamsButKeepsEachBindingRule() {
        JdbcTemplate jdbc=mock(JdbcTemplate.class);
        Map<String,Object> group=new HashMap<>();group.put("resource_json","{}");group.put("scope","local:single");group.put("revision",4);
        when(jdbc.queryForMap(anyString(),eq("g"))).thenReturn(group);
        when(jdbc.queryForList(anyString(),eq("g"))).thenReturn(Arrays.asList(
            binding("a","camera-a","grant-a","1",0.3),binding("b","camera-a","another-grant-a","2",0.7),binding("c","camera-b","grant-b","1",0.9)));
        JsonNode snapshot=new CloudDeviceService(jdbc,new ObjectMapper(),null,null,null,null,null, null, null, null).aggregate("g");
        assertEquals(2,snapshot.path("cameras").size());assertEquals(2,snapshot.path("models").size());assertEquals(3,snapshot.path("rules").size());
        assertEquals("grant-a",snapshot.path("rules").get(1).path("cameraKey").asText());
        assertEquals(0.9,snapshot.path("rules").get(2).path("confidence").asDouble());
        assertEquals(4,snapshot.path("sceneRevision").asInt());
    }
    @Test void cumulativeCapacityCannotBeBypassedWithSmallBatches() {
        JdbcTemplate jdbc=mock(JdbcTemplate.class);
        Map<String,Object> group=new HashMap<>();group.put("resource_json","{}");group.put("scope","local:single");group.put("revision",1);
        when(jdbc.queryForMap(anyString(),eq("g"))).thenReturn(group);
        List<Map<String,Object>> bindings=new ArrayList<>();for(int i=0;i<33;i++)bindings.add(binding("b"+i,"c"+i,"g"+i,"1",0.5));
        when(jdbc.queryForList(anyString(),eq("g"))).thenReturn(bindings);
        assertThrows(com.ruoyi.common.exception.ServiceException.class,()->new CloudDeviceService(jdbc,new ObjectMapper(),null,null,null,null,null, null, null, null).aggregate("g"));
    }

    @Test void allowsOwnPrivateSshGpuAndRejectsPaidOrPublicInstanceNodes() {
        ObjectMapper json = new ObjectMapper();
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        ComputeNodeService nodes = mock(ComputeNodeService.class);
        ConfiguredComputeRegistry configured = mock(ConfiguredComputeRegistry.class);
        ComputeSharedQueueService queue = mock(ComputeSharedQueueService.class);
        CloudAiSources sources = mock(CloudAiSources.class);
        CloudAiModels models = mock(CloudAiModels.class);

        ComputeNode privateNode = new ComputeNode();
        privateNode.setId(7L);
        privateNode.setName("My Private SSH GPU");
        privateNode.setGpuModel("RTX 4090");
        privateNode.setProbeState("READY");
        privateNode.setEnabled(true);
        privateNode.setResourceScope("PRIVATE");
        privateNode.setSchedulingMode("INSTANCE_EXCLUSIVE");
        privateNode.setBillingType("EXTERNAL");
        privateNode.setProvider("autodl");
        privateNode.setPublicInstanceKey(null);

        ComputeNode pointsNode = new ComputeNode();
        pointsNode.setId(8L);
        pointsNode.setName("Paid GPU");
        pointsNode.setResourceScope("PRIVATE");
        pointsNode.setSchedulingMode("INSTANCE_EXCLUSIVE");
        pointsNode.setBillingType("POINTS");
        pointsNode.setProvider("autodl");

        ComputeNode publicInstanceNode = new ComputeNode();
        publicInstanceNode.setId(9L);
        publicInstanceNode.setName("Public GPU");
        publicInstanceNode.setResourceScope("PLATFORM");
        publicInstanceNode.setSchedulingMode("INSTANCE_EXCLUSIVE");
        publicInstanceNode.setBillingType("FREE");
        publicInstanceNode.setProvider("autodl");
        publicInstanceNode.setPublicInstanceKey("public-instance-1");

        when(nodes.list()).thenReturn(Arrays.asList(privateNode, pointsNode, publicInstanceNode));
        when(configured.published()).thenReturn(Collections.emptyList());
        when(configured.canonicalId(anyLong())).thenAnswer(call -> call.getArgument(0));
        when(nodes.get(7L)).thenReturn(privateNode);
        when(nodes.get(8L)).thenReturn(pointsNode);
        when(nodes.get(9L)).thenReturn(publicInstanceNode);
        when(nodes.requireReady(7L)).thenReturn(privateNode);
        when(nodes.canUsePrivate(any(ComputeNode.class))).thenReturn(true);
        when(queue.executionEnvironment()).thenReturn("local");
        when(sources.owned("grant")).thenReturn(json.createObjectNode().put("protocol", "RTSP").put("deviceRowId", "1"));
        when(models.snapshot(8L, privateNode)).thenReturn(json.createObjectNode().put("modelId", "8").put("algorithmId", "9"));
        when(jdbc.queryForList(startsWith("SELECT id FROM vls_cloud_device_group"), eq(String.class),
            eq("tenant"), eq("operator"), eq("local:single"), eq(7L))).thenReturn(Collections.singletonList("existing-group"));

        CloudAiService aiService = new CloudAiService(jdbc, json, nodes, configured, queue, sources, models);
        CloudDeviceService deviceService = new CloudDeviceService(jdbc, json, nodes, configured, queue, sources, models, null, null, null);
        ReflectionTestUtils.setField(deviceService, "executionMode", "single");

        SaTokenContext previous = SaManager.getSaTokenContext();
        try {
            SaManager.setSaTokenContext(new SaTokenContextForThreadLocal());
            MockHttpServletRequest http = new MockHttpServletRequest();
            SaTokenContextForThreadLocalStorage.setBox(new SaRequestForServlet(http),
                new SaResponseForServlet(new MockHttpServletResponse()), new SaStorageForServlet(http));
            SaHolder.getStorage().set(LoginHelper.USER_KEY, "operator");
            TenantContextHolder.setTenantId("tenant");

            List<Map<String, Object>> choices = aiService.nodeChoices();
            assertEquals(1, choices.size());
            assertEquals("7", choices.get(0).get("id"));
            assertEquals(false, choices.get(0).get("shared"));
            assertEquals(true, choices.get(0).get("enabled"));

            ComputeNode blocked = new ComputeNode();
            blocked.setId(-300L);
            blocked.setEnabled(true);
            blocked.setBillingType("FREE");
            blocked.setProvider("self");
            blocked.setPlatformCatalogManaged(true);
            blocked.setCatalogAdmissionAllowed(false);
            when(queue.isShared(blocked)).thenReturn(true);
            when(configured.published()).thenReturn(Collections.singletonList(blocked));
            Map<String, Object> unavailable = aiService.nodeChoices().get(0);
            assertEquals("-300", unavailable.get("id"));
            assertEquals(false, unavailable.get("enabled"));

            CloudDeviceService.Batch request = new CloudDeviceService.Batch();
            request.operationId = UUID.randomUUID().toString();
            request.config = new CloudAiConfiguration();
            request.config.nodeId = 7L;
            request.config.enabled = false;
            request.config.cameras.add("grant");
            CloudAiConfiguration.ModelRule rule = new CloudAiConfiguration.ModelRule();
            rule.modelId = 8L;
            request.config.models.add(rule);
            assertEquals(true, deviceService.apply(request).get("accepted"));

            request.operationId = UUID.randomUUID().toString();
            request.config.nodeId = 8L;
            assertThrows(com.ruoyi.common.exception.ServiceException.class, () -> deviceService.apply(request));

            request.operationId = UUID.randomUUID().toString();
            request.config.nodeId = 9L;
            assertThrows(com.ruoyi.common.exception.ServiceException.class, () -> deviceService.apply(request));
        } finally {
            TenantContextHolder.clear();
            SaTokenContextForThreadLocalStorage.clearBox();
            SaManager.setSaTokenContext(previous);
        }
    }

    @Test void deleteBindingSoftDeletesAndOnlyReconfiguresGpuWhenEnabled() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        ComputeSharedQueueService queue = mock(ComputeSharedQueueService.class);
        when(queue.executionEnvironment()).thenReturn("local");
        CloudDeviceService service = new CloudDeviceService(jdbc, new ObjectMapper(), null, null, queue,
            null, null, null, null, null);
        ReflectionTestUtils.setField(service, "executionMode", "single");
        SaTokenContext previous = SaManager.getSaTokenContext();
        try {
            SaManager.setSaTokenContext(new SaTokenContextForThreadLocal());
            MockHttpServletRequest http = new MockHttpServletRequest();
            SaTokenContextForThreadLocalStorage.setBox(new SaRequestForServlet(http),
                new SaResponseForServlet(new MockHttpServletResponse()), new SaStorageForServlet(http));
            SaHolder.getStorage().set(LoginHelper.USER_KEY, "operator");
            TenantContextHolder.setTenantId("tenant");

            Map<String, Object> disabledRow = new HashMap<>();
            disabledRow.put("id", "bind-off");
            disabledRow.put("group_id", "grp-1");
            disabledRow.put("camera_key", "cam-1");
            disabledRow.put("algorithm_id", "alg-1");
            disabledRow.put("enabled", 0);
            disabledRow.put("revision", 2);
            when(jdbc.queryForList(contains("FROM vls_cloud_device_binding"), eq("bind-off"), eq("tenant"), eq("operator"), eq("local:single")))
                .thenReturn(Collections.singletonList(disabledRow));
            when(jdbc.queryForObject(contains("MAX(deleted_at)"), eq(Long.class), eq("tenant"), eq("operator"), eq("local:single"), eq("cam-1"), eq("alg-1")))
                .thenReturn(0L);
            assertThrows(ServiceException.class, () -> service.deleteBinding("bind-off", 1));
            service.deleteBinding("bind-off", 2);
            verify(jdbc).update(startsWith("UPDATE vls_cloud_device_binding SET deleted_at=?"), anyLong(), eq("bind-off"));
            assertTrue(mockingDetails(jdbc).getInvocations().stream().noneMatch(call ->
                String.valueOf((Object) call.getArgument(0)).contains("UPDATE vls_cloud_device_group")));

            Map<String, Object> enabledRow = new HashMap<>(disabledRow);
            enabledRow.put("id", "bind-on");
            enabledRow.put("enabled", 1);
            when(jdbc.queryForList(contains("FROM vls_cloud_device_binding"), eq("bind-on"), eq("tenant"), eq("operator"), eq("local:single")))
                .thenReturn(Collections.singletonList(enabledRow));
            Map<String, Object> group = new HashMap<>();
            group.put("resource_json", "{}");
            group.put("scope", "local:single");
            group.put("revision", 3);
            when(jdbc.queryForMap(contains("FROM vls_cloud_device_group"), eq("grp-1"))).thenReturn(group);
            when(jdbc.queryForList(contains("WHERE group_id=? AND enabled=1 AND deleted_at=0"), eq("grp-1"))).thenReturn(Collections.emptyList());

            service.deleteBinding("bind-on", 2);
            verify(jdbc).update(startsWith("UPDATE vls_cloud_device_binding SET deleted_at=?"), anyLong(), eq("bind-on"));
            verify(jdbc).update(startsWith("UPDATE vls_cloud_device_group SET revision=revision+1"), eq("grp-1"));
        } finally {
            TenantContextHolder.clear();
            SaTokenContextForThreadLocalStorage.clearBox();
            SaManager.setSaTokenContext(previous);
        }
    }
}
