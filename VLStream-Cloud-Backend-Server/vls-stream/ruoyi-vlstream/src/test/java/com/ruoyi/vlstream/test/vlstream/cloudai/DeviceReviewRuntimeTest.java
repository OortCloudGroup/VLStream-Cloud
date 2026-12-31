package com.ruoyi.vlstream.test.vlstream.cloudai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.vlstream.test.vlstream.mapper.LlmReviewTaskMapper;
import com.ruoyi.vlstream.test.vlstream.pojo.entity.LlmReviewTask;
import com.ruoyi.vlstream.test.vlstream.service.LlmReviewTaskService;
import com.ruoyi.vlstream.test.vlstream.service.VlsEventReportApplicationService;
import org.junit.jupiter.api.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.Collections;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@Tag("dev")
class DeviceReviewRuntimeTest {
    private final ObjectMapper json = new ObjectMapper();
    private final JdbcTemplate jdbc = new JdbcTemplate(new DriverManagerDataSource(
        "jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1", "sa", ""));
    private final LlmReviewTaskMapper mapper = mock(LlmReviewTaskMapper.class);
    private final LlmReviewTaskService publisher = mock(LlmReviewTaskService.class);
    private final CloudFlowModels models = mock(CloudFlowModels.class);
    private final DeviceReviewEvidence media = mock(DeviceReviewEvidence.class);
    private final CloudDeviceService devices = mock(CloudDeviceService.class);
    private final VlsEventReportApplicationService reporting = mock(VlsEventReportApplicationService.class);
    private final DeviceReviewPlans plans = new DeviceReviewPlans(json, jdbc, devices, null, null);
    private final DeviceReviewRuntime runtime = new DeviceReviewRuntime(plans, devices, models, media, null, mapper,
        publisher, reporting, null, jdbc, new TransactionTemplate(new DataSourceTransactionManager(jdbc.getDataSource())));
    private final ObjectNode plan = json.createObjectNode().put("deviceModelId","cam-detector")
        .put("executionScope","dev:multi").put("name","Camera");
    private final ArrayNode steps = plan.putArray("steps");
    private final LlmReviewTask task = new LlmReviewTask();

    @BeforeEach void start() throws Exception {
        jdbc.execute("CREATE TABLE vls_device_review_execution(task_id BIGINT PRIMARY KEY,tenant_id VARCHAR,execution_scope VARCHAR,"
            + "flow_json VARCHAR,trace_json VARCHAR,small_run_id VARCHAR,phase VARCHAR,lease_owner VARCHAR,lease_until BIGINT,retry_at BIGINT)");
        jdbc.execute("CREATE TABLE vls_llm_review_task(id BIGINT PRIMARY KEY,tenant_id VARCHAR,review_status VARCHAR,decision VARCHAR,"
            + "confidence DOUBLE,reason VARCHAR,last_error VARCHAR,raw_response VARCHAR,formal_event_id VARCHAR,attempt_count INT,"
            + "next_retry_time TIMESTAMP,update_time TIMESTAMP)");
        jdbc.update("INSERT INTO vls_llm_review_task(id,tenant_id,review_status) VALUES(1,'A','FLOW_PENDING')");
        task.setId(1L);
        task.setTenantId("A");
        task.setEventPayloadJson("{\"deviceModelId\":\"cam-detector\",\"eventType\":\"test\"}");
        task.setConfigSnapshotJson("{\"maxRetries\":2}");
        task.setEventSink("VLS");
        when(reporting.eventSink()).thenReturn("VLS");
        when(mapper.selectById(1L)).thenAnswer(invocation -> {
            task.setReviewStatus(status());
            task.setFormalEventId(jdbc.queryForObject("SELECT formal_event_id FROM vls_llm_review_task", String.class));
            return task;
        });
        when(devices.read(anyString())).thenAnswer(invocation -> json.readTree((String)invocation.getArgument(0)));
        when(devices.executionScope()).thenReturn("dev:multi");
        when(media.load(eq(task),anyString())).thenReturn(new DeviceReviewEvidence.Window(
            Collections.singletonList(new byte[]{1, 2}), null));
        when(publisher.publishDeviceFlow(task)).thenReturn("event-1");
    }

