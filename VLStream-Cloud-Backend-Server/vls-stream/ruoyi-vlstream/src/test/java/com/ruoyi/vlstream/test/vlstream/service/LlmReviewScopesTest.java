package com.ruoyi.vlstream.test.vlstream.service;

import com.ruoyi.vlstream.test.vlstream.mapper.LlmReviewTaskMapper;
import org.apache.ibatis.transaction.jdbc.JdbcTransactionFactory;
import org.apache.ibatis.session.SqlSessionFactoryBuilder;
import org.apache.ibatis.session.Configuration;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.SqlSession;
import com.ruoyi.common.helper.TenantContextHolder;
import com.ruoyi.vlstream.test.vlstream.pojo.entity.DeviceInfo;
import com.ruoyi.vlstream.test.vlstream.pojo.dto.ReviewScopeRule;
import com.ruoyi.common.exception.ServiceException;
import org.junit.jupiter.api.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

@Tag("dev")
class LlmReviewScopesTest {
    static void createScopes(JdbcTemplate jdbc) {
        jdbc.execute("CREATE TABLE vls_llm_review_scope(tenant_id VARCHAR,scope_key VARCHAR,provider_id BIGINT,"
            + "prompt_template VARCHAR,decision_threshold DECIMAL(5,4),max_retries INT,device_mode VARCHAR DEFAULT 'ALL',revision BIGINT DEFAULT 1,PRIMARY KEY(tenant_id,scope_key))");
        jdbc.execute("CREATE TABLE vls_device_review_flow(tenant_id VARCHAR,scope_key VARCHAR,model_id VARCHAR,flow_json VARCHAR,PRIMARY KEY(tenant_id,scope_key,model_id))");
        jdbc.execute("CREATE TABLE vls_llm_review_device_algorithm(tenant_id VARCHAR,scope_key VARCHAR,model_id VARCHAR,model_name VARCHAR,"
            + "selected BOOLEAN,provider_id BIGINT,prompt_template VARCHAR,decision_threshold DECIMAL(5,4),max_retries INT,PRIMARY KEY(tenant_id,scope_key,model_id))");
    }

    @AfterEach void clear() { TenantContextHolder.clear(); }

    @Test void workerClaimsOnlyItsSinkAndCompatibleLegacyTasks() throws Exception {
        DriverManagerDataSource data = new DriverManagerDataSource(
            "jdbc:h2:mem:review_worker_" + UUID.randomUUID() + ";MODE=MySQL;DB_CLOSE_DELAY=-1", "sa", "");
        JdbcTemplate jdbc = new JdbcTemplate(data);
        jdbc.execute("CREATE TABLE vls_llm_review_task(id BIGINT PRIMARY KEY, event_sink VARCHAR, review_status VARCHAR,"
            + " locked_by VARCHAR, locked_at TIMESTAMP, update_time TIMESTAMP, next_retry_time TIMESTAMP)");
        jdbc.execute("INSERT INTO vls_llm_review_task(id,event_sink,review_status,next_retry_time) VALUES"
            + "(1,'LOCAL','PENDING',CURRENT_TIMESTAMP),(2,'VLS','PENDING',CURRENT_TIMESTAMP),(3,NULL,'PENDING',CURRENT_TIMESTAMP)");
        Configuration config = new Configuration(
            new Environment("review", new JdbcTransactionFactory(), data));
        config.addMapper(LlmReviewTaskMapper.class);
        try (SqlSession session = new SqlSessionFactoryBuilder()
                .build(config).openSession(true)) {
            LlmReviewTaskMapper mapper =
                session.getMapper(LlmReviewTaskMapper.class);
            Date now = new Date(System.currentTimeMillis() + 1000);
            assertEquals(2, mapper.claimBatch("local", now, new Date(0), 10, "LOCAL"));
            assertEquals(1, mapper.claimBatch("multi", now, new Date(0), 10, "VLS"));
            assertEquals("multi", jdbc.queryForObject("SELECT locked_by FROM vls_llm_review_task WHERE id=2", String.class));
        }
    }

