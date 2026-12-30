package com.ruoyi.vlstream.test.vlstream.cloudai;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.ruoyi.common.exception.ServiceException;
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
import com.ruoyi.vlstream.test.vlstream.service.VlsEventReportApplicationService;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.util.*;
import static org.mockito.Mockito.*;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@Tag("dev")
class CloudDeviceEventsTest {
    @Test
    void latestResultRequiresAnOwnedRuleAndCannotMixTwoAlgorithmsOnOneCamera() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        CloudAiService service = mock(CloudAiService.class);
        when(service.executionScope()).thenReturn("env:single");
        CloudDeviceEvents events = new CloudDeviceEvents(jdbc, service, mock(VlsEventReportApplicationService.class),
            null, null, null, null);
        SaTokenContext previous = SaManager.getSaTokenContext();
        try {
            SaManager.setSaTokenContext(new SaTokenContextForThreadLocal());
            MockHttpServletRequest http = new MockHttpServletRequest();
            SaTokenContextForThreadLocalStorage.setBox(new SaRequestForServlet(http),
                new SaResponseForServlet(new MockHttpServletResponse()), new SaStorageForServlet(http));
            SaHolder.getStorage().set(LoginHelper.USER_KEY, "operator");
            TenantContextHolder.setTenantId("tenant");
            assertThrows(ServiceException.class, () -> events.latest("other", false, true));
            for (boolean vision : new boolean[]{false, true}) {
                String table = vision ? "vls_cloud_vision_rule" : "vls_cloud_device_binding";
                String id = vision ? "direct" : "gpu";
                when(jdbc.queryForList("SELECT id FROM " + table + " WHERE id=? AND tenant_id=? AND actor_id=? AND scope=? AND deleted_at=0",
                    String.class, id, "tenant", "operator", "env:single")).thenReturn(Collections.singletonList(id));
                Map<String,Object> found = new HashMap<>();
                found.put("eventId", "9007199254740993");
                found.put("review_pending", 0);
                when(jdbc.queryForList(argThat((String sql) -> sql != null && sql.contains(vision ? " AND c.run_id=?" : "$.bindingId")
                        && sql.contains("l.deleted_at=0") && sql.contains("c.review_pending=1") == vision
                        && sql.endsWith("ORDER BY c.detected_at DESC,c.id DESC LIMIT 1")),
                    eq("tenant"), eq("env:single"), eq("operator"), eq(id))).thenReturn(Collections.singletonList(found));
                Map<String,Object> result = events.latest(id, vision, vision);
                assertEquals("9007199254740993", result.get("eventId"));
                assertEquals(false, result.get("reviewPending"));
            }
        } finally {
            TenantContextHolder.clear();
            SaTokenContextForThreadLocalStorage.clearBox();
            SaManager.setSaTokenContext(previous);
        }
    }

    @Test
    void cameraAndAudioEventsUseTheSameBoundedDeviceIdentity() {
        ObjectNode camera = new ObjectMapper().createObjectNode().put("protocol", "GB28181")
            .put("deviceRowId", "123").put("deviceId", "34020000001320000001:34020000001320000002");
        assertEquals("GB28181:123", CloudDeviceEvents.eventDeviceId(camera));
        camera.put("protocol", "VLSTREAM");
        assertThrows(ServiceException.class, () -> CloudDeviceEvents.eventDeviceId(camera));
        camera.put("deviceId", "CAM-123");
        assertEquals("CAM-123", CloudDeviceEvents.eventDeviceId(camera));
        camera.remove("deviceId");
        assertThrows(ServiceException.class, () -> CloudDeviceEvents.eventDeviceId(camera));
    }

    @Test
    void legacyVisionEventTypeNormalizesAndMatchesDetectionSearch() {
        assertEquals("大模型检测", CloudDeviceEvents.normalizeEventType("大模型直检"));
        assertEquals("大模型检测", CloudDeviceEvents.normalizeEventType(" 大模型直检 "));
        assertEquals("未戴安全帽", CloudDeviceEvents.normalizeEventType("未戴安全帽"));
        assertTrue(CloudDeviceEvents.matchesVisionSearch("大模型检测"));
        assertTrue(CloudDeviceEvents.matchesVisionSearch("大模型直检"));
        assertTrue(CloudDeviceEvents.matchesVisionSearch("LLM detection"));
        assertFalse(CloudDeviceEvents.matchesVisionSearch("未戴安全帽"));
    }
}
