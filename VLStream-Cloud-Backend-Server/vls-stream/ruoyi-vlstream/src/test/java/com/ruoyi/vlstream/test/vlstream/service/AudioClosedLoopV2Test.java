package com.ruoyi.vlstream.test.vlstream.service;

import cn.hutool.json.JSONArray;
import cn.hutool.json.JSONObject;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.common.helper.TenantContextHolder;
import com.ruoyi.oss.core.OssClient;
import com.ruoyi.vlstream.test.vlstream.compute.CloudTrainingWorker;
import com.ruoyi.vlstream.test.vlstream.config.VlsDeviceMediaProperties;
import com.ruoyi.vlstream.test.vlstream.mapper.EventReportOutboxMapper;
import com.ruoyi.vlstream.test.vlstream.mapper.VlsDeviceMediaUploadMapper;
import com.ruoyi.vlstream.test.vlstream.mapper.VlsEventManagementMapper;
import com.ruoyi.vlstream.test.vlstream.pojo.dto.ActiveSafetyEventReport;
import com.ruoyi.vlstream.test.vlstream.pojo.dto.ActiveSafetyEventReportResult;
import com.ruoyi.vlstream.test.vlstream.pojo.dto.DeviceMediaUploadRequest;
import com.ruoyi.vlstream.test.vlstream.pojo.dto.DeviceMediaUploadResponse;
import com.ruoyi.vlstream.test.vlstream.pojo.entity.AlgorithmModel;
import com.ruoyi.vlstream.test.vlstream.pojo.entity.DeviceInfo;
import com.ruoyi.vlstream.test.vlstream.pojo.entity.DeviceMediaUpload;
import com.ruoyi.vlstream.test.vlstream.pojo.entity.EventManagement;
import com.ruoyi.vlstream.test.vlstream.pojo.entity.EventReportOutbox;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.util.ReflectionTestUtils;

import java.io.ByteArrayInputStream;
import java.io.OutputStream;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.Collections;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@Tag("dev")
class AudioClosedLoopV2Test {
    private static final String SHA = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa";
    private final ObjectMapper json = new ObjectMapper();

    @BeforeEach
    void setTenant() {
        TenantContextHolder.setTenantId("000000");
    }

    @AfterEach
    void clearTenant() {
        TenantContextHolder.clear();
    }

    @Test
    void validationMetricsPreservesAudioScoresAndRejectsInvalidValues() throws Exception {
        Method method = CloudTrainingWorker.class.getDeclaredMethod("validationMetrics", com.fasterxml.jackson.databind.JsonNode.class);
        method.setAccessible(true);
        String raw = "{\"accuracy\":0.85,\"f1\":0.82,\"cer\":1.25,\"mel_l1\":0.42,\"val_loss\":13.4,\"map50\":1.5,\"recall\":-0.1}";
        com.fasterxml.jackson.databind.JsonNode parsed = json.readTree((String) method.invoke(null, json.readTree(raw)));
        assertEquals(0.85, parsed.get("accuracy").asDouble(), 1e-6);
        assertEquals(0.82, parsed.get("f1").asDouble(), 1e-6);
        assertEquals(1.25, parsed.get("cer").asDouble(), 1e-6);
        assertEquals(0.42, parsed.get("mel_l1").asDouble(), 1e-6);
        assertEquals(13.4, parsed.get("val_loss").asDouble(), 1e-6);
        assertFalse(parsed.has("map50"));
        assertFalse(parsed.has("recall"));
    }

    @Test
    void prepareForModelNormalizesImportedAudioJsonAndSynthesizesFallbackYaml() throws Exception {
        ModelClassFileService service = new ModelClassFileService();
        RemoteModelArtifactService artifacts = mock(RemoteModelArtifactService.class);
        ModelArtifactObjectStore store = mock(ModelArtifactObjectStore.class);
        ReflectionTestUtils.setField(service, "artifactService", artifacts);
        ReflectionTestUtils.setField(service, "objectStore", store);

        AlgorithmModel model = new AlgorithmModel();
        model.setModelName("AlarmNet");
        model.setAnnotationType("sound_classification");
        model.setModelPath("imports/id/audio/alarm.onnx");

        String sidecar = "{\"labels\":[\"alarm\",\"normal\"]}";
        byte[] bytes = sidecar.getBytes(StandardCharsets.UTF_8);
        String sidecarPath = ModelClassFileService.storagePath(model.getModelPath());
        ModelArtifactObjectStore.StoredArtifact stored = new ModelArtifactObjectStore.StoredArtifact(
            "cfg", sidecarPath, "data.yaml", bytes.length, ModelArtifactObjectStore.hash(sidecar));
        when(store.find(sidecarPath)).thenReturn(stored);
        doAnswer(inv -> {
            ((OutputStream) inv.getArgument(1)).write(bytes);
            return null;
        }).when(artifacts).stream(eq(sidecarPath), any(OutputStream.class));

        ModelClassFileService.ClassFile normalized = service.prepareForModel(model);
        assertTrue(normalized.getContent().contains("nc: 2"));
        assertTrue(normalized.getContent().contains("alarm"));
        assertTrue(normalized.getContent().contains("normal"));

        when(store.find(sidecarPath)).thenReturn(null);
        ModelClassFileService.ClassFile fallback = service.prepareForModel(model);
        assertTrue(fallback.getContent().contains("nc: 1"));
        assertTrue(fallback.getContent().contains("AlarmNet"));
        assertTrue(fallback.getContent().contains("vls_modality: audio"));
    }

