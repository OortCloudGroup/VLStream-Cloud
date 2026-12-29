package com.ruoyi.vlstream.test.vlstream.cloudai;

import cn.dev33.satoken.SaManager;
import cn.dev33.satoken.context.SaHolder;
import cn.dev33.satoken.context.SaTokenContext;
import cn.dev33.satoken.context.SaTokenContextForThreadLocal;
import cn.dev33.satoken.context.SaTokenContextForThreadLocalStorage;
import cn.dev33.satoken.servlet.model.SaRequestForServlet;
import cn.dev33.satoken.servlet.model.SaResponseForServlet;
import cn.dev33.satoken.servlet.model.SaStorageForServlet;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.common.helper.LoginHelper;
import com.ruoyi.common.helper.TenantContextHolder;
import com.ruoyi.vlstream.test.vlstream.pojo.dto.ActiveSafetyEventReport;
import com.ruoyi.vlstream.test.vlstream.service.VlsEventReportApplicationService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@Tag("dev")
class CloudDevicePassagesTest {
    private static final String FRONT = "7eaf2268-010c-4058-ac1e-902749e73533";
    private static final String REAR = "dfc1ff46-de71-499b-b01f-2aece93e0109";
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
        assertEquals(CloudPassageRules.validate(oldLine, binding.path("labels")), next.get("lineCrossing"));
        ((ObjectNode)next.get("labels")).put("0", "truck");
        assertThrows(ServiceException.class, () -> CloudDeviceService.retainLine(binding, next));
        oldLine.put("bx", 0.01);
        assertThrows(ServiceException.class, () -> CloudPassageRules.validate(oldLine, binding.get("labels")));
        oldLine.put("bx", 1.01);
        assertThrows(ServiceException.class, () -> CloudPassageRules.validate(oldLine, binding.get("labels")));
    }

    @Test void archiveOrdersCrossingsAndObservationBeforeAcknowledgement() {
        assertEquals(2, passages.ingest(run, snapshot, batch));
        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<Object[]>> rows = ArgumentCaptor.forClass(List.class);
        verify(jdbc).batchUpdate(contains("ON DUPLICATE KEY UPDATE"), rows.capture());
        assertArrayEquals(new Object[]{"run-a", 1L, "tenant-a", "operator", "local:single", "binding-a", "门口", "person", "OBSERVED", now, null, null}, rows.getValue().get(0));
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

    private ObjectNode addZone(String id, String name, int category) {
        ObjectNode rule = (ObjectNode)binding.get("lineCrossing");
        ObjectNode zone = rule.withArray("zones").addObject().put("id", id).put("name", name)
            .put("classId", category).put("inertia", 3).put("loiteringTime", 5).put("alerts", true);
        ArrayNode points = zone.putArray("points");
        points.addObject().put("x", 0).put("y", 0);
        points.addObject().put("x", 1).put("y", 0);
        points.addObject().put("x", 1).put("y", 1);
        points.addObject().put("x", 0).put("y", 1);
        return zone;
    }

    @Test void campusRulesRequireMatchingClassesAndValidateTheirOwnParameters() {
        ObjectNode zone = addZone(FRONT, "门口", 0).put("campus", "CROWD").put("minPeople", 3).put("campusMode", "absence");
        JsonNode line = binding.get("lineCrossing"), labels = binding.get("labels");
        ObjectNode saved = CloudPassageRules.validate(line, labels);
        assertEquals("crowd", saved.path("zones").get(0).path("campusMode").asText());
        assertEquals(saved, CloudPassageRules.validate(saved, labels));
        zone.put("minPeople", 1);
        assertThrows(ServiceException.class, () -> CloudPassageRules.validate(line, labels));
        zone.put("campus", "PARKING");
        assertThrows(ServiceException.class, () -> CloudPassageRules.validate(line, labels));
        zone.put("campus", "HOURS").put("startTime", "23:00").put("endTime", "06:00");
        assertDoesNotThrow(() -> CloudPassageRules.validate(line, labels));
        zone.put("endTime", "25:00");
        assertThrows(ServiceException.class, () -> CloudPassageRules.validate(line, labels));
        zone.put("campus", "UNKNOWN");
        assertThrows(ServiceException.class, () -> CloudPassageRules.validate(line, labels));
        assertTrue(CloudCampusRules.choices(json.createObjectNode().put("0", "mouse")).isEmpty());
        assertTrue(CloudCampusRules.choices(json.createObjectNode().put("0", "non-violence")).isEmpty());
        assertEquals("RODENT", CloudCampusRules.choices(json.createObjectNode().put("0", "Mouse")).get(0).get("code").asText());
    }

    @Test void absenceUsesObservedTimeWithNoPersonBoxAndOnlyWithinFrozenRule() {
        addZone(FRONT, "值班室", 0).put("campus", "ABSENCE");
        ObjectNode saved = CloudPassageRules.validate(binding.get("lineCrossing"), binding.get("labels"));
        ObjectNode report = json.createObjectNode();
        report.putArray("detections");
        ObjectNode fact = report.putObject("observation").put("mode", "absence").put("durationMs", 5000)
            .put("zoneId", FRONT).put("zoneName", "值班室").put("classId", 0);
        assertEquals("ABSENCE", CloudDeviceEvents.validateEvidence(saved, report).get("campus").asText());
        fact.put("durationMs", 4999);
        assertThrows(ServiceException.class, () -> CloudDeviceEvents.validateEvidence(saved, report));
        fact.put("durationMs", 5000).put("zoneId", REAR);
        assertThrows(ServiceException.class, () -> CloudDeviceEvents.validateEvidence(saved, report));
        report.remove("observation");
        assertThrows(ServiceException.class, () -> CloudDeviceEvents.validateEvidence(saved, report));
    }

    @Test void retainsZonesWithTheirOwnClassesAndRejectsModelDrift() {
        addZone(FRONT, " 入口 ", 0);
        addZone(REAR, "停车场", 1);
        ObjectNode replacement = json.createObjectNode();
        replacement.set("labels", binding.path("labels").deepCopy());
        CloudDeviceService.retainLine(binding, replacement);
        JsonNode result = replacement.path("lineCrossing");
        assertTrue(result.has("ax"));
        assertEquals("入口", result.path("zones").get(0).path("name").asText());
        assertEquals(1, result.path("zones").get(1).path("classId").asInt());
        assertEquals(result, CloudPassageRules.validate(result, binding.path("labels")));
        ((ObjectNode)replacement.get("labels")).put("1", "bus");
        assertThrows(ServiceException.class, () -> CloudDeviceService.retainLine(binding, replacement));
    }

    @Test void checksZoneGeometryIdentifiersAndTimingBeforeSave() {
        ObjectNode zone = addZone(FRONT, "入口", 0);
        JsonNode rule = binding.get("lineCrossing");
        JsonNode labels = binding.get("labels");
        zone.put("inertia", 11);
        assertThrows(ServiceException.class, () -> CloudPassageRules.validate(rule, labels));
        zone.put("inertia", 1).put("loiteringTime", -1);
        assertThrows(ServiceException.class, () -> CloudPassageRules.validate(rule, labels));
        zone.put("loiteringTime", 600).put("classId", 2);
        assertThrows(ServiceException.class, () -> CloudPassageRules.validate(rule, labels));
        zone.put("classId", 0);
        ObjectNode other = addZone(FRONT, "后门", 1);
        assertThrows(ServiceException.class, () -> CloudPassageRules.validate(rule, labels));
        other.put("id", REAR).put("name", "入口 ");
        assertThrows(ServiceException.class, () -> CloudPassageRules.validate(rule, labels));
        other.put("name", "后门");
        ArrayNode points = zone.withArray("points");
        points.insertObject(2).put("x", 0.4).put("y", 0.5);
        assertDoesNotThrow(() -> CloudPassageRules.validate(rule, labels));
        points.remove(2);
        ((ObjectNode)points.get(0)).put("x", -0.1);
        assertThrows(ServiceException.class, () -> CloudPassageRules.validate(rule, labels));
        ((ObjectNode)points.get(0)).put("x", 0).put("y", 1);
        ((ObjectNode)points.get(3)).put("y", 0);
        assertThrows(ServiceException.class, () -> CloudPassageRules.validate(rule, labels));
    }

    @Test void zoneOnlyRunArchivesCoverageAgainstFrozenZoneAndRejectsMissingOrForgedZone() {
        addZone(FRONT, "入口", 0);
        addZone(REAR, "后门", 1);
        ObjectNode rule = (ObjectNode)binding.get("lineCrossing");
        rule.remove(Arrays.asList("ax", "ay", "bx", "by", "positiveIn"));
        assertFalse(CloudPassageRules.validate(rule, binding.get("labels")).has("ax"));
        assertThrows(ServiceException.class, () -> passages.ingest(run, snapshot, batch));
        ObjectNode crossing = (ObjectNode)batch.path("passages").get(0);
        ObjectNode coverage = (ObjectNode)batch.path("passageCoverage").get(0);
        coverage.put("zoneId", FRONT);
        crossing.put("zoneId", "unknown");
        assertThrows(ServiceException.class, () -> passages.ingest(run, snapshot, batch));
        crossing.put("zoneId", REAR);
        assertThrows(ServiceException.class, () -> passages.ingest(run, snapshot, batch));
        verifyNoInteractions(jdbc);
        crossing.put("classId", 1).put("zoneName", "客户端自填");
        assertEquals(2, passages.ingest(run, snapshot, batch));
        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<Object[]>> rows = ArgumentCaptor.forClass(List.class);
        verify(jdbc).batchUpdate(contains("zone_id,zone_name"), rows.capture());
        assertEquals(FRONT, rows.getValue().get(0)[10]);
        assertEquals("入口", rows.getValue().get(0)[11]);
        assertEquals("car", rows.getValue().get(1)[7]);
        assertEquals(REAR, rows.getValue().get(1)[10]);
        assertEquals("后门", rows.getValue().get(1)[11]);
    }

    @Test void zoneAlertsRequireConfiguredZoneAndPreserveNameInActiveSafetyEvidence() throws Exception {
        ObjectNode zone = addZone(FRONT, "入口", 0);
        binding.put("modelId", "m");
        snapshot.putArray("models").addObject().put("modelId", "m").set("labels", binding.get("labels"));
        ((ObjectNode)snapshot.path("cameras").get(0)).put("deviceId", "device");
        run.put("snapshot_json", "snapshot");
        CloudAiService catalog = mock(CloudAiService.class);
        when(catalog.read("snapshot")).thenReturn(snapshot);
        CloudAiLocalEventSink local = mock(CloudAiLocalEventSink.class);
        VlsEventReportApplicationService app = mock(VlsEventReportApplicationService.class);
        CloudDeviceEvents events = new CloudDeviceEvents(jdbc, catalog, app, null, null, new CloudAiReviewPublisher(jdbc, app, local, null), null);
        ObjectNode report = json.createObjectNode().put("id", REAR).put("cameraKey", "camera-a").put("modelId", "m")
            .put("bindingId", "binding-a").put("detectedAt", now);
        ObjectNode detection = report.putArray("detections").addObject().put("classId", 0).put("confidence", 0.95);
        Map<String, String> files = new HashMap<>();
        files.put("original", "a");
        files.put("annotated", "b");
        assertThrows(ServiceException.class, () -> events.ingest(run, report, files));
        detection.put("zoneId", FRONT).put("zoneName", "错误区域");
        assertThrows(ServiceException.class, () -> events.ingest(run, report, files));
        detection.put("zoneName", "入口");
        zone.put("alerts", false);
        assertThrows(ServiceException.class, () -> events.ingest(run, report, files));
        verifyNoInteractions(local, jdbc);
        zone.put("alerts", true);
        events.ingest(run, report, files);
        ArgumentCaptor<ActiveSafetyEventReport> stored = ArgumentCaptor.forClass(ActiveSafetyEventReport.class);
        verify(local).create(eq("tenant-a"), anyLong(), stored.capture());
        JsonNode saved = json.readTree(stored.getValue().getMqttPayloadJson()).path("detections").get(0);
        assertEquals(FRONT, saved.path("zoneId").asText());
        assertEquals("入口", saved.path("zoneName").asText());
    }

    @Test void dailyReportSeparatesZonesFromSameClassLineAndDoesNotInventCounts() {
        addZone(FRONT, "入口", 0);
        addZone(REAR, "后门", 0);
        Map<String, Object> configured = new HashMap<>();
        configured.put("id", "binding-a");
        configured.put("rule_json", "rule");
        configured.put("camera_json", "camera");
        when(service.read("rule")).thenReturn(binding);
        when(service.read("camera")).thenReturn(snapshot.path("cameras").get(0));
        when(jdbc.queryForList(startsWith("SELECT id,camera_json"), eq("tenant-a"), eq("operator"), eq("local:single")))
            .thenReturn(Collections.singletonList(configured));
        Map<String, Object> sampled = new HashMap<>();
        sampled.put("bindingId", "binding-a");
        sampled.put("className", "person");
        sampled.put("zoneId", FRONT);
        sampled.put("inCount", 2);
        when(jdbc.queryForList(contains("GROUP BY binding_id,class_name,zone_id"), eq("tenant-a"), eq("operator"),
                eq("local:single"), anyLong(), anyLong())).thenReturn(new ArrayList<>(Collections.singletonList(sampled)));
        SaTokenContext previous = SaManager.getSaTokenContext();
        try {
            SaManager.setSaTokenContext(new SaTokenContextForThreadLocal());
            MockHttpServletRequest request = new MockHttpServletRequest();
            SaTokenContextForThreadLocalStorage.setBox(new SaRequestForServlet(request),
                new SaResponseForServlet(new MockHttpServletResponse()), new SaStorageForServlet(request));
            SaHolder.getStorage().set(LoginHelper.USER_KEY, "operator");
            JsonNode records = json.valueToTree(passages.report(null).get("records"));
            assertEquals(3, records.size());
            assertTrue(records.get(0).path("observed").asBoolean());
            assertEquals(2, records.get(0).path("inCount").asInt());
            assertTrue(records.get(1).path("zoneId").isNull());
            assertEquals(REAR, records.get(2).path("zoneId").asText());
            assertFalse(records.get(2).path("observed").asBoolean());
            assertTrue(records.get(2).path("inCount").isNull());
        } finally {
            SaTokenContextForThreadLocalStorage.clearBox();
            SaManager.setSaTokenContext(previous);
        }
    }
}
