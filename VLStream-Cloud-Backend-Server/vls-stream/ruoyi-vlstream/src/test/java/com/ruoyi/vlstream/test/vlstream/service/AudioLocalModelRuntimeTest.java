package com.ruoyi.vlstream.test.vlstream.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.common.helper.TenantContextHolder;
import com.ruoyi.vlstream.test.vlstream.audio.AudioLocalModelRuntime;
import com.ruoyi.vlstream.test.vlstream.audio.AudioMonitorEvents;
import com.ruoyi.vlstream.test.vlstream.audio.AudioMonitorProperties;
import com.ruoyi.vlstream.test.vlstream.audio.AudioMonitorService;
import com.ruoyi.vlstream.test.vlstream.audio.AudioMonitorWorkerManager;
import com.ruoyi.vlstream.test.vlstream.cloudai.CloudAiSources;
import com.ruoyi.vlstream.test.vlstream.compute.ComputeSharedQueueService;
import com.ruoyi.vlstream.test.vlstream.data.SampleMediaInspector;
import com.ruoyi.vlstream.test.vlstream.enums.AlgorithmCategoryEnum;
import com.ruoyi.vlstream.test.vlstream.mapper.VlsAlgorithmMapper;
import com.ruoyi.vlstream.test.vlstream.mapper.VlsAlgorithmModelMapper;
import com.ruoyi.vlstream.test.vlstream.pojo.entity.Algorithm;
import com.ruoyi.vlstream.test.vlstream.pojo.entity.AlgorithmModel;
import org.apache.commons.codec.digest.DigestUtils;
import org.apache.commons.compress.archivers.zip.ZipArchiveEntry;
import org.apache.commons.compress.archivers.zip.ZipArchiveOutputStream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.util.FileSystemUtils;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.mockito.Mockito.*;

@Tag("dev")
class AudioLocalModelRuntimeTest {
    private static final byte[] IDENTITY_ONNX = Base64.getDecoder().decode(
        "CAg6VAoZCgVpbnB1dBIGb3V0cHV0IghJZGVudGl0eRIEdGVzdFoXCgVpbnB1dBIOCgwIARIICgIIAQoCCAJiGAoGb3V0cHV0Eg4KDAgBEggKAggBCgIIAkICEA0=");
    private final AudioMonitorProperties props = new AudioMonitorProperties();
    private final ModelArtifactObjectStore store = mock(ModelArtifactObjectStore.class);
    private final VlsAlgorithmModelMapper models = mock(VlsAlgorithmModelMapper.class);
    private final IVlsAlgorithmService algorithms = mock(IVlsAlgorithmService.class);
    private final LlmReviewManagementService providers = mock(LlmReviewManagementService.class);
    private final AudioLocalModelRuntime runtime = spy(new AudioLocalModelRuntime(props, store, models));
    private final AudioAlgorithmTestService playground = new AudioAlgorithmTestService(algorithms,
        mock(SharedAlgorithmCatalog.class), providers, null, null, null, new SampleMediaInspector(), runtime);
    private final AudioAlgorithmTestService.TestRequest request = new AudioAlgorithmTestService.TestRequest();
    private final AlgorithmModel model = new AlgorithmModel();
    private final Algorithm algorithm = new Algorithm();
    private Path directory;

    @BeforeEach
    void setup() throws Exception {
        TenantContextHolder.setTenantId("tenant");
        directory = Files.createTempDirectory(AudioMonitorServiceTest.testRoot(), "audio-runtime-test-");
        props.setWorkDir(directory.toString());
        model.setId(3L);
        model.setModelName("门铃分类");
        model.setModelPath("imports/model/audio/weights.onnx");
        model.setTenantId("tenant");
        model.setAnnotationType("sound_classification");
        model.setIsDeleted(0);
        algorithm.setCategory(AlgorithmCategoryEnum.soundClassification);
        when(models.selectById(3L)).thenReturn(model);
        when(algorithms.getById(2L)).thenReturn(algorithm);
        request.setEngine("local");
        request.setModelId(3L);
        request.setFile(new MockMultipartFile("file", "clip.wav", "audio/wav", AudioMonitorServiceTest.wav()));
        request.setCandidateLabels("bell");
        archive(model.getModelPath(), IDENTITY_ONNX);
    }

    @AfterEach
    void cleanup() throws IOException {
        TenantContextHolder.clear();
        if (directory != null) FileSystemUtils.deleteRecursively(directory);
    }

    private void archive(String path, byte[] bytes) throws IOException {
        ModelArtifactObjectStore.StoredArtifact artifact = new ModelArtifactObjectStore.StoredArtifact("storage", "key",
            "file", bytes.length, DigestUtils.sha256Hex(bytes));
        when(store.find("tenant", path)).thenReturn(artifact);
        doAnswer(call -> {
            ((OutputStream) call.getArgument(1)).write(bytes);
            return null;
        }).when(store).stream(eq(artifact), any());
    }

