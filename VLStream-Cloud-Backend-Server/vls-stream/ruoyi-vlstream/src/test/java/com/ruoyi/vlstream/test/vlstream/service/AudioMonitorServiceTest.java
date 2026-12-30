package com.ruoyi.vlstream.test.vlstream.service;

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
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.common.helper.LoginHelper;
import com.ruoyi.common.helper.TenantContextHolder;
import com.ruoyi.oss.core.OssClient;
import com.ruoyi.vlstream.test.vlstream.audio.AudioLocalModelRuntime;
import com.ruoyi.vlstream.test.vlstream.audio.AudioMonitorEvents;
import com.ruoyi.vlstream.test.vlstream.audio.AudioMonitorService;
import com.ruoyi.vlstream.test.vlstream.cloudai.CloudAiLocalEventSink;
import com.ruoyi.vlstream.test.vlstream.cloudai.CloudAiSources;
import com.ruoyi.vlstream.test.vlstream.compute.ComputeSharedQueueService;
import com.ruoyi.vlstream.test.vlstream.data.SampleMediaInspector;
import com.ruoyi.vlstream.test.vlstream.enums.AlgorithmCategoryEnum;
import com.ruoyi.vlstream.test.vlstream.mapper.EventReportOutboxMapper;
import com.ruoyi.vlstream.test.vlstream.mapper.VlsAlgorithmMapper;
import com.ruoyi.vlstream.test.vlstream.pojo.dto.ActiveSafetyEventReport;
import com.ruoyi.vlstream.test.vlstream.pojo.entity.Algorithm;
import com.ruoyi.vlstream.test.vlstream.pojo.entity.AlgorithmModel;
import com.ruoyi.vlstream.test.vlstream.pojo.entity.DeviceMediaUpload;
import com.ruoyi.vlstream.test.vlstream.pojo.entity.EventManagement;
import com.ruoyi.vlstream.test.vlstream.pojo.entity.EventReportOutbox;
import org.apache.commons.codec.digest.DigestUtils;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.util.ReflectionTestUtils;

import java.io.ByteArrayInputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@Tag("dev")
class AudioMonitorServiceTest {
    private final ObjectMapper json = new ObjectMapper();
    private final CloudAiSources sources = mock(CloudAiSources.class);
    private final AudioLocalModelRuntime runtime = mock(AudioLocalModelRuntime.class);
    private final VlsAlgorithmMapper algorithms = mock(VlsAlgorithmMapper.class);
    private final CloudAiLocalEventSink local = mock(CloudAiLocalEventSink.class);
    private final CloudAiEvidenceStore evidence = mock(CloudAiEvidenceStore.class);
    private final EventReportOutboxMapper outbox = mock(EventReportOutboxMapper.class);
    private final IVlsEventManagementService formal = mock(IVlsEventManagementService.class);
    private final VlsEventReportApplicationService application = new VlsEventReportApplicationService(formal, null, outbox, null);
    private final List<Object[]> updates = new ArrayList<>();
    private final Map<String, Object> rule = new HashMap<>();
    private final Map<String, Object> existing = new HashMap<>();
    private final JdbcTemplate jdbc = mock(JdbcTemplate.class, call -> {
        Object[] args = call.getArguments();
        if ("update".equals(call.getMethod().getName())) {
            updates.add(args);
            return 1;
        }
        if ("queryForList".equals(call.getMethod().getName())) {
            String sql = (String) args[0];
            if (sql.contains("FROM vls_audio_monitor_event WHERE")) {
                assertTrue(sql.endsWith("FOR UPDATE"));
                return existing.isEmpty() ? Collections.emptyList() : Collections.singletonList(existing);
            }
            if (sql.contains("FROM vls_audio_monitor_rule")) {
                assertTrue(sql.contains("tenant_id=? AND actor_id=? AND scope=?"));
                return Collections.singletonList(rule);
            }
        }
        return Mockito.RETURNS_DEFAULTS.answer(call);
    });
    private final AudioMonitorEvents events = new AudioMonitorEvents(jdbc, json, evidence, null, local, application, mock(ComputeSharedQueueService.class));
    private final AudioMonitorService service = new AudioMonitorService(jdbc, json, mock(ComputeSharedQueueService.class),
        application, algorithms, sources, runtime, new SampleMediaInspector(), events, mock(com.ruoyi.vlstream.test.vlstream.cloudai.CloudDeviceService.class));
    private final Algorithm algorithm = new Algorithm();
    private final AlgorithmModel model = new AlgorithmModel();
    private final String ruleId = UUID.randomUUID().toString();
    private final String alertId = UUID.randomUUID().toString();
    private SaTokenContext previous;