    @Test
    void downloadServiceResolvesTrainedAndImportedAudioArtifacts() throws Exception {
        ModelFileDownloadService service = new ModelFileDownloadService();
        IVlsAlgorithmModelService models = mock(IVlsAlgorithmModelService.class);
        RemoteModelArtifactService artifacts = mock(RemoteModelArtifactService.class);
        ReflectionTestUtils.setField(service, "algorithmModelService", models);
        ReflectionTestUtils.setField(service, "artifactService", artifacts);

        AlgorithmModel trained = new AlgorithmModel();
        trained.setId(10L);
        trained.setTrainingId(20L);
        trained.setAnnotationType("sound_classification");
        trained.setModelFormat("onnx");
        trained.setModelPath("cloud-training/1/job/weights/best.pt");
        trained.setOnnxModelPath("cloud-training/1/job/weights/best.onnx");
        when(models.getById(10L)).thenReturn(trained);
        when(artifacts.inspect(anyString())).thenReturn(new RemoteModelArtifactService.ArtifactMetadata("best", 4L, SHA));

        service.downloadModel(10L, "pt", new MockHttpServletResponse());
        verify(artifacts).stream(eq(trained.getModelPath()), any(OutputStream.class));
        service.downloadModel(10L, "onnx", new MockHttpServletResponse());
        verify(artifacts).stream(eq(trained.getOnnxModelPath()), any(OutputStream.class));

        AlgorithmModel imported = new AlgorithmModel();
        imported.setId(11L);
        imported.setTrainingId(null);
        imported.setAnnotationType("sound_classification");
        imported.setModelFormat("onnx");
        imported.setModelPath("imports/x/audio/model.onnx");
        when(models.getById(11L)).thenReturn(imported);

        service.downloadModel(11L, "onnx", new MockHttpServletResponse());
        verify(artifacts).stream(eq(imported.getModelPath()), any(OutputStream.class));
    }

    @Test
    void deviceMediaUploadAcceptsWavAndRejectsOversizedWav() {
        DeviceMediaUploadService service = spy(new DeviceMediaUploadService());
        VlsDeviceMediaProperties props = new VlsDeviceMediaProperties();
        props.setAllowUnauthenticated(true);
        props.setUploadUrlTtlSeconds(600);
        WvpVlStreamDeviceResolver resolver = mock(WvpVlStreamDeviceResolver.class);
        VlsDeviceMediaUploadMapper mapper = mock(VlsDeviceMediaUploadMapper.class);
        OssClient oss = mock(OssClient.class);
        ReflectionTestUtils.setField(service, "properties", props);
        ReflectionTestUtils.setField(service, "wvpDeviceResolver", resolver);
        ReflectionTestUtils.setField(service, "uploadMapper", mapper);
        doReturn(oss).when(service).ossClient();
        doReturn("http://minio/put").when(service).generateUploadUrl(eq(oss), anyString(), eq("audio/wav"), eq(600));
        when(oss.getConfigKey()).thenReturn("local");
        DeviceInfo device = new DeviceInfo();
        device.setDeviceId("DEV-AUDIO-1");
        device.setTenantId("000000");
        when(resolver.resolve("DEV-AUDIO-1")).thenReturn(device);

        DeviceMediaUploadRequest req = new DeviceMediaUploadRequest();
        req.setDeviceId("DEV-AUDIO-1");
        req.setFileName("alarm.wav");
        req.setContentType("audio/wav");
        req.setFileSize(1024L);
        req.setSha256(SHA);

        DeviceMediaUploadResponse resp = service.issueUploadUrl(req);
        assertTrue(resp.getObjectKey().endsWith(".wav"));
        assertEquals("audio/wav", resp.getRequiredContentType());

        req.setFileSize(16L * 1024 * 1024 + 1);
        assertThrows(ServiceException.class, () -> service.issueUploadUrl(req));
    }

