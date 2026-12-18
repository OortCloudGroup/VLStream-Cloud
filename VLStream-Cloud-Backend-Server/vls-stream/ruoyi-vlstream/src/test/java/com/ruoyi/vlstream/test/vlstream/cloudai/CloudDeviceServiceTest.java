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
import com.ruoyi.common.helper.LoginHelper;
import com.ruoyi.common.helper.TenantContextHolder;
import com.ruoyi.vlstream.test.vlstream.compute.ComputeNode;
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
        CloudDeviceService service = new CloudDeviceService(jdbc,json,nodes,configured,queue,sources,models);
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
        JsonNode snapshot=new CloudDeviceService(jdbc,new ObjectMapper(),null,null,null,null,null).aggregate("g");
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
        assertThrows(com.ruoyi.common.exception.ServiceException.class,()->new CloudDeviceService(jdbc,new ObjectMapper(),null,null,null,null,null).aggregate("g"));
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
        CloudDeviceService deviceService = new CloudDeviceService(jdbc, json, nodes, configured, queue, sources, models);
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
}