    @BeforeEach
    void login() throws Exception {
        previous = SaManager.getSaTokenContext();
        SaManager.setSaTokenContext(new SaTokenContextForThreadLocal());
        MockHttpServletRequest http = new MockHttpServletRequest();
        SaTokenContextForThreadLocalStorage.setBox(new SaRequestForServlet(http),
            new SaResponseForServlet(new MockHttpServletResponse()), new SaStorageForServlet(http));
        SaHolder.getStorage().set(LoginHelper.USER_KEY, "operator");
        TenantContextHolder.setTenantId("tenant");
        rule.put("id", ruleId);
        rule.put("actor_id", "operator");
        rule.put("tenant_id", "tenant");
        rule.put("revision", 1);
        rule.put("name", "求助告警");
        rule.put("scope", "local:single");
        rule.put("source_mode", "CAMERA");
        rule.put("camera_json", "{\"deviceId\":\"CAM-1\",\"name\":\"门口\",\"url\":\"private\"}");
        rule.put("model_id", 2L);
        rule.put("task_type", "speech_wakeup");
        rule.put("confidence", 0.5);
        rule.put("pre_seconds", 5);
        rule.put("post_seconds", 5);
        algorithm.setCategory(AlgorithmCategoryEnum.speechWakeup);
        when(algorithms.selectAudioMonitorTargets("tenant", 1L)).thenReturn(Collections.singletonList(algorithm));
        model.setId(2L);
        model.setVersion(1);
        when(runtime.requireModel(2L, "speech_wakeup")).thenReturn(model);
        when(evidence.archiveAudio(any(), eq(ruleId), anyString(), anyString(), anyLong(), anyString())).thenReturn("wav-1");
    }

    @AfterEach
    void clear() {
        TenantContextHolder.clear();
        SaTokenContextForThreadLocalStorage.clearBox();
        SaManager.setSaTokenContext(previous);
    }

    private AudioMonitorService.Rule input() {
        AudioMonitorService.Rule input = new AudioMonitorService.Rule();
        input.algorithmId = 1L;
        input.modelId = 2L;
        input.name = "告警";
        input.grantId = "grant";
        return input;
    }

    @Test
    void simulationClearsGrantAndCameraRequiresOwnership() {
        AudioMonitorService.Rule input = input();
        input.sourceMode = "SIMULATION";
        input.confidence = 1;
        input.preSeconds = 0;
        input.postSeconds = 30;
        input.cooldownSeconds = 3600;
        String id = service.createRule(input);
        Object[] saved = updates.get(0);
        assertNull(saved[3]);
        assertNull(saved[4]);
        assertEquals("READY_SIMULATION", saved[16]);
        assertEquals(Arrays.asList(id, "tenant", "operator", "local:single"), Arrays.asList(saved).subList(17, 21));
        verifyNoInteractions(sources);
        input.sourceMode = "CAMERA";
        when(sources.owned("grant")).thenThrow(new ServiceException("未授权", 403))
            .thenReturn(json.createObjectNode().put("deviceId", "cam").put("url", "private"));
        assertThrows(ServiceException.class, () -> service.createRule(input));
        service.updateRule(id, input);
        assertEquals("STARTING", updates.get(1)[16]);
        assertFalse(updates.get(1)[4].toString().contains("private"));
        service.toggleRule(id, false);
        service.deleteRule(id);
        for (Object[] change : updates.subList(1, 4)) {
            assertTrue(change[0].toString().contains("tenant_id=? AND actor_id=? AND scope=? AND is_deleted=0"));
            assertTrue(change[0].toString().contains("revision=revision+1"));
        }
    }