    @Test
    void mqttHandlerSkipsVisualReviewForStandaloneAudioAndPersistsAudioReference() {
        DeviceEventMqttHandler handler = new DeviceEventMqttHandler();
        DeviceMediaUploadService media = mock(DeviceMediaUploadService.class);
        VlsDeviceMediaProperties props = new VlsDeviceMediaProperties();
        ActiveSafetyEventReportService sink = mock(ActiveSafetyEventReportService.class);
        WvpVlStreamDeviceResolver resolver = mock(WvpVlStreamDeviceResolver.class);
        VlsEventReportApplicationService app = mock(VlsEventReportApplicationService.class);
        LlmReviewTaskService review = mock(LlmReviewTaskService.class);
        ReflectionTestUtils.setField(handler, "mediaUploadService", media);
        ReflectionTestUtils.setField(handler, "deviceMediaProperties", props);
        ReflectionTestUtils.setField(handler, "activeSafetyEventReportService", sink);
        ReflectionTestUtils.setField(handler, "wvpDeviceResolver", resolver);
        ReflectionTestUtils.setField(handler, "eventReportApplicationService", app);
        ReflectionTestUtils.setField(handler, "llmReviewTaskService", review);

        DeviceInfo device = new DeviceInfo();
        device.setDeviceId("DEV-1");
        device.setTenantId("000000");
        when(app.isMultiTenant()).thenReturn(false);
        when(resolver.resolve("DEV-1")).thenReturn(device);
        DeviceMediaUpload wav = new DeviceMediaUpload();
        wav.setContentType("audio/wav");
        wav.setMediaId("m-wav");
        when(media.validateAndBind("m-wav", "DEV-1", "events/1.wav", SHA, "msg-1")).thenReturn(wav);
        when(sink.report(any())).thenReturn(ActiveSafetyEventReportResult.builder().activeSafetyEventId("9").mediaId("m-wav").build());

        JSONObject env = new JSONObject()
            .set("messageId", "msg-1")
            .set("deviceId", "DEV-1")
            .set("subBizType", "struct")
            .set("payload", new JSONObject()
                .set("eventId", "evt-1")
                .set("eventType", "alarm")
                .set("media", new JSONArray().put(new JSONObject()
                    .set("mediaId", "m-wav").set("objectKey", "events/1.wav").set("sha256", SHA))));

        JSONObject reply = handler.handle(env);
        assertEquals(200, reply.getJSONObject("payload").getInt("code"));
        verify(review, never()).enqueueIfRequired(any(), any(), any(), anyString(), anyString(), anyString(), any());
        ArgumentCaptor<ActiveSafetyEventReport> captor = ArgumentCaptor.forClass(ActiveSafetyEventReport.class);
        verify(sink).report(captor.capture());
        assertEquals(Collections.singletonList("m-wav"), captor.getValue().getAudioMediaIds());
        assertTrue(captor.getValue().getImageMediaIds().isEmpty());
    }

    @Test
    void multiTenantOutboxPayloadIncludesAudioMediaReferences() {
        IVlsEventManagementService eventService = mock(IVlsEventManagementService.class);
        VlsEventManagementMapper eventMapper = mock(VlsEventManagementMapper.class);
        EventReportOutboxMapper outboxMapper = mock(EventReportOutboxMapper.class);
        VlsEventReportApplicationService app = new VlsEventReportApplicationService(
            eventService, eventMapper, outboxMapper, null);
        ReflectionTestUtils.setField(app, "tenantType", "multi");
        when(eventService.createEvent(any(EventManagement.class))).thenAnswer(inv -> {
            EventManagement e = inv.getArgument(0);
            e.setId(77L);
            return true;
        });
        when(outboxMapper.insert(any(EventReportOutbox.class))).thenReturn(1);

        DeviceInfo device = new DeviceInfo();
        device.setDeviceId("DEV-1");
        device.setTenantId("000000");
        ActiveSafetyEventReport report = ActiveSafetyEventReport.builder()
            .sourceMessageId("msg-1").deviceEventId("evt-1").deviceId("DEV-1").mediaId("m-wav")
            .imageMediaIds(Collections.emptyList()).videoMediaIds(Collections.emptyList())
            .audioMediaIds(Collections.singletonList("m-wav")).description("sound alarm").eventType("alarm").build();

        app.persistActiveSafetyEvent(report, device);
        ArgumentCaptor<EventReportOutbox> captor = ArgumentCaptor.forClass(EventReportOutbox.class);
        verify(outboxMapper).insert(captor.capture());
        JSONObject payload = new JSONObject(captor.getValue().getPayloadJson());
        assertEquals("vls-media://m-wav", payload.getJSONArray("audio").getStr(0));
    }

    @Test
    void progressCountQueriesIncludeAudioSamplesSafely() throws Exception {
        String countActive = String.join(" ",
            com.ruoyi.vlstream.test.vlstream.mapper.VlsAnnotationImageMapper.class
                .getMethod("countActiveImages", Long.class)
                .getAnnotation(org.apache.ibatis.annotations.Select.class).value());
        String countAnnotated = String.join(" ",
            com.ruoyi.vlstream.test.vlstream.mapper.VlsAnnotationInstanceMapper.class
                .getMethod("countDistinctAnnotatedImages", Long.class)
                .getAnnotation(org.apache.ibatis.annotations.Select.class).value());
        assertTrue(countActive.contains("media_type IN ('image', 'audio')"));
        assertTrue(countActive.contains("COALESCE(quality_status, '') != 'excluded'"));
        assertTrue(countAnnotated.contains("i.media_type IN ('image', 'audio')"));
        assertTrue(countAnnotated.contains("COALESCE(i.quality_status, '') != 'excluded'"));
    }
}