    @AfterEach void finish() {
        runtime.shutdown();
        jdbc.execute("DROP ALL OBJECTS");
    }

    private String status() {
        return jdbc.queryForObject("SELECT review_status FROM vls_llm_review_task", String.class);
    }

    private void next(boolean expired) {
        assertEquals(1, jdbc.update("UPDATE vls_device_review_execution SET lease_owner='worker',lease_until=?,phase='RUNNING' WHERE phase<>'DONE'", System.currentTimeMillis() + 240000));
        runtime.execute(1L, "A", "worker", expired);
    }

    private ObjectNode decision(boolean hit) {
        return json.createObjectNode().put("hit", hit).put("confidence", 0.95).put("reason", "evidence");
    }

    @Test void resumesAtNextStepRespectsAlwaysAndPublishesOnceEvenWithMultipleHits() throws Exception {
        steps.addObject().put("kind","VISION").put("when","HIT").put("alert",false);
        steps.addObject().put("kind","JEV").put("when","ALWAYS").put("alert",true);
        steps.addObject().put("kind","VISION").put("when","HIT").put("alert",true);
        plans.track(task, plan.toString());
        when(models.evaluate(any(),any(),anyList(),isNull())).thenAnswer(invocation -> {
            ArrayNode previous = invocation.getArgument(1);
            JsonNode current = invocation.getArgument(0);
            assertEquals(steps.path(previous.size()-1), current);
            assertEquals("cam-detector", previous.path(0).path("modelId").asText());
            if (previous.size() == 2) assertFalse(previous.path(1).path("hit").asBoolean());
            return decision(previous.size() != 1);
        });
        next(false);
        assertEquals("FLOW_PROCESSING", status());
        verifyNoInteractions(publisher);
        next(false);
        assertEquals("FLOW_PROCESSING", status());
        verify(publisher).publishDeviceFlow(task);
        next(false);
        assertEquals("CONFIRMED", status());
        assertEquals(4, json.readTree(jdbc.queryForObject("SELECT trace_json FROM vls_device_review_execution", String.class)).size());
        assertEquals("event-1", jdbc.queryForObject("SELECT formal_event_id FROM vls_llm_review_task", String.class));
        verify(publisher,times(1)).publishDeviceFlow(task);
        verify(models,times(3)).evaluate(any(),any(),anyList(),isNull());
    }

    @Test void missBeforeHitOnlyEdgeStopsWithoutPublishingOrCallingTheNextProvider() {
        steps.addObject().put("kind","VISION").put("alert",false);
        steps.addObject().put("kind","JEV").put("when","HIT").put("alert",true);
        plans.track(task, plan.toString());
        when(models.evaluate(any(),any(),anyList(),isNull())).thenReturn(decision(false));
        next(false);
        assertEquals("REJECTED", status());
        verify(models,times(1)).evaluate(any(),any(),anyList(),isNull());
        verifyNoInteractions(publisher);
    }

    @Test void ambiguousJevFailureAndExpiredLeaseDoNotTriggerAnotherBillableRequest() {
        steps.addObject().put("kind","JEV").put("alert",true);
        plans.track(task, plan.toString());
        when(models.evaluate(any(),any(),anyList(),isNull())).thenThrow(new ServiceException("timeout"));
        next(false);
        assertEquals("MANUAL_REVIEW", status());
        verify(models,times(1)).evaluate(any(),any(),anyList(),isNull());
        verifyNoInteractions(publisher);
    }

    @Test void interruptedExternalStepGoesToReviewAndDoesNotRunAgain() {
        steps.addObject().put("kind","MULTIMODAL").put("alert",true);
        plans.track(task, plan.toString());
        next(true);
        assertEquals("MANUAL_REVIEW", status());
        verifyNoInteractions(models, media, publisher);
    }

    @Test void wrongOriginOrMismatchedDeviceNeverInvokesAModel() {
        steps.addObject().put("kind","VISION").put("alert",true);
        assertThrows(ServiceException.class, () -> plans.track(task,plan.deepCopy().put("deviceModelId","other").toString()));
        plans.track(task, plan.toString());
        when(devices.executionScope()).thenReturn("other:multi");
        assertThrows(ServiceException.class, () -> next(false));
        verifyNoInteractions(models, media, publisher);
    }
}