    @Test
    void acceptsLabelTextOrArraysAndProtectsPaginatedRulesAgainstStaleToggles() throws Exception {
        AudioMonitorService.Rule input = json.readValue("{\"targetLabels\":\"bell, knock，door\"}", AudioMonitorService.Rule.class);
        input.sourceMode = "SIMULATION";
        input.name = "门铃";
        input.algorithmId = 1L;
        input.modelId = 2L;
        algorithm.setCategory(AlgorithmCategoryEnum.soundClassification);
        when(runtime.requireModel(2L, "sound_classification")).thenReturn(model);
        service.createRule(input);
        assertEquals("[\"bell\",\"knock\",\"door\"]", updates.get(0)[10]);
        input.targetLabels = Arrays.asList("bell", "knock");
        service.createRule(input);
        assertEquals("[\"bell\",\"knock\"]", updates.get(1)[10]);
        assertThrows(ServiceException.class, () -> service.toggleRule(ruleId, true, 2));
        assertEquals(2, updates.size());
        rule.put("enabled", 1);
        rule.put("target_labels_json", updates.get(1)[10]);
        Map<String, Object> result = service.listRules(2, 20);
        assertTrue(result.containsKey("total"));
        assertEquals(Collections.singletonList(rule), result.get("records"));
        assertEquals(true, rule.get("enabled"));
        assertEquals("[\"bell\",\"knock\"]", rule.get("targetLabels").toString());
        verify(jdbc).queryForList(contains("LIMIT ? OFFSET ?"), eq("tenant"), eq("operator"), eq("local:single"), eq(20), eq(20L));
    }

    @Test
    void invalidRulesNeverReachPersistence() {
        List<Consumer<AudioMonitorService.Rule>> invalid = Arrays.asList(
            value -> value.grantId = null, value -> value.sourceMode = "FILE", value -> value.confidence = Double.NaN,
            value -> value.confidence = 0, value -> value.confidence = 1.01, value -> value.cooldownSeconds = 0,
            value -> value.cooldownSeconds = 3601, value -> value.preSeconds = -1, value -> value.preSeconds = 31,
            value -> value.postSeconds = 0, value -> value.postSeconds = 31, value -> value.modelId = null);
        for (Consumer<AudioMonitorService.Rule> change : invalid) {
            AudioMonitorService.Rule input = input();
            change.accept(input);
            assertThrows(ServiceException.class, () -> service.createRule(input));
        }
        AudioMonitorService.Rule input = input();
        input.sourceMode = "SIMULATION";
        algorithm.setCategory(AlgorithmCategoryEnum.detect);
        assertThrows(ServiceException.class, () -> service.createRule(input));
        algorithm.setCategory(AlgorithmCategoryEnum.speechTranslation);
        assertThrows(ServiceException.class, () -> service.createRule(input));
        algorithm.setCategory(AlgorithmCategoryEnum.soundClassification);
        when(runtime.requireModel(2L, "sound_classification")).thenThrow(new ServiceException("未就绪"));
        assertThrows(ServiceException.class, () -> service.createRule(input));
        assertTrue(updates.isEmpty());
    }

    private ObjectNode alert() {
        ObjectNode alert = json.createObjectNode().put("eventId", alertId).put("detectedAt", System.currentTimeMillis())
            .put("matchedLabel", "求助").putNull("confidence").put("clipSize", 32044).put("clipDurationMs", 1000)
            .put("clipPath", "private").put("clipSha256", DigestUtils.sha256Hex(wav()));
        alert.putArray("matches").addObject().put("label", "求助").putNull("confidence");
        return alert;
    }

