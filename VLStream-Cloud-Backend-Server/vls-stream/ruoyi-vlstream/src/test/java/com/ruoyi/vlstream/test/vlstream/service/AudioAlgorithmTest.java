package com.ruoyi.vlstream.test.vlstream.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.vlstream.test.vlstream.pojo.entity.*;
import com.ruoyi.vlstream.test.vlstream.enums.*;
import org.junit.jupiter.api.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import com.ruoyi.vlstream.test.vlstream.controller.VlsAlgorithmController;
import com.ruoyi.vlstream.test.vlstream.mapper.*;
import com.ruoyi.vlstream.test.vlstream.data.SampleMediaInspector;
import com.ruoyi.common.helper.TenantContextHolder;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.util.ReflectionTestUtils;

@Tag("dev")
class AudioAlgorithmTest {
    private final IVlsAlgorithmService algorithms = mock(IVlsAlgorithmService.class);
    private final SharedAlgorithmCatalog shared = mock(SharedAlgorithmCatalog.class);
    private final LlmReviewManagementService management = mock(LlmReviewManagementService.class);
    private final LlmSystemProviderService system = mock(LlmSystemProviderService.class);
    private final OpenAiAudioClient client = mock(OpenAiAudioClient.class);
    private final AudioAlgorithmTestService service = new AudioAlgorithmTestService(algorithms, shared, management, system, null, client, new SampleMediaInspector(), null);
    private final AudioAlgorithmTestService.TestRequest request = new AudioAlgorithmTestService.TestRequest();
    private final Algorithm algorithm = new Algorithm();
    private final LlmProvider provider = new LlmProvider();

    @BeforeEach void init() {
        algorithm.setCategory(AlgorithmCategoryEnum.speechWakeup);
        when(shared.visible(1L)).thenReturn(algorithm);
        provider.setEnabled(true);
        provider.setApiKeyCiphertext("encrypted");
        provider.setModelName("whisper-1");
        when(management.getProvider(2L)).thenReturn(provider);
        request.setProviderId(2L);
        request.setFile(new MockMultipartFile("file", "clip.mp3", null, new byte[]{-1, -5, -112, 0}));
        when(client.transcribe(eq(provider), anyString(), any(), eq("clip.mp3"), eq("audio/mpeg"), isNull(), isNull())).thenReturn("Hey, VL Stream!");
    }

    @AfterEach void cleanup() { TenantContextHolder.clear(); }

    @Test void matchesNormalizedWakeWordsOnly() {
        request.setWakeWord("Hey VLStream，其他");
        assertEquals(Collections.singletonList("Hey VLStream"), service.runTest(1L, request).get("matchedWords"));
        request.setWakeWord("未出现");
        assertEquals(false, service.runTest(1L, request).get("triggered"));
        request.setWakeWord("，, !");
        assertThrows(ServiceException.class, () -> service.runTest(1L, request));
    }

    @Test void translationUsesEnglishWhisperOnlyForDirectTranslation() {
        algorithm.setCategory(AlgorithmCategoryEnum.speechTranslation);
        request.setTargetLanguage("en-US");
        when(client.translateAudio(eq(provider), anyString(), any(), anyString(), anyString(), isNull())).thenReturn("hello");
        assertEquals("hello", service.runTest(1L, request).get("translatedText"));
        request.setTargetLanguage(null);
        when(client.translateText(provider, "whisper-1", "Hey, VL Stream!", "zh-CN")).thenReturn("你好");
        assertEquals("你好", service.runTest(1L, request).get("translatedText"));
        algorithm.setCategory(AlgorithmCategoryEnum.speechRecognition);
        assertEquals("Hey, VL Stream!", service.runTest(1L, request).get("transcript"));
    }