    @Test
    void rejectsCrossTenantDeletedMismatchedUnsupportedAndMissingFiles() {
        model.setTenantId("other");
        assertThrows(ServiceException.class, () -> playground.runTest(2L, request));
        assertThrows(ServiceException.class, () -> runtime.prepareModelDir("tenant", model));
        model.setTenantId("tenant");
        model.setIsDeleted(1);
        assertThrows(ServiceException.class, () -> playground.runTest(2L, request));
        model.setIsDeleted(0);
        algorithm.setCategory(AlgorithmCategoryEnum.speechRecognition);
        assertThrows(ServiceException.class, () -> playground.runTest(2L, request));
        algorithm.setCategory(AlgorithmCategoryEnum.speechWakeup);
        assertThrows(ServiceException.class, () -> playground.runTest(2L, request));
        algorithm.setCategory(AlgorithmCategoryEnum.soundClassification);
        model.setModelPath("imports/model/audio/missing.onnx");
        assertThrows(ServiceException.class, () -> playground.runTest(2L, request));
        model.setModelPath("imports/model/audio/weights.pt");
        assertThrows(ServiceException.class, () -> playground.runTest(2L, request));
        verifyNoInteractions(providers);
    }

    @Test
    void localDispatchValidatesAudioAndDoesNotContactRelay() throws Exception {
        JsonNode result = new ObjectMapper().readTree("{\"triggered\":true,\"durationMs\":1000,\"matches\":[{\"label\":\"bell\",\"confidence\":0.9}]}");
        doReturn(result).when(runtime).runFileInference(eq(model), eq("sound_classification"), any(), isNull(),
            eq(Collections.singletonList("bell")), eq(0.5), isNull(), eq(5), eq(5));
        Map<String, Object> response = playground.runTest(2L, request);
        assertEquals("local", response.get("engine"));
        assertEquals("soundClassification", response.get("task"));
        assertEquals(model.getModelName(), response.get("modelName"));
        assertEquals(true, response.get("triggered"));
        assertEquals(result.get("matches"), response.get("predictions"));
        assertNotNull(response.get("audioMeta"));
        request.setConfidence(0.0);
        assertThrows(ServiceException.class, () -> playground.runTest(2L, request));
        request.setConfidence(0.5);
        request.setFile(new MockMultipartFile("file", "bad.wav", "audio/wav", new byte[]{1, 2}));
        assertThrows(ServiceException.class, () -> playground.runTest(2L, request));
        request.setFile(null);
        assertThrows(ServiceException.class, () -> playground.runTest(2L, request));
        verifyNoInteractions(providers);
    }

    @Test
    void canonicalAudioImportUsesOnlyCurrentTenantArtifactStorage() throws Exception {
        VlsAlgorithmMapper mapper = mock(VlsAlgorithmMapper.class);
        IVlsAlgorithmModelService saved = mock(IVlsAlgorithmModelService.class);
        SharedAlgorithmCatalog shared = new SharedAlgorithmCatalog(mapper, null, "multi");
        when(mapper.selectAudioPresetSeed(2L)).thenReturn(algorithm);
        when(saved.save(any())).thenReturn(true);
        when(store.archive(anyString(), eq("test.onnx"), any())).thenReturn(true);
        ImportedAlgorithmModelService importer = new ImportedAlgorithmModelService(mapper, saved, store, shared);
        AlgorithmModel imported = importer.importModel(2L, "sound_classification", "test", 1, "",
            new MockMultipartFile("file", "test.onnx", null, IDENTITY_ONNX), null);
        assertEquals("tenant", imported.getTenantId());
        assertEquals(Long.valueOf(2), imported.getAlgorithmId());
        assertTrue(imported.getModelPath().endsWith("/audio/test.onnx"));
        assertNull(shared.audioPresetSeed(2L, "other"));
        verify(mapper).selectAudioPresetSeed(2L);
    }

    @Test
    void rejectsTraversalSymlinkAndExcessEntries() throws Exception {
        model.setAnnotationType("speech_wakeup");
        model.setModelPath("imports/model/audio/test.zip");
        for (int scenario = 0; scenario < 3; scenario++) {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            try (ZipArchiveOutputStream output = new ZipArchiveOutputStream(bytes)) {
                for (int index = 0; index < (scenario == 2 ? 65 : 1); index++) {
                    ZipArchiveEntry entry = new ZipArchiveEntry(scenario == 0 ? "../escaped" : "file" + index);
                    if (scenario == 1) entry.setUnixMode(0120777);
                    output.putArchiveEntry(entry);
                    output.write(1);
                    output.closeArchiveEntry();
                }
            }
            archive(model.getModelPath(), bytes.toByteArray());
            assertThrows(IOException.class, () -> runtime.prepareModelDir("tenant", model));
            assertFalse(Files.exists(directory.resolve("models/escaped")));
        }
    }