    private long ingestTwice(boolean multi) throws Exception {
        ReflectionTestUtils.setField(application, "tenantType", multi ? "multi" : "single");
        rule.put("scope", service.executionScope());
        ObjectNode alert = alert();
        Path clip = Paths.get("clip.wav");
        long event = events.ingest(rule, "STREAM", alert, clip);
        existing.put("tenant_id", "tenant");
        existing.put("rule_id", ruleId);
        existing.put("event_id", event);
        existing.put("event_sink", multi ? "VLS" : "LOCAL");
        assertEquals(event, events.ingest(rule, "STREAM", alert, clip));
        existing.put("tenant_id", "other");
        assertThrows(ServiceException.class, () -> events.ingest(rule, "STREAM", alert, clip));
        verify(evidence).archiveAudio(clip, ruleId, alertId, "CAM-1", 32044L, DigestUtils.sha256Hex(wav()));
        assertEquals(1, updates.size());
        assertFalse(updates.get(0)[16].toString().contains("private"));
        return event;
    }

    @Test
    void localEventIsAudioOnlyAndIdempotent() throws Exception {
        long event = ingestTwice(false);
        ArgumentCaptor<ActiveSafetyEventReport> report = ArgumentCaptor.forClass(ActiveSafetyEventReport.class);
        verify(local).create(eq("tenant"), eq(event), report.capture());
        ActiveSafetyEventReport saved = report.getValue();
        assertEquals("wav-1", saved.getMediaId());
        assertTrue(saved.getImageMediaIds().isEmpty() && saved.getVideoMediaIds().isEmpty());
        assertEquals(Collections.singletonList("wav-1"), saved.getAudioMediaIds());
        JsonNode payload = json.readTree(saved.getMqttPayloadJson());
        assertEquals("AUDIO_MONITOR", payload.path("source").asText());
        assertEquals(alertId, payload.path("audio_monitor_event_id").asText());
        verifyNoInteractions(outbox, formal);
    }

    @Test
    void multiTenantEventPersistsAndQueuesOnlyAudioOnce() throws Exception {
        when(formal.createEvent(any())).thenReturn(true);
        when(outbox.insert(any(EventReportOutbox.class))).thenReturn(1);
        long id = ingestTwice(true);
        ArgumentCaptor<EventManagement> saved = ArgumentCaptor.forClass(EventManagement.class);
        verify(formal).createEvent(saved.capture());
        assertEquals(Long.valueOf(id), saved.getValue().getId());
        assertEquals("tenant", saved.getValue().getTenantId());
        assertNull(saved.getValue().getReportImg());
        assertEquals(Integer.valueOf(0), saved.getValue().getIsReport());
        ArgumentCaptor<EventReportOutbox> task = ArgumentCaptor.forClass(EventReportOutbox.class);
        verify(outbox).insert(task.capture());
        JsonNode payload = json.readTree(task.getValue().getPayloadJson());
        assertEquals("vls-media://wav-1", payload.path("audio").path(0).asText());
        assertEquals("[]", payload.path("pics").toString());
        assertEquals("[]", payload.path("video").toString());
        verifyNoInteractions(local);
    }

    @Test
    void simulationPreviewsClipWithoutImplicitEvent() throws Exception {
        Path root = testRoot();
        when(runtime.workDir()).thenReturn(root);
        when(runtime.runFileInference(eq(model), eq("speech_wakeup"), any(), isNull(), anyList(), eq(0.5), any(), eq(5), eq(5)))
            .thenAnswer(call -> {
                Files.write((Path) call.getArgument(6), wav());
                return alert().put("triggered", true).put("durationMs", 1000);
            });
        MockMultipartFile input = new MockMultipartFile("file", "input.wav", "audio/wav", wav());
        Map<String, Object> preview = service.simulateTrigger(ruleId, input, false);
        assertArrayEquals(wav(), Base64.getDecoder().decode((String) preview.get("audioBase64")));
        assertNull(preview.get("eventId"));
        verifyNoInteractions(local, evidence);
        assertNotNull(service.simulateTrigger(ruleId, input, true).get("audioMonitorEventId"));
        verify(local).create(eq("tenant"), anyLong(), any());
    }