    @Test void synthesisAndAudioChatDoNotInventPredictions() {
        algorithm.setCategory(AlgorithmCategoryEnum.speechSynthesis);
        request.setText("hello");
        when(client.synthesize(provider, "whisper-1", "hello", "alloy", "mp3"))
            .thenReturn(new OpenAiAudioClient.SpeechResult(new byte[]{1}, "audio/mpeg", "speech.mp3"));
        assertEquals("AQ==", service.runTest(1L, request).get("audioBase64"));
        algorithm.setCategory(AlgorithmCategoryEnum.soundClassification);
        when(client.analyzeAudioChat(eq(provider), anyString(), anyString(), anyString(), any(), eq("mp3")))
            .thenReturn("{\"labels\":[\"rain\"],\"summary\":\"rain\"}", "无法判断");
        assertEquals("rain", service.runTest(1L, request).get("summary"));
        algorithm.setCategory(AlgorithmCategoryEnum.voiceprintRecognition);
        Map<String, Object> result = service.runTest(1L, request);
        assertEquals("无法判断", result.get("rawText"));
        assertEquals(Collections.emptyList(), result.get("predictions"));
        assertFalse(result.containsKey("confidence"));
    }

    @Test void rejectsVisionAndUnauthorizedSystemProvider() {
        algorithm.setCategory(AlgorithmCategoryEnum.detect);
        assertThrows(ServiceException.class, () -> service.runTest(1L, request));
        verifyNoInteractions(management);
        algorithm.setCategory(AlgorithmCategoryEnum.speechRecognition);
        when(system.isSystemProvider(provider)).thenReturn(true);
        assertThrows(ServiceException.class, () -> service.runTest(1L, request));
        verify(system).isAuthorized(provider);
        verifyNoInteractions(client);
    }

    @Test void httpMultipartAndStructuredErrorsDoNotExposeKeys() throws Exception {
        com.sun.net.httpserver.HttpServer server = com.sun.net.httpserver.HttpServer.create(new java.net.InetSocketAddress("127.0.0.1", 0), 0);
        LlmApiKeyCipher cipher = mock(LlmApiKeyCipher.class);
        when(cipher.decrypt("encrypted")).thenReturn("test-secret");
        OpenAiAudioClient http = new OpenAiAudioClient(cipher);
        provider.setBaseUrl("http://127.0.0.1:" + server.getAddress().getPort() + "/v1/chat/completions");
        server.createContext("/v1/audio/transcriptions", exchange -> {
            String body = org.springframework.util.StreamUtils.copyToString(exchange.getRequestBody(), java.nio.charset.StandardCharsets.UTF_8);
            boolean valid = "Bearer test-secret".equals(exchange.getRequestHeaders().getFirst("Authorization"))
                && body.contains("name=\"model\"") && body.contains("whisper-1") && body.contains("提示") && body.contains("clip.mp3");
            byte[] reply = "{\"text\":\"hello\"}".getBytes();
            exchange.sendResponseHeaders(valid ? 200 : 400, reply.length);
            exchange.getResponseBody().write(reply);
            exchange.close();
        });
        server.createContext("/v1/chat/completions", exchange -> {
            org.springframework.util.StreamUtils.copyToByteArray(exchange.getRequestBody());
            byte[] reply = "{\"error\":{\"message\":\"test-secret\"}}".getBytes();
            exchange.sendResponseHeaders(422, reply.length);
            exchange.getResponseBody().write(reply);
            exchange.close();
        });
        server.start();
        try {
            assertEquals("hello", http.transcribe(provider, "whisper-1", request.getFile().getBytes(), "clip.mp3", "audio/mpeg", "zh", "提示"));
            ServiceException failure = assertThrows(ServiceException.class, () -> http.translateText(provider, "model", "hello", "zh"));
            assertTrue(failure.getMessage().contains("422"));
            assertFalse(failure.getMessage().contains("test-secret"));
        } finally {
            server.stop(0);
        }
    }