    private void configurePython() throws Exception {
        Path venv = AudioMonitorServiceTest.testRoot().resolve("audio-monitor-venv/Scripts/python.exe");
        String configured = System.getenv("VLSTREAM_AUDIO_PYTHON");
        assumeTrue(configured != null || Files.isRegularFile(venv));
        props.setPython(configured == null ? venv.toString() : configured);
    }

    @Test
    void silentVideoStopsWorkerAndReleasesGrantWithoutSchedulingAnotherAttempt() throws Exception {
        configurePython();
        ObjectMapper json = new ObjectMapper();
        Path video = Files.write(directory.resolve("silent.png"), Base64.getDecoder().decode(
            "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+jRuoAAAAASUVORK5CYII="));
        CloudAiSources sources = mock(CloudAiSources.class);
        when(sources.resolve("grant", "tenant", "owner", "rule")).thenReturn(json.createObjectNode().put("url", video.toString()));
        Map<String, Object> rule = new HashMap<>();
        rule.put("id", "rule");
        rule.put("tenant_id", "tenant");
        rule.put("actor_id", "owner");
        rule.put("grant_id", "grant");
        rule.put("scope", "local:single");
        rule.put("revision", 1);
        rule.put("model_id", model.getId());
        rule.put("task_type", model.getAnnotationType());
        rule.put("confidence", 0.5);
        rule.put("pre_seconds", 0);
        rule.put("post_seconds", 1);
        rule.put("cooldown_seconds", 30);
        AtomicReference<String> state = new AtomicReference<>();
        JdbcTemplate jdbc = mock(JdbcTemplate.class, call -> {
            if ("queryForList".equals(call.getMethod().getName())) {
                String sql = call.getArgument(0).toString();
                assertTrue(sql.contains("runtime_state NOT IN ('NO_AUDIO_TRACK','PAUSED_OFFLINE')"));
                assertEquals("local:single", call.getArgument(1));
                return ("NO_AUDIO_TRACK".equals(state.get()) || "PAUSED_OFFLINE".equals(state.get()))
                    ? Collections.emptyList() : Collections.singletonList(rule);
            }
            if ("update".equals(call.getMethod().getName())) {
                assertEquals("tenant", TenantContextHolder.getTenantId());
                assertFalse(call.getArgument(2).toString().contains(video.toString()));
                state.set(call.getArgument(1));
                return 1;
            }
            return Mockito.RETURNS_DEFAULTS.answer(call);
        });
        AudioMonitorEvents events = mock(AudioMonitorEvents.class);
        AudioMonitorService service = new AudioMonitorService(jdbc, json, mock(ComputeSharedQueueService.class),
            mock(VlsEventReportApplicationService.class), null, sources, runtime, null, events, mock(com.ruoyi.vlstream.test.vlstream.cloudai.CloudDeviceService.class));
        AudioMonitorWorkerManager manager = new AudioMonitorWorkerManager(props, service, runtime, events, sources, jdbc, json);
        try {
            manager.reconcile();
            verify(sources, timeout(15000)).release("grant", "tenant", "owner", "rule");
            assertEquals("NO_AUDIO_TRACK", state.get());
            manager.reconcile();
        } finally {
            manager.shutdown();
        }
        verify(sources).resolve("grant", "tenant", "owner", "rule");
        verifyNoInteractions(events);
        try (Stream<Path> files = Files.list(directory)) {
            assertFalse(files.anyMatch(file -> file.getFileName().toString().startsWith("stream-")));
        }
    }

    @Test
    void packagedWorkerProbesAndClassifiesPcmWithStoredLabels() throws Exception {
        configurePython();
        JsonNode probe = runtime.probe(true);
        assertTrue(probe.path("ready").asBoolean(), probe.toString());
        for (String capability : new String[]{"kws", "onnxClassifier", "streamDecode"}) {
            assertTrue(probe.path("capabilities").path(capability).asBoolean());
        }
        assertEquals(probe, runtime.probe());
        archive(ModelClassFileService.storagePath(model.getModelPath()), "labels: [noise, bell]".getBytes(StandardCharsets.UTF_8));
        Path input = Files.write(directory.resolve("input.wav"), AudioMonitorServiceTest.wav());
        Path clip = directory.resolve("clip.wav");
        JsonNode result = runtime.runFileInference(model, "sound_classification", input, null,
            Collections.singletonList("bell"), 0.5, clip, 0, 2);
        assertEquals(1, result.path("matches").size());
        assertEquals("bell", result.path("matches").path(0).path("label").asText());
        assertEquals(500, result.path("clipDurationMs").asInt());
        assertEquals(Files.size(clip), result.path("clipSize").asLong());
        assertEquals(DigestUtils.sha256Hex(Files.readAllBytes(clip)), result.path("clipSha256").asText());
        assertEquals("audio", new SampleMediaInspector().inspectFile("clip.wav", clip).getMediaType());
        assertEquals(runtime.prepareModelDir("tenant", model), runtime.prepareModelDir("tenant", model));
        verify(store, times(2)).stream(any(), any());
    }
}
