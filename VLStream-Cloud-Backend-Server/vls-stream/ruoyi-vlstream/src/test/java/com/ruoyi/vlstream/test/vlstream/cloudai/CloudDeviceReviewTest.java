/* SPDX-License-Identifier: MIT */
package com.ruoyi.vlstream.test.vlstream.cloudai;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.common.helper.TenantContextHolder;
import com.ruoyi.vlstream.test.vlstream.config.VlsLlmReviewProperties;
import com.ruoyi.vlstream.test.vlstream.mapper.LlmReviewTaskMapper;
import com.ruoyi.vlstream.test.vlstream.pojo.entity.*;
import com.ruoyi.vlstream.test.vlstream.service.*;
import org.junit.jupiter.api.*;
import org.springframework.jdbc.core.JdbcTemplate;

import java.math.BigDecimal;
import java.nio.file.Files;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@Tag("dev")
class CloudDeviceReviewTest {
    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final CloudAiService cloud = mock(CloudAiService.class);
    private final LlmReviewTaskMapper tasks = mock(LlmReviewTaskMapper.class);
    private final VlsEventReportApplicationService reporting = mock(VlsEventReportApplicationService.class);
    private final CloudAiLocalEventSink local = mock(CloudAiLocalEventSink.class);
    private final DeviceMediaUploadService media = mock(DeviceMediaUploadService.class);
    private final LlmSystemProviderService providers = mock(LlmSystemProviderService.class);
    private final LlmReviewManagementService management = mock(LlmReviewManagementService.class);
    private final OpenAiVisionClient client = mock(OpenAiVisionClient.class);
    private final VlsLlmReviewProperties properties = new VlsLlmReviewProperties();
    private final CloudAiReviewPublisher publisher = new CloudAiReviewPublisher(jdbc, reporting, local, tasks);
    private final LlmReviewTaskService review = new LlmReviewTaskService(properties, null, null, providers, tasks,
        media, client, null, management, null, publisher, reporting);
    private final CloudDeviceEvents events = new CloudDeviceEvents(jdbc, cloud, reporting, null, media, publisher, review);
    private final String id = UUID.randomUUID().toString();
    private final Map<String, Object> run = new HashMap<>(), setting = new HashMap<>(), saved = new HashMap<>();
    private final Map<String, String> evidence = new HashMap<>();
    private final ObjectNode report = new ObjectMapper().createObjectNode();
    private LlmReviewTask task;
    private String status, formalId;

    @BeforeEach void prepare() throws Exception {
        TenantContextHolder.setTenantId("t");
        properties.setEnabled(true);
        ObjectNode snapshot = new ObjectMapper().createObjectNode().put("executionScope", "env:single");
        snapshot.putArray("cameras").addObject().put("grantId", "cam").put("protocol", "GB28181")
            .put("deviceRowId", "42").put("deviceId", "raw-channel").put("name", "门口");
        snapshot.putArray("models").addObject().put("modelId", "7").put("name", "安全帽")
            .putObject("labels").put("0", "未戴安全帽");
        snapshot.putArray("rules").addObject().put("bindingId", "b").put("modelId", "7")
            .put("algorithmId", "8").put("name", "安全帽").put("cameraKey", "cam");
        when(cloud.read("snapshot")).thenReturn(snapshot);
        run.put("id", "run"); run.put("tenant_id", "t"); run.put("actor_id", "actor");
        run.put("scene_id", "scene"); run.put("planned_start", 1L); run.put("snapshot_json", "snapshot");
        report.put("id", id).put("cameraKey", "cam").put("bindingId", "b").put("modelId", "7").put("detectedAt", 2L)
            .putArray("detections").addObject().put("classId", 0).put("confidence", 0.95);
        evidence.put("original", "raw"); evidence.put("annotated", "marked");
        setting.put("review_provider_id", -1L); setting.put("review_prompt", "只看门内");
        when(jdbc.queryForMap(startsWith("SELECT review_provider_id"), eq("b"), eq("t"), eq("actor"), eq("env:single")))
            .thenReturn(setting);
        saved.put("tenant_id", "t"); saved.put("run_id", "run"); saved.put("camera_key", "cam"); saved.put("model_id", "7");
        saved.put("event_sink", "LOCAL"); saved.put("event_id", 42L); saved.put("original_media_id", "raw");
        saved.put("annotated_media_id", "marked"); saved.put("review_pending", 1); saved.put("media_state", "PENDING");
        when(jdbc.queryForMap(startsWith("SELECT * FROM vls_cloud_device_event"), eq(id), eq("t"), anyLong())).thenReturn(saved);
        when(jdbc.update(startsWith("UPDATE vls_cloud_device_event SET review_pending"), eq(id), eq("t"), anyLong()))
            .thenAnswer(call -> { saved.put("review_pending", 0); return 1; });
        when(reporting.eventSink()).thenReturn("LOCAL");
        AlgorithmLlmReviewConfig config = new AlgorithmLlmReviewConfig();
        config.setEnabled(true); config.setProviderId(80L); config.setMaxRetries(1);
        config.setPromptTemplate("注意安全帽"); config.setImageMode("FULL");
        when(management.getAlgorithmConfig(8L)).thenReturn(config);
        LlmProvider model = new LlmProvider();
        model.setId(-1L); model.setModelName("vision");
        when(providers.vision()).thenReturn(model);
        when(providers.requireVision()).thenReturn(model);
        when(media.readBoundImage(eq("raw"), eq("t"), eq("raw-channel"), eq("cloud-ai:" + id), anyInt()))
            .thenReturn(new byte[]{42});
        Map<String,Object> recording = new HashMap<>();
        recording.put("media_state", "READY"); recording.put("center", 5); recording.put("video_media_id", "clip");
        when(jdbc.queryForMap(startsWith("SELECT media_state,video_media_id"), eq(id), eq("t"), anyLong(), eq("raw"))).thenReturn(recording);
        when(media.readBoundVideo("clip", "t", "raw-channel", "cloud-ai:" + id))
            .thenReturn(new java.io.ByteArrayInputStream(new byte[]{42}));
        when(tasks.insertIgnore(any())).thenAnswer(call -> { task = call.getArgument(0); return 1; });
        when(tasks.findExistingForUpdate(eq("t"), eq("GB28181:42"), eq(id))).thenAnswer(call -> task);
        when(tasks.finishAttempt(anyLong(), eq("t"), eq("worker"), anyString(), anyInt(), any(),
            any(), any(), any(), any(), any(), any(), any())).thenAnswer(call -> {
                status = call.getArgument(3); formalId = call.getArgument(11); return 1;
            });
    }

