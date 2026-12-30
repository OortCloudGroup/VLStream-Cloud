package com.ruoyi.vlstream.test.vlstream.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ruoyi.vlstream.test.vlstream.cloudai.DeviceReviewPlans;
import org.junit.jupiter.api.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@Tag("dev")
class DeviceDispatchReviewTest {
    private final JdbcTemplate jdbc = new JdbcTemplate(new DriverManagerDataSource(
        "jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=MySQL;DB_CLOSE_DELAY=-1;DATABASE_TO_LOWER=TRUE", "sa", ""));
    private final DeviceReviewPlans plans = mock(DeviceReviewPlans.class);
    private final DeviceDispatchReview service = new DeviceDispatchReview(jdbc, plans, null);

    @BeforeEach void setup() {
        LlmReviewScopesTest.createScopes(jdbc);
        jdbc.execute("CREATE TABLE vls_device_dispatch_review(request_id VARCHAR PRIMARY KEY,tenant_id VARCHAR,device_id VARCHAR,"
            + "model_id VARCHAR,model_name VARCHAR,operation_id VARCHAR,flow_json VARCHAR,state VARCHAR,base_revision BIGINT,applied_revision BIGINT)");
        jdbc.execute("CREATE TABLE vls_model_dispatch_task(request_id VARCHAR,tenant_id VARCHAR,device_id VARCHAR,"
            + "algorithm_id BIGINT,dispatch_status VARCHAR)");
        when(plans.scope()).thenReturn("local:multi");
        when(plans.read(anyString())).thenAnswer(a -> new ObjectMapper().readTree((String)a.getArgument(0)));
    }

    private void pending(String request, int model, String status, String operation) {
        jdbc.update("INSERT INTO vls_device_dispatch_review VALUES(?,'A','camera',?,'model',?,?,'WAITING',0,NULL)",
            request, Integer.toString(model), operation, "{\"executionScope\":\"local:multi\",\"deviceModelId\":\"" + model + "\"}");
        jdbc.update("INSERT INTO vls_model_dispatch_task VALUES(?,'A','camera',?,?)", request, model, status);
    }

    private String state(String request) {
        return jdbc.queryForObject("SELECT state FROM vls_device_dispatch_review WHERE request_id=?", String.class, request);
    }

    @Test void onlyMatchingFinalReceiptsInstallTheSuffixOnce() {
        pending("one", 7, "SENT", "batch");
        pending("two", 8, "SUCCESS", "batch");
        service.apply("one","A");
        service.apply("two","B");
        assertEquals("WAITING", state("one"));
        assertEquals("WAITING", state("two"));
        jdbc.update("UPDATE vls_model_dispatch_task SET dispatch_status='SUCCESS' WHERE request_id='one'");
        when(plans.scope()).thenReturn("other:multi");
        service.apply("one","A");
        assertEquals("WAITING", state("one"));
        when(plans.scope()).thenReturn("local:multi");
        service.apply("one","A");
        service.apply("two","A");
        service.apply("one","A");
        assertEquals("APPLIED", state("one"));
        assertEquals("APPLIED", state("two"));
        assertEquals(2, jdbc.queryForObject("SELECT COUNT(*) FROM vls_device_review_flow", Integer.class));
        assertEquals(2L, jdbc.queryForObject("SELECT revision FROM vls_llm_review_scope", Long.class));
        assertEquals("SELECTED", jdbc.queryForObject("SELECT device_mode FROM vls_llm_review_scope", String.class));
    }

    @Test void failedMismatchedOrLateReceiptDoesNotReplaceManualEdits() {
        pending("one", 7, "FAILED", "batch");
        pending("two", 8, "SUCCESS", "batch");
        pending("late", 9, "SUCCESS", "batch");
        jdbc.update("UPDATE vls_model_dispatch_task SET algorithm_id=1 WHERE request_id='two'");
        jdbc.update("INSERT INTO vls_llm_review_scope(tenant_id,scope_key,device_mode) VALUES('A','DEVICE:camera','OFF')");
        service.apply("one","A");
        service.apply("two","A");
        service.apply("late","A");
        assertEquals("FAILED", state("one"));
        assertEquals("FAILED", state("two"));
        assertEquals("CONFLICT", state("late"));
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM vls_device_review_flow", Integer.class));
        assertEquals("OFF", jdbc.queryForObject("SELECT device_mode FROM vls_llm_review_scope", String.class));
    }
}
