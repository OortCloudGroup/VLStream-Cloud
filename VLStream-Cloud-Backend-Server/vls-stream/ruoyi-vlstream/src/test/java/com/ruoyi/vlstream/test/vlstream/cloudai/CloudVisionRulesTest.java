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
import com.ruoyi.common.helper.TenantContextHolder;
import com.ruoyi.vlstream.test.vlstream.pojo.entity.LlmProvider;
import com.ruoyi.vlstream.test.vlstream.service.LlmReviewManagementService;
import com.ruoyi.vlstream.test.vlstream.service.VisionCapabilities;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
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
class CloudVisionRulesTest {
    private static CloudVisionRules.Input input(long provider, int revision, Integer threshold, Integer target) {
        CloudVisionRules.Input value = new CloudVisionRules.Input();
        value.cameras = Collections.singletonList("grant");
        value.providerId = provider;
        value.prompt = "有人经过";
        value.enabled = false;
        value.revision = revision;
        value.confidencePercent = threshold;
        value.targetIntervalMs = target;
        return value;
    }

    private static void assertPolicy(CloudVisionRules rules, String mode, int threshold, int ms) {
        Map<String,Object> row = rules.list().get(0);
        assertEquals(mode, row.get("inputMode"));
        assertEquals(threshold, row.get("confidencePercent"));
        assertEquals(ms, row.get("targetIntervalMs"));
    }

    @Test void settingsSurviveRestartAndOnlyFramesAcceptManualDelivery() {
        CloudDeviceService devices = mock(CloudDeviceService.class);
        CloudAiSources sources = mock(CloudAiSources.class);
        LlmReviewManagementService providers = mock(LlmReviewManagementService.class);
        JsonNode camera = new ObjectMapper().createObjectNode().put("protocol", "VLSTREAM").put("deviceRowId", "27");
        when(devices.executionScope()).thenReturn("local:single");
        when(devices.read(anyString())).thenAnswer(call -> new ObjectMapper().readTree(call.<String>getArgument(0)));
        when(sources.owned("grant")).thenReturn(camera);
        LlmProvider frames = new LlmProvider();
        frames.setModelName("test-frames");
        frames.setVisualInput("FRAMES");
        frames.setVisualSignature(ReflectionTestUtils.invokeMethod(VisionCapabilities.class, "signature", frames));
        when(providers.requireVisual(7L)).thenReturn(frames);
        LlmProvider video = new LlmProvider();
        video.setVisionProvider(true);
        video.setModelName("test-video");
        when(providers.requireVisual(-1L)).thenReturn(video);

        SingleConnectionDataSource db = new SingleConnectionDataSource(
            "jdbc:h2:mem:rules_" + UUID.randomUUID() + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE", "sa", "", true);
        JdbcTemplate jdbc = new JdbcTemplate(db);
        jdbc.execute("CREATE TABLE vls_cloud_vision_rule(id VARCHAR PRIMARY KEY,tenant_id VARCHAR,actor_id VARCHAR,"
            + "scope VARCHAR,protocol VARCHAR,device_row_id BIGINT,camera_json VARCHAR,fingerprint VARCHAR,provider_id BIGINT,"
            + "model_name VARCHAR,prompt VARCHAR(400),change_only BOOLEAN,interval_seconds INT,origin VARCHAR,enabled BOOLEAN,"
            + "state VARCHAR,input_mode VARCHAR,target_interval_ms INT NOT NULL,confidence_percent INT NOT NULL,"
            + "delay_seconds INT DEFAULT 0,missed_windows INT DEFAULT 0,revision INT DEFAULT 1,matched BOOLEAN DEFAULT FALSE,"
            + "message VARCHAR,last_check BIGINT,last_event_id BIGINT,lease_until BIGINT DEFAULT 0,retry_at BIGINT,"
            + "deleted_at BIGINT NOT NULL DEFAULT 0,create_time BIGINT,"
            + "CONSTRAINT uk_cloud_vision_rule UNIQUE(tenant_id,actor_id,scope,fingerprint,deleted_at))");
        CloudVisionRules rules = new CloudVisionRules(devices, sources, providers, jdbc);
        SaTokenContext previous = SaManager.getSaTokenContext();
        try {
            SaManager.setSaTokenContext(new SaTokenContextForThreadLocal());
            MockHttpServletRequest http = new MockHttpServletRequest();
            SaTokenContextForThreadLocalStorage.setBox(new SaRequestForServlet(http),
                new SaResponseForServlet(new MockHttpServletResponse()), new SaStorageForServlet(http));
            SaHolder.getStorage().set(LoginHelper.USER_KEY, "operator");
            TenantContextHolder.setTenantId("tenant");
            for (int invalid : new int[]{0, 101})
                assertThrows(ServiceException.class, () -> rules.create(input(7, 0, invalid, 0)));
            for (int invalid : new int[]{-1, 999, 7001})
                assertThrows(ServiceException.class, () -> rules.create(input(7, 0, 80, invalid)));

            String id = rules.create(input(7, 0, null, null)).get(0);
            assertPolicy(rules, "FRAMES", 80, 0);
            rules.change(id, input(7, 1, 93, 1500));
            assertPolicy(rules, "FRAMES", 93, 1500);
            CloudVisionRules.Input toggle = new CloudVisionRules.Input();
            toggle.enabled = true;
            toggle.revision = 2;
            rules.change(id, toggle);
            assertPolicy(rules, "FRAMES", 93, 1500);
            jdbc.update("UPDATE vls_cloud_vision_rule SET matched=TRUE WHERE id=?", id);
            CloudVisionRules.Input edit = input(7, 3, 87, 1000);
            edit.enabled = true;
            rules.change(id, edit);
            assertEquals(true, jdbc.queryForObject("SELECT matched FROM vls_cloud_vision_rule", Boolean.class));
            toggle = new CloudVisionRules.Input();
            toggle.enabled = false;
            toggle.revision = 4;
            rules.change(id, toggle);
            assertPolicy(rules, "FRAMES", 87, 1000);
            rules.change(id, input(-1, 5, 90, 1000));
            assertPolicy(rules, "VIDEO", 90, 0);
            rules.change(id, input(7, 6, 80, 0));
            assertPolicy(rules, "FRAMES", 80, 0);
            assertThrows(ServiceException.class, () -> rules.delete(id, 6));
            rules.delete(id, 7);
            assertTrue(rules.list().isEmpty());
            assertTrue(jdbc.queryForObject("SELECT deleted_at FROM vls_cloud_vision_rule WHERE id=?", Long.class, id) > 0);
            String recreated = rules.create(input(7, 0, 80, 0)).get(0);
            assertEquals(1, rules.list().size());
            rules.delete(recreated, 1);
            assertTrue(rules.list().isEmpty());
            CloudVisionRules.Input longer = input(-1, 0, 80, 0);
            longer.prompt = String.join("", Collections.nCopies(2000, "甲"));
            String longId = rules.create(longer).get(0);
            assertEquals(longer.prompt, rules.list().get(0).get("prompt"));
            CloudVisionRules.Input enable = new CloudVisionRules.Input();
            enable.revision = 1;
            enable.enabled = true;
            rules.change(longId, enable);
            assertEquals(longer.prompt, rules.list().get(0).get("prompt"));
            rules.change(longId, input(-1, 2, 80, 0));
            assertEquals("有人经过", rules.list().get(0).get("prompt"));
        } finally {
            TenantContextHolder.clear();
            SaTokenContextForThreadLocalStorage.clearBox();
            SaManager.setSaTokenContext(previous);
            db.destroy();
        }
    }
}