    @Test void rootsAreNormalizedAndNonHttpIsRejected() {
        for (String path : Arrays.asList("/chat/completions", "/audio/transcriptions", "/audio/translations", "/Audio/Speech"))
            assertEquals("https://relay/v1", OpenAiAudioClient.normalizeApiRoot(" https://relay/v1" + path + "// "));
        assertThrows(ServiceException.class, () -> OpenAiAudioClient.normalizeApiRoot("file:///tmp"));
    }

    @Test void reviewAndDeploymentStopBeforeWriting() {
        VlsAlgorithmMapper mapper = mock(VlsAlgorithmMapper.class);
        when(mapper.selectOne(any())).thenReturn(algorithm);
        AlgorithmLlmReviewConfig config = new AlgorithmLlmReviewConfig();
        config.setEnabled(true);
        LlmReviewManagementService reviews = new LlmReviewManagementService(null, null, mapper, null, system);
        assertThrows(ServiceException.class, () -> reviews.saveAlgorithmConfig(1L, config));
        when(algorithms.deployAlgorithmToDevices(1L, Collections.singletonList(1L))).thenReturn(true);
        assertTrue(new VlsAlgorithmController(algorithms, null)
            .deployAlgorithmToDevices(1L, Collections.singletonList(1L)).isSuccess());
        verify(algorithms).deployAlgorithmToDevices(1L, Collections.singletonList(1L));
    }

    @Test void modalityFilterAppliedBeforePaginationInBothModes() {
        VlsAlgorithmMapper mapper = mock(VlsAlgorithmMapper.class);
        VlsAlgorithmRepositoryMapper repos = mock(VlsAlgorithmRepositoryMapper.class);
        AlgorithmRepository repo = new AlgorithmRepository();
        repo.setId(5L);
        repo.setStatus(1);
        when(repos.selectList(any())).thenReturn(Collections.singletonList(repo));
        AlgorithmCatalogService catalog = new AlgorithmCatalogService(repos, mapper, null, new ObjectMapper());
        assertThrows(ServiceException.class, () -> catalog.algorithmPage(null, null, null, "invalid", 1, 10));
        assertEquals(0L, catalog.algorithmPage(null, null, "detect", "audio", 1, 10).getTotal());
        assertEquals(0L, catalog.algorithmPage(null, null, "unknown", "vision", 1, 10).getTotal());
        verifyNoInteractions(mapper);
        com.baomidou.mybatisplus.core.metadata.TableInfoHelper.initTableInfo(new org.apache.ibatis.builder.MapperBuilderAssistant(
            new com.baomidou.mybatisplus.core.MybatisConfiguration(), ""), Algorithm.class);
        when(mapper.selectPage(any(Page.class), any())).thenAnswer(call -> {
            com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<Algorithm> wrapper = call.getArgument(1);
            assertTrue(wrapper.getSqlSegment().contains(" IN "));
            assertTrue(wrapper.getParamNameValuePairs().values().containsAll(AlgorithmCategoryEnum.codesByModality("audio")));
            return call.getArgument(0);
        });
        catalog.algorithmPage(null, null, null, " Audio ", 1, 10);
        TenantContextHolder.setTenantId("tenant");
        ReflectionTestUtils.setField(catalog, "shared", new SharedAlgorithmCatalog(mapper, repos, "multi"));
        when(mapper.selectSharedCatalogPage(any(), eq("tenant"), any(), isNull(), any(), eq(AlgorithmCategoryEnum.codesByModality("vision"))))
            .thenAnswer(call -> call.getArgument(0));
        catalog.algorithmPage(null, null, null, "vision", 1, 10);
        when(mapper.selectSharedCatalogPage(any(), eq("tenant"), any(), isNull(), eq("speechWakeup"))).thenAnswer(call -> call.getArgument(0));
        catalog.algorithmPage(null, null, "speechWakeup", "audio", 1, 10);
        assertEquals(0L, catalog.algorithmPage(null, null, "speechWakeup", "vision", 1, 10).getTotal());
    }
}
