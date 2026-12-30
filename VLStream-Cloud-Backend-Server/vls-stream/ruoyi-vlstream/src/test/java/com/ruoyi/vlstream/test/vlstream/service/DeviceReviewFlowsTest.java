package com.ruoyi.vlstream.test.vlstream.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.common.helper.TenantContextHolder;
import com.ruoyi.vlstream.test.vlstream.cloudai.DeviceReviewPlans;
import com.ruoyi.vlstream.test.vlstream.pojo.entity.DeviceInfo;
import cn.hutool.json.JSONUtil;
import org.junit.jupiter.api.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@Tag("dev")
class DeviceReviewFlowsTest {
    private static final String WIRE = "2084113252656033829";
    private final JdbcTemplate jdbc = new JdbcTemplate(new DriverManagerDataSource(
        "jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=MySQL;DB_CLOSE_DELAY=-1;DATABASE_TO_LOWER=TRUE", "sa", ""));
    private final DeviceReviewPlans plans = mock(DeviceReviewPlans.class);
    private final ModelDispatchAccess access = mock(ModelDispatchAccess.class);
    private final LlmReviewScopes scopes = new LlmReviewScopes(jdbc, null, null);
    private final DeviceModelService deviceModels = mock(DeviceModelService.class);
    private final DeviceReviewFlows service = new DeviceReviewFlows(access, deviceModels, scopes, plans, jdbc,
        new TransactionTemplate(new DataSourceTransactionManager(jdbc.getDataSource())));
    private final ObjectMapper mapper = new ObjectMapper();
    private final JsonNode flow = mapper.createObjectNode().put("deviceAlert", false).set("steps",
        mapper.createArrayNode().add(mapper.createObjectNode().put("kind", "VISION")));

    @BeforeEach void setup() {
        TenantContextHolder.setTenantId("one");
        LlmReviewScopesTest.createScopes(jdbc);
        org.springframework.test.util.ReflectionTestUtils.setField(scopes, "plans", plans);
        when(access.tenant()).thenReturn("one");
        when(deviceModels.reviewInventory("a")).thenReturn(Collections.singletonMap(WIRE, "helmet"));
        when(deviceModels.reviewInventory("b")).thenReturn(Collections.singletonMap(WIRE, "helmet"));
        when(plans.freeze(WIRE, "helmet", flow)).thenReturn(flow.toString());
        when(plans.read(anyString())).thenAnswer(call -> mapper.readTree((String)call.getArgument(0)));
        when(plans.forDisplay(anyString())).thenReturn((com.fasterxml.jackson.databind.node.ObjectNode)flow);
    }

    @AfterEach void clear() { TenantContextHolder.clear(); }

    private DeviceReviewFlows.Target target(String device, long revision) {
        DeviceReviewFlows.Target t = new DeviceReviewFlows.Target();
        t.setDeviceId(device);
        t.setRevision(revision);
        return t;
    }

    private DeviceReviewFlows.Change change(DeviceReviewFlows.Target... targets) {
        DeviceReviewFlows.Change change = new DeviceReviewFlows.Change();
        change.setTargets(Arrays.asList(targets));
        change.setModelId(WIRE);
        change.setReviewFlow(flow);
        return change;
    }

    @Test void oneSuffixAppliesToBothDevicesAndDoesNotTouchOtherModelsOrTenants() {
        jdbc.update("INSERT INTO vls_llm_review_scope(tenant_id,scope_key,device_mode,provider_id) VALUES"
            + "('one','DEVICE:a','ALL',5),('other','DEVICE:a','ALL',7)");
        jdbc.update("INSERT INTO vls_llm_review_device_algorithm(tenant_id,scope_key,model_id,selected,provider_id)"
            + " VALUES('one','DEVICE:a','not-installed',1,42)");
        assertEquals(1, service.inventory("a").getModels().size());
        assertEquals(WIRE, service.inventory("a").getModels().get(0).getModelId());
        assertEquals(2, service.change(change(target("b",0), target("a",1))));
        verify(plans, times(1)).freeze(WIRE, "helmet", flow);
        assertTrue(service.inventory("a").getModels().get(0).isActive());
        assertEquals(flow, service.inventory("b").getModels().get(0).getReviewFlow());
        assertEquals(2, service.inventory("a").getRevision());
        assertEquals(1, service.inventory("b").getRevision());
        assertEquals(42, jdbc.queryForObject("SELECT provider_id FROM vls_llm_review_device_algorithm WHERE model_id='not-installed'", Integer.class));
        assertEquals(1, jdbc.queryForObject("SELECT revision FROM vls_llm_review_scope WHERE tenant_id='other'", Integer.class));
        assertEquals("ALL", scopes.deviceRule("DEVICE:a").getMode());
        DeviceReviewFlows.Change remove = change(target("a",2),target("b",1));
        remove.setReviewFlow(null);
        remove.setRemove(true);
        assertEquals(2, service.change(remove));
        assertEquals("ALL", scopes.deviceRule("DEVICE:a").getMode());
        assertEquals("OFF", scopes.deviceRule("DEVICE:b").getMode());
        assertNull(service.inventory("a").getModels().get(0).getReviewFlow());
    }