    @AfterEach void clear() { TenantContextHolder.clear(); }

    private void claim(String decision, String confidence) {
        task.setReviewStatus("PROCESSING"); task.setLockedBy("worker");
        OpenAiVisionClient.VisionDecision result = new OpenAiVisionClient.VisionDecision();
        result.setDecision(decision); result.setConfidence(new BigDecimal(confidence));
        when(client.reviewRecording(any(), anyString(), any(java.io.InputStream.class), eq(5d), eq(true))).thenReturn(result);
        review.processClaimed(task, "worker");
    }

    @Test void motionWaitsForVideoWithoutUsingAnAttemptAndMissingClipNeedsManualReview() {
        ObjectNode snapshot = (ObjectNode) cloud.read("snapshot");
        ((ObjectNode)snapshot.path("models").get(0).path("labels")).put("0", "人员摔倒");
        events.ingest(run, report, evidence);
        assertTrue(task.getConfigSnapshotJson().contains("VIDEO"));
        Map<String,Object> data = new HashMap<>();
        data.put("media_state", "PENDING");
        when(jdbc.queryForMap(startsWith("SELECT media_state,video_media_id"), eq(id), eq("t"), anyLong(), eq("raw"))).thenReturn(data);
        claim("CONFIRMED", "0.99");
        assertEquals("RETRY", status);
        verify(tasks).finishAttempt(anyLong(), eq("t"), eq("worker"), eq("RETRY"), eq(0), any(),
            any(), any(), any(), any(), any(), any(), any());
        data.put("media_state", "FAILED");
        claim("CONFIRMED", "0.99");
        assertEquals("MANUAL_REVIEW", status);
        verifyNoInteractions(client, local);
    }

    @Test void directVisionIgnoresStaleResultsAndPublishesOnlyOncePerPositiveEpisode() throws Exception {
        CloudAiEvidenceStore store = mock(CloudAiEvidenceStore.class);
        ObjectMapper json = new ObjectMapper();
        CloudVisionEvents direct = new CloudVisionEvents(jdbc, store, publisher, reporting, json);
        ObjectNode camera = json.createObjectNode().put("deviceId", "camera").put("name","门口").put("grantId","grant");
        run.put("scope", "env:single"); run.put("revision", 3); run.put("provider_id", -1L);
        run.put("model_name","vision"); run.put("prompt","门打开");
        assertTrue(VisualCondition.prompt((String)run.get("prompt"), "无声短片", null, true).contains("保持原状不算命中"));
        OpenAiVisionClient.VisionDecision decision = new OpenAiVisionClient.VisionDecision();
        decision.setDecision("CONFIRMED"); decision.setConfidence(new BigDecimal("0.95"));
        try (VisionWindow window = new VisionWindow()) {
            direct.accept(run, "expired", camera, window, decision);
            verifyNoInteractions(store, local);
            when(jdbc.queryForList(startsWith("SELECT matched"), eq("run"), eq("t"), eq("actor"), eq("env:single"),
                eq(3), eq("lease"), anyLong()))
                .thenReturn(Collections.singletonList(Collections.singletonMap("matched", (Object)0)))
                .thenReturn(Collections.singletonList(Collections.singletonMap("matched", (Object)0)))
                .thenReturn(Collections.singletonList(Collections.singletonMap("matched", (Object)1)));
            Files.write(window.clipPath(), new byte[]{1});
            Files.write(window.imagePath(), new byte[]{2});
            Files.write(window.clipPath().resolveSibling("ready"), "1700000000000".getBytes(java.nio.charset.StandardCharsets.US_ASCII));
            when(store.archive(any(), eq("run"), anyString(), anyString(), eq("camera"), anyLong(), anyString()))
                .thenReturn("snapshot", "video");
            run.put("prompt","出现人员时告警");
            decision.setReason("画面中未出现人员");
            direct.accept(run, "lease", camera, window, decision);
            verifyNoInteractions(store, local);
            run.put("prompt","门打开");
            decision.setReason("门从关闭转为打开");
            direct.accept(run, "lease", camera, window, decision);
            direct.accept(run, "lease", camera, window, decision);
            verify(local).create(eq("t"), anyLong(), any());
            verify(local).completeEvidence(eq("t"), anyLong(), eq(Collections.singletonList("snapshot")),
                eq(Collections.singletonList("video")));
            verifyNoInteractions(client, tasks);
        }
    }