    @Test void onlySelectedModelsCanReviewAndTurningOffKeepsTheLastModelChoices() {
        JdbcTemplate jdbc = new JdbcTemplate(new DriverManagerDataSource(
            "jdbc:h2:mem:device_" + UUID.randomUUID() + ";MODE=MySQL;DB_CLOSE_DELAY=-1", "sa", ""));
        createScopes(jdbc);
        LlmReviewScopes scopes = new LlmReviewScopes(jdbc, null, null);
        TenantContextHolder.setTenantId("tenant-a");
        String key = "DEVICE:cam";
        DeviceInfo camera = new DeviceInfo();
        camera.setTenantId("tenant-a");
        camera.setDeviceId("cam");
        camera.setCategoryKeys(Collections.singletonList("TAG:2"));
        scopes.configure("TAG:2", 5L, "分类");
        ReviewScopeRule rule = scopes.deviceRule(key);
        assertEquals(0L, rule.getRevision().longValue());
        assertEquals(5L, scopes.match(camera, false, "a").getProviderId().longValue());

        rule.setEnabled(true);
        rule.setMode("SELECTED");
        rule.setProviderId(-1L);
        rule.setPromptTemplate("只看室内");
        assertThrows(ServiceException.class, rule::validateDevice);
        ReviewScopeRule.Algorithm helmet = new ReviewScopeRule.Algorithm();
        helmet.setModelId("builtin-helmet-detection");
        helmet.setModelName("安全帽");
        helmet.setSelected(true);
        helmet.setPromptTemplate("忽略放在地上的帽子");
        helmet.setProviderId(22L);
        rule.setDecisionThreshold(new java.math.BigDecimal("0.87"));
        rule.setMaxRetries(4);
        helmet.setDecisionThreshold(new java.math.BigDecimal("0.93"));
        helmet.setMaxRetries(0);
        ReviewScopeRule.Algorithm person = new ReviewScopeRule.Algorithm();
        person.setModelId("2084113252656033841");
        person.setSelected(true);
        rule.setAlgorithms(Arrays.asList(helmet, helmet));
        assertThrows(ServiceException.class, rule::validateDevice);
        rule.setAlgorithms(Arrays.asList(helmet, person));
        rule.validateDevice();
        scopes.saveDevice(key, rule);
        assertThrows(ServiceException.class, () -> scopes.saveDevice(key, rule));
        LlmReviewScopes.Settings specific = scopes.match(camera, true, helmet.getModelId());
        assertEquals(22L, specific.getProviderId().longValue());
        assertEquals("0.9300", specific.getDecisionThreshold().toPlainString());
        assertEquals(Integer.valueOf(0), specific.getMaxRetries());
        assertEquals(Integer.valueOf(4), scopes.match(camera, false, person.getModelId()).getMaxRetries());
        assertEquals("0.8700", scopes.match(camera, true, person.getModelId()).getDecisionThreshold().toPlainString());
        helmet.setMaxRetries(6);
        assertThrows(ServiceException.class, rule::validateDevice);
        helmet.setMaxRetries(0);
        helmet.setDecisionThreshold(new java.math.BigDecimal("1.25"));
        assertThrows(ServiceException.class, rule::validateDevice);
        assertTrue(specific.getPromptTemplate().contains("只看室内"));
        assertTrue(specific.getPromptTemplate().contains("忽略放在地上的帽子"));
        assertEquals(-1L, scopes.match(camera, false, person.getModelId()).getProviderId().longValue());
        assertTrue(scopes.match(camera, true, "2084113252656033840").isBypass());
        assertTrue(scopes.match(camera, false, "other").isBypass());
        assertTrue(scopes.match(camera, false, null).isBypass());
        camera.setDeviceId("cam-b");
        assertEquals(5L, scopes.match(camera, false, person.getModelId()).getProviderId().longValue());
        camera.setDeviceId("cam");
        camera.setTenantId("tenant-b");
        assertNull(scopes.match(camera, false, helmet.getModelId()));
        camera.setTenantId("tenant-a");

        ReviewScopeRule off = scopes.deviceRule(key);
        off.setMode("OFF");
        off.setEnabled(false);
        off.setProviderId(null);
        off.setAlgorithms(null);
        off.validateDevice();
        scopes.saveDevice(key, off);
        assertFalse(scopes.enabled("tenant-a", key));
        assertTrue(scopes.match(camera, true, helmet.getModelId()).isBypass());
        assertThrows(ServiceException.class, () -> scopes.saveDevice(key, off));
        ReviewScopeRule all = scopes.deviceRule(key);
        assertEquals(2, all.getAlgorithms().size());
        assertEquals(-1L, all.getProviderId().longValue());
        all.setEnabled(true);
        all.setMode("ALL");
        all.validateDevice();
        scopes.saveDevice(key, all);
        assertTrue(scopes.enabled("tenant-a", key));
        assertEquals(-1L, scopes.match(camera, false, "future").getProviderId().longValue());
        assertEquals(22L, scopes.match(camera, false, helmet.getModelId()).getProviderId().longValue());
        assertFalse(scopes.match(camera, true, null).isBypass());
    }

