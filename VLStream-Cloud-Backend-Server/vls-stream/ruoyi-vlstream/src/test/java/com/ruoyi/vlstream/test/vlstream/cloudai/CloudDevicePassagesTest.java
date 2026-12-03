package com.ruoyi.vlstream.test.vlstream.cloudai;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.common.helper.TenantContextHolder;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@Tag("dev")
class CloudDevicePassagesTest {
    private final ObjectMapper json = new ObjectMapper();
    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final CloudDeviceService service = mock(CloudDeviceService.class);
    private final CloudDevicePassages passages = new CloudDevicePassages(jdbc, service);
    private final Map<String, Object> run = new HashMap<>();
    private final ObjectNode snapshot = json.createObjectNode();
    private final ObjectNode batch = json.createObjectNode();
    private ObjectNode binding;
    private long now;

    @BeforeEach void setup() throws Exception {
        now = System.currentTimeMillis();
        TenantContextHolder.setTenantId("tenant-a");
        when(service.executionScope()).thenReturn("local:single");
        run.put("tenant_id", "tenant-a");
        run.put("actor_id", "operator");
        run.put("id", "run-a");
        run.put("planned_start", now - 1000);
        snapshot.put("executionScope", "local:single");
        snapshot.putArray("cameras").addObject().put("grantId", "camera-a").put("name", "门口");
        binding = snapshot.putArray("rules").addObject().put("bindingId", "binding-a").put("cameraKey", "camera-a");
        binding.putObject("labels").put("0", "person").put("1", "car");
        binding.set("lineCrossing", json.readTree("{\"ax\":0,\"ay\":0.5,\"bx\":1,\"by\":0.5,\"classId\":0,\"positiveIn\":true,\"keepAlerts\":false}"));
        batch.putArray("passages").addObject().put("bindingId", "binding-a").put("seq", 2L)
            .put("classId", 0).put("detectedAt", now).put("direction", "IN");
        batch.putArray("passageCoverage").addObject().put("bindingId", "binding-a").put("seq", 1L)
            .put("classId", 0).put("detectedAt", now);
    }

    @AfterEach void cleanup() { TenantContextHolder.clear(); }

    @Test void validatesGeometryAndRetainsMatchingModelClass() {
        ObjectNode oldLine = (ObjectNode)binding.get("lineCrossing");
        ObjectNode next = json.createObjectNode();
        next.set("labels", binding.get("labels").deepCopy());
        CloudDeviceService.retainLine(binding, next);
        assertEquals(CloudDevicePassages.validateLine(oldLine, binding.path("labels")), next.get("lineCrossing"));
        ((ObjectNode)next.get("labels")).put("0", "truck");
        assertThrows(ServiceException.class, () -> CloudDeviceService.retainLine(binding, next));
        oldLine.put("bx", 0.01);
        assertThrows(ServiceException.class, () -> CloudDevicePassages.validateLine(oldLine, binding.get("labels")));
        oldLine.put("bx", 1.01);
        assertThrows(ServiceException.class, () -> CloudDevicePassages.validateLine(oldLine, binding.get("labels")));
    }

    @Test void archiveOrdersCrossingsAndObservationBeforeAcknowledgement() {
        assertEquals(2, passages.ingest(run, snapshot, batch));
        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<Object[]>> rows = ArgumentCaptor.forClass(List.class);
        verify(jdbc).batchUpdate(contains("ON DUPLICATE KEY UPDATE"), rows.capture());
        assertArrayEquals(new Object[]{"run-a", 1L, "tenant-a", "operator", "local:single", "binding-a", "门口", "person", "OBSERVED", now}, rows.getValue().get(0));
        assertEquals("IN", rows.getValue().get(1)[8]);
        assertEquals(0, passages.ingest(run, snapshot, json.createObjectNode()));
    }

    @Test void rejectsInvalidRecordsAndCrossTenantBatches() {
        ObjectNode record = (ObjectNode)batch.withArray("passages").get(0);
        record.put("classId", 1);
        assertThrows(ServiceException.class, () -> passages.ingest(run, snapshot, batch));
        record.put("classId", 0).put("seq", 1L);
        assertThrows(ServiceException.class, () -> passages.ingest(run, snapshot, batch));
        record.put("seq", 2L).put("direction", "UNKNOWN");
        assertThrows(ServiceException.class, () -> passages.ingest(run, snapshot, batch));
        record.put("direction", "OUT");
        TenantContextHolder.setTenantId("another");
        assertThrows(ServiceException.class, () -> passages.ingest(run, snapshot, batch));
        verifyNoInteractions(jdbc);
    }
}