    @Test void disabledPublishesWithoutCreatingReview() {
        setting.clear();
        events.ingest(run, report, evidence);
        verify(local).create(eq("t"), anyLong(), any());
        verifyNoInteractions(tasks, client);
    }

    @Test void verifiedBindingUsesRawArchiveIdentityAndFreezesPromptBeforeVideoArrives() {
        events.ingest(run, report, evidence);
        assertEquals("PENDING", task.getReviewStatus());
        assertEquals(Long.valueOf(-1L), task.getProviderId());
        assertTrue(task.getConfigSnapshotJson().contains("只看门内"));
        assertTrue(task.getConfigSnapshotJson().contains("注意安全帽"));
        verifyNoInteractions(local);
        claim("CONFIRMED", "0.92");
        assertEquals("CONFIRMED", status); assertEquals("42", formalId);
        verify(media).readBoundVideo("clip", "t", "raw-channel", "cloud-ai:" + id);
        verify(client).reviewRecording(any(), anyString(), any(java.io.InputStream.class), eq(5d), eq(true));
        verify(client, never()).review(any(), anyString(), anyList());
        when(jdbc.queryForList(startsWith("SELECT * FROM vls_cloud_device_event"), eq(id))).thenReturn(Collections.singletonList(saved));
        setting.clear();
        report.put("mediaState", "READY"); evidence.put("video", "clip");
        events.ingest(run, report, evidence);
        verify(local).create(eq("t"), eq(42L), any());
        verify(local).completeEvidence("t", 42L, Arrays.asList("marked", "raw"), Collections.singletonList("clip"));
        verify(tasks).insertIgnore(any());
    }

    @Test void videoFirstAndManualConfirmationAreIdempotent() {
        saved.put("event_sink", "VLS"); saved.put("media_state", "READY"); saved.put("video_media_id", "clip");
        when(reporting.isMultiTenant()).thenReturn(true); when(reporting.eventSink()).thenReturn("VLS");
        report.put("mediaState", "READY"); evidence.put("video", "clip");
        events.ingest(run, report, evidence);
        claim("UNCERTAIN", "0.99");
        assertEquals("MANUAL_REVIEW", status);
        verify(reporting, never()).persistCloudAiEvent(any(), any());
        verify(reporting, never()).publishCloudAiEvidence(any(), any(), any(), any());
        when(tasks.selectById(task.getId())).thenReturn(task);
        task.setReviewStatus(status);
        review.manualDecision(task.getId(), "CONFIRMED");
        review.manualDecision(task.getId(), "CONFIRMED");
        verify(reporting).persistCloudAiEvent(any(), any());
        verify(reporting).publishCloudAiEvidence(any(), any(), eq(Arrays.asList("marked", "raw")), eq(Collections.singletonList("clip")));
        assertEquals("42", task.getFormalEventId());
    }

    @Test void rejectionDoesNotPublishEvenAfterSwitchOffAndLateEvidence() {
        events.ingest(run, report, evidence);
        claim("REJECTED", "0.95");
        assertEquals("REJECTED", status); assertNull(formalId);
        when(jdbc.queryForList(startsWith("SELECT * FROM vls_cloud_device_event"), eq(id))).thenReturn(Collections.singletonList(saved));
        setting.clear();
        report.put("mediaState", "READY"); evidence.put("video", "clip");
        events.ingest(run, report, evidence);
        verifyNoInteractions(local);
        verify(tasks).insertIgnore(any());
    }

    @Test void retriesThenRequiresHumanInsteadOfFallingBackToAnAlarm() {
        events.ingest(run, report, evidence);
        when(providers.requireVision()).thenThrow(new ServiceException("授权失效"));
        claim("CONFIRMED", "0.96");
        assertEquals("RETRY", status);
        task.setAttemptCount(1);
        claim("CONFIRMED", "0.96");
        assertEquals("MANUAL_REVIEW", status);
        verifyNoInteractions(local, client);
    }

    @Test void pausedWorkerAndWeakEvidenceRequireManualDecision() {
        properties.setEnabled(false);
        events.ingest(run, report, evidence);
        assertEquals("MANUAL_REVIEW", task.getReviewStatus());
        properties.setEnabled(true);
        claim("CONFIRMED", "0.31");
        assertEquals("MANUAL_REVIEW", status);
        verifyNoInteractions(local);
    }
}