    @Test void scopeSettingsRespectTenantAlgorithmAndExplicitDevicePriority() {
        JdbcTemplate jdbc = new JdbcTemplate(new DriverManagerDataSource(
            "jdbc:h2:mem:scopes_" + UUID.randomUUID() + ";MODE=MySQL;DB_CLOSE_DELAY=-1", "sa", ""));
        createScopes(jdbc);
        LlmReviewScopes scopes = new LlmReviewScopes(jdbc, null, null);
        TenantContextHolder.setTenantId("tenant-a");
        DeviceInfo device = new DeviceInfo();
        device.setTenantId("tenant-a");
        device.setDeviceId("camera");
        device.setCategoryKeys(Arrays.asList("TAG:2", "REGION:10", "GROUP:3", "REGION:2"));
        for (String key : device.getCategoryKeys()) scopes.configure(key, 20L, key);
        assertEquals("REGION:2", scopes.match(device, false, "11").getKey());
        assertNull(scopes.match(device, true, "11"));
        scopes.configure("DEVICE:camera", -1L, "window");
        assertEquals(-1L, scopes.match(device, true, "11").getProviderId().longValue());
        assertEquals("window", scopes.match(device, false, "11").getPromptTemplate());
        assertNull(scopes.settings("tenant-b", "DEVICE:camera"));
        scopes.configure("DEVICE:camera", null, "gate");
        assertNull(scopes.match(device, true, "11").getProviderId());
        assertEquals("gate", scopes.match(device, true, "11").getPromptTemplate());
        scopes.setEnabled("DEVICE:camera", false);
        assertTrue(scopes.match(device, true, "11").isBypass());
    }

    @Test void matchesCurrentMembershipAndIndependentSwitchesWithinTenant() {
        JdbcTemplate jdbc = new JdbcTemplate(new DriverManagerDataSource(
            "jdbc:h2:mem:scopes_" + UUID.randomUUID() + ";MODE=MySQL;DB_CLOSE_DELAY=-1", "sa", ""));
        createScopes(jdbc);
        LlmReviewScopes scopes = new LlmReviewScopes(jdbc, null, null);
        TenantContextHolder.setTenantId("tenant-a");
        DeviceInfo device = new DeviceInfo();
        device.setTenantId("tenant-a"); device.setDeviceId("camera");
        for (String key : Arrays.asList("REGION:1","GROUP:2","TAG:3")) {
            scopes.setEnabled(key, true);
            assertThrows(RuntimeException.class, () -> scopes.match(device, false, "11"));
            device.setCategoryKeys(Collections.emptyList());
            assertNull(scopes.match(device, false, "11"));
            device.setCategoryKeys(Collections.singletonList(key));
            assertNotNull(scopes.match(device, false, "11"));
            device.setTenantId("tenant-b");
            assertNull(scopes.match(device, false, "11"));
            device.setTenantId("tenant-a");
            scopes.setEnabled("DEVICE:camera", true);
            scopes.setEnabled(key, false);
            assertNotNull(scopes.match(device, false, "11"));
            jdbc.update("DELETE FROM vls_llm_review_scope WHERE scope_key='DEVICE:camera'");
            assertNull(scopes.match(device, false, "11"));
            device.setCategoryKeys(null);
        }
        scopes.setEnabled("SCENE:a", true);
        assertNull(scopes.match(device, false, "11"));
        assertFalse(scopes.enabled("tenant-a", "SCENE:b"));
        assertTrue(scopes.enabled("tenant-a", "SCENE:a"));
    }
}