    @Test void staleSecondDeviceRollsBackFirstAndDisabledSelectionsStayDisabled() {
        jdbc.update("INSERT INTO vls_llm_review_scope(tenant_id,scope_key,device_mode) VALUES('one','DEVICE:b','OFF')");
        jdbc.update("INSERT INTO vls_llm_review_device_algorithm(tenant_id,scope_key,model_id,selected) VALUES('one','DEVICE:b','old',1)");
        assertThrows(ServiceException.class, () -> service.change(change(target("a",0),target("b",0))));
        assertEquals(0, service.inventory("a").getRevision());
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM vls_device_review_flow", Integer.class));
        assertEquals(1, service.change(change(target("b",1))));
        assertFalse(jdbc.queryForObject("SELECT selected FROM vls_llm_review_device_algorithm WHERE model_id='old'", Boolean.class));
        assertTrue(service.inventory("b").getModels().get(0).isActive());
    }

    @Test void detachingLastFlowRestoresDisabledLegacySelectionAndDoesNotKeepPhantomModels() {
        jdbc.update("INSERT INTO vls_llm_review_scope(tenant_id,scope_key,device_mode,provider_id) VALUES('one','DEVICE:b','OFF',42)");
        jdbc.update("INSERT INTO vls_llm_review_device_algorithm(tenant_id,scope_key,model_id,selected,provider_id)"
            + " VALUES('one','DEVICE:b','old',1,7),('one','DEVICE:b','dormant',0,8)");
        Map<String,String> installed = new HashMap<>();
        installed.put(WIRE, "helmet");
        installed.put("next", "another");
        when(deviceModels.reviewInventory("b")).thenReturn(installed);
        when(plans.freeze("next", "another", flow)).thenReturn(flow.toString());
        service.change(change(target("b",1)));
        service.change(change(target("b",2)));
        DeviceReviewFlows.Change second = change(target("b",3));
        second.setModelId("next");
        service.change(second);
        DeviceReviewFlows.Change detach = change(target("b",4));
        detach.setRemove(true);
        detach.setReviewFlow(null);
        service.change(detach);
        assertEquals("SELECTED", scopes.deviceRule("DEVICE:b").getMode());
        assertFalse(jdbc.queryForObject("SELECT selected FROM vls_llm_review_device_algorithm WHERE model_id='old'", Boolean.class));
        detach.setTargets(Collections.singletonList(target("b",5)));
        detach.setModelId("next");
        service.change(detach);
        assertEquals("OFF", scopes.deviceRule("DEVICE:b").getMode());
        assertEquals(42L, scopes.deviceRule("DEVICE:b").getProviderId());
        assertEquals(2, jdbc.queryForObject("SELECT COUNT(*) FROM vls_llm_review_device_algorithm", Integer.class));
        assertEquals("old", jdbc.queryForObject("SELECT model_id FROM vls_llm_review_device_algorithm WHERE selected=1", String.class));
        assertEquals(7L, jdbc.queryForObject("SELECT provider_id FROM vls_llm_review_device_algorithm WHERE model_id='old'", Long.class));
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM vls_device_review_flow", Integer.class));
    }

    @Test void missingInstalledModelUnauthorizedDeviceAndInvalidBatchesFailClosed() {
        when(deviceModels.reviewInventory("b")).thenReturn(Collections.singletonMap("different", "helmet"));
        when(deviceModels.reviewInventory("c")).thenThrow(new ServiceException("denied", 403));
        assertThrows(ServiceException.class, () -> service.change(change(target("b",0),target("a",0))));
        assertThrows(ServiceException.class, () -> service.change(change(target("a",0),target("c",0))));
        assertThrows(ServiceException.class, () -> service.change(change(target("a",0),target("a",0))));
        assertThrows(ServiceException.class, () -> service.change(change()));
        assertThrows(ServiceException.class, () -> service.change(change(new DeviceReviewFlows.Target[21])));
        DeviceReviewFlows.Change invalid = change(target("a",0));
        invalid.setReviewFlow(null);
        assertThrows(ServiceException.class, () -> service.change(invalid));
        assertEquals(0, service.inventory("a").getRevision());
        verifyNoInteractions(plans);
    }

    @Test void trustedOfflineReportPreservesLongAndBuiltInIdsAndExcludesAudio() {
        WvpVlStreamDeviceResolver resolver = mock(WvpVlStreamDeviceResolver.class);
        DeviceInfo d = new DeviceInfo();
        d.setTenantId("one");
        d.setId(15L);
        when(resolver.resolveOwnedDevice("a")).thenReturn(d);
        ModelDispatchAccess actual = spy(new ModelDispatchAccess(resolver, null));
        doReturn(JSONUtil.createObj().set("device", JSONUtil.createObj().set("deviceId", "a").set("online",false)
            .set("modelsJson", "[{\"modelId\":" + WIRE + "},{\"algorithmId\":\"builtin\"},"
                + "{\"modelId\":\"audio1\",\"category\":\"soundClassification\"},"
                + "{\"modelId\":\"audio2\",\"modality\":\"audio\"}]"))).when(actual).authorizedDetail(15L);
        assertEquals(Arrays.asList(WIRE, "builtin"), new ArrayList<>(actual.reviewInventory("a").keySet()));
        d.setTenantId("other");
        assertThrows(ServiceException.class, () -> actual.reviewInventory("a"));
    }
}