    static Path testRoot() throws Exception {
        Path root = Paths.get("").toAbsolutePath();
        while (root != null && !Files.exists(root.resolve("tools/check-database-migrations.ps1"))) root = root.getParent();
        assertNotNull(root);
        return Files.createDirectories(root.resolve("codex"));
    }

    static byte[] wav() {
        ByteBuffer pcm = ByteBuffer.allocate(32044).order(ByteOrder.LITTLE_ENDIAN);
        pcm.put("RIFF".getBytes(StandardCharsets.US_ASCII)).putInt(32036).put("WAVEfmt ".getBytes(StandardCharsets.US_ASCII))
            .putInt(16).putShort((short) 1).putShort((short) 1).putInt(16000).putInt(32000)
            .putShort((short) 2).putShort((short) 16).putInt(0x61746164).putInt(32000);
        return pcm.array();
    }

    @Test
    void validatesActualWavContentAndRejectsSpoofs() throws Exception {
        assertTrue(DeviceMediaUploadService.isAudioType("audio/x-wav"));
        for (byte[] content : Arrays.asList(wav(), "text".getBytes(StandardCharsets.US_ASCII),
                "0000ftypisom0000".getBytes(StandardCharsets.US_ASCII), Arrays.copyOf(wav(), 32))) {
            OssClient client = mock(OssClient.class);
            when(client.getObjectContent("audio.wav")).thenReturn(new ByteArrayInputStream(content));
            DeviceMediaUpload upload = new DeviceMediaUpload();
            upload.setContentType("audio/wav");
            upload.setObjectKey("audio.wav");
            upload.setSha256(DigestUtils.sha256Hex(content));
            upload.setFileSize((long) content.length);
            if (content.length == 32044) DeviceEventMediaInspector.validate(client, upload, 16L * 1024 * 1024);
            else assertThrows(ServiceException.class, () -> DeviceEventMediaInspector.validate(client, upload, 16L * 1024 * 1024));
        }
    }

    @Test
    void multiAndLocalEventQueriesAlignTenantCollation() {
        List<String> seen = new ArrayList<>();
        JdbcTemplate sqlCapture = mock(JdbcTemplate.class, call -> {
            Object[] args = call.getArguments();
            if ("queryForObject".equals(call.getMethod().getName())) {
                seen.add((String) args[0]);
                return 0L;
            }
            if ("queryForList".equals(call.getMethod().getName())) {
                seen.add((String) args[0]);
                return Collections.emptyList();
            }
            return Mockito.RETURNS_DEFAULTS.answer(call);
        });
        AudioMonitorEvents probe = new AudioMonitorEvents(sqlCapture, json, evidence, null, local, application, mock(ComputeSharedQueueService.class));
        for (String mode : Arrays.asList("multi", "single")) {
            seen.clear();
            ReflectionTestUtils.setField(application, "tenantType", mode);
            probe.page(1, 20, null, null);
            assertThrows(ServiceException.class, () -> probe.detail("2136473906410840064"));
            String table = "multi".equals(mode) ? "vls_event_management" : "oort_task_event";
            assertEquals(3, seen.size());
            for (String sql : seen) {
                assertTrue(sql.contains("JOIN " + table + " e "), sql);
                assertTrue(sql.contains("e.tenant_id COLLATE utf8mb4_general_ci=a.tenant_id"), sql);
            }
        }
    }
}
