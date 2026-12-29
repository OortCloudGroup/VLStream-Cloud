package com.ruoyi.vlstream.test.vlstream.service;

import cn.dev33.satoken.annotation.SaCheckPermission;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.vlstream.test.vlstream.controller.VideoSquareHostingController;
import com.ruoyi.vlstream.test.vlstream.pojo.entity.LlmProvider;
import com.ruoyi.vlstream.test.vlstream.service.VideoSquareHostingService.Analysis;
import com.ruoyi.vlstream.test.vlstream.service.VideoSquareHostingService.AnalysisRequest;
import com.ruoyi.vlstream.test.vlstream.service.VideoSquareHostingService.Source;
import com.ruoyi.vlstream.test.vlstream.service.VideoSquareHostingService.SpeechRequest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.redisson.api.RBucket;
import org.springframework.web.bind.annotation.RequestMapping;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.util.Arrays;
import java.util.Base64;
import java.util.Collections;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@Tag("dev")
class VideoSquareHostingServiceTest {
    private final AuthorizedVideoCatalog catalog = mock(AuthorizedVideoCatalog.class);
    private final LlmSystemProviderService providers = mock(LlmSystemProviderService.class);
    private final OpenAiVisionClient vision = mock(OpenAiVisionClient.class);
    private final OpenAiAudioClient audio = mock(OpenAiAudioClient.class);
    private final VlsAssistantActionService actions = mock(VlsAssistantActionService.class);
    private final VideoSquareHostingService service = new VideoSquareHostingService(catalog, providers, vision, audio, actions);
    private final LlmProvider provider = new LlmProvider();
    private final Source source = new Source();
    private final AnalysisRequest request = new AnalysisRequest();
    private final ObjectNode device = new ObjectMapper().createObjectNode().put("id", "ONVIF:2");
    private final ObjectNode row = device.putArray("sources").addObject()
        .put("protocol", "ONVIF").put("rowId", "3").put("state", "ONLINE").put("channel", "ch1");
    private static final String MATCH = "{\"kind\":\"MATCH\",\"text\":\"看到木门\",\"confidence\":0.98}";

    @BeforeEach
    void setup() throws Exception {
        provider.setTenantId("tenant");
        provider.setPlatformUserId("user");
        provider.setModelName("glm-5.4");
        when(providers.requireAuthorized()).thenReturn(provider);
        when(providers.requireGrant()).thenReturn(provider);
        when(vision.listAnnotationModels(provider)).thenReturn(Arrays.asList("other", "glm-5.4"));
        ObjectNode page = new ObjectMapper().createObjectNode().put("total", 1);
        page.putArray("rows").add(device);
        when(catalog.page(1)).thenReturn(page);
        source.setCatalogId("ONVIF:2");
        source.setProtocol("ONVIF");
        source.setRowId("3");
        source.setChannel("ch1");
        request.setSource(source);
        request.setQuestion("门在哪里");
        ByteArrayOutputStream image = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(20, 10, BufferedImage.TYPE_INT_RGB), "jpeg", image);
        request.setFrame(Base64.getEncoder().encodeToString(image.toByteArray()));
    }

    private Analysis analyze() {
        return service.analyze("tenant", "user", request);
    }

    private void answer(String json) {
        when(vision.analyzeVideoWindow(eq(provider), eq("glm-5.4"), anyString(), anyString(), anyList())).thenReturn(json);
    }

    @Test
    void routesRequireMenuAndAssistantProof() {
        Class<?> api = VideoSquareHostingController.class;
        assertArrayEquals(new String[]{"vls:menu:video-square"}, api.getAnnotation(SaCheckPermission.class).value());
        assertArrayEquals(new String[]{"/vls/assistant/video-square"}, api.getAnnotation(RequestMapping.class).value());
    }

    @Test
    void rejectsStaleSourcesSharedRowsAndMissingOwnersBeforeCallingVision() {
        source.setCatalogId("ONVIF:3");
        assertThrows(ServiceException.class, this::analyze);
        source.setCatalogId("ONVIF:2");
        source.setChannel("ch2");
        assertThrows(ServiceException.class, this::analyze);
        source.setChannel("ch1");
        row.put("deviceId", "another");
        assertThrows(ServiceException.class, this::analyze);
        row.remove("deviceId");
        row.put("viewerAccess", "GRANTED");
        assertThrows(ServiceException.class, this::analyze);
        row.remove("viewerAccess");
        device.put("shared", true);
        assertThrows(ServiceException.class, this::analyze);
        device.remove("shared");
        device.putObject("access").put("readOnly", true);
        assertThrows(ServiceException.class, this::analyze);
        device.remove("access");
        source.setProtocol("VLSTREAM");
        row.put("protocol", "VLSTREAM");
        assertThrows(ServiceException.class, this::analyze);
        row.put("viewerAccess", "PUBLIC");
        assertThrows(ServiceException.class, this::analyze);
        row.put("viewerAccess", "OWNER").put("state", "OFFLINE");
        assertThrows(ServiceException.class, this::analyze);
        verifyNoInteractions(vision);
    }

    @Test
    void tenantAndAccountAreRecheckedAfterCatalogLookup() {
        assertThrows(ServiceException.class, () -> service.analyze("other", "user", request));
        assertThrows(ServiceException.class, () -> service.analyze("tenant", "other", request));
        device.put("tenantId", "other");
        assertThrows(ServiceException.class, this::analyze);
        verifyNoInteractions(vision);
    }

    @Test
    void invalidImageHistoryAndNoVisionModelFailClosed() {
        String jpeg = request.getFrame();
        for (String value : new String[]{null, "data:image/jpeg;base64,abc", "https://example.org", "dGVzdA=="}) {
            request.setFrame(value);
            assertThrows(ServiceException.class, this::analyze);
        }
        request.setFrame(jpeg);
        request.setHistory(Collections.nCopies(9, "x"));
        assertThrows(ServiceException.class, this::analyze);
        verifyNoInteractions(vision);
        request.setHistory(null);
        when(vision.listAnnotationModels(provider)).thenReturn(Collections.emptyList());
        assertThrows(ServiceException.class, this::analyze);
        verify(vision, never()).analyzeVideoWindow(any(), any(), any(), any(), any());
    }

    @Test
    void questionAndRuleOnlyReturnProposalsAndNeverSynthesize() {
        request.setHistory(Arrays.asList("用户：看见水桶吗？", "助手：能看见"));
        answer("{\"kind\":\"ANSWER\",\"text\":\"右侧\"}");
        assertEquals("右侧", analyze().getText());
        verify(vision).analyzeVideoWindow(eq(provider), eq("glm-5.4"), anyString(), contains("水桶"), argThat(list -> list.size() == 1));
        answer("{\"kind\":\"RULE\",\"text\":\"有人进门\",\"change\":true}");
        assertTrue(analyze().isChange());
        verifyNoInteractions(audio, actions);
    }

    @Test
    void changesRequireTwoFramesInOrderAndDoNotSpeakForALatchedHit() {
        request.setQuestion(null);
        request.setCondition("有人进门");
        request.setChange(true);
        assertThrows(ServiceException.class, this::analyze);
        request.setPrevious(request.getFrame());
        answer(MATCH);
        assertNull(analyze().getTicket());
        verify(vision).analyzeVideoWindow(any(), any(), contains("第一张"), contains("有人进门"), argThat(list -> list.size() == 2));
        verifyNoInteractions(audio, actions);
    }

    @Test
    void unknownAndMalformedResponsesCannotTriggerAlerts() {
        for (String raw : Arrays.asList("maybe", "{}", MATCH + MATCH, MATCH.replace("0.98", "2"),
            MATCH.replace("0.98", "\"1\""), MATCH.replace("0.98", "1,\"kind\":\"CLEAR\""),
            MATCH.replace("0.98", "1,\"uncertain\":true"))) {
            assertThrows(ServiceException.class, () -> VideoSquareHostingService.parse(raw, true, "model"));
        }
        assertEquals("UNKNOWN", VideoSquareHostingService.parse(MATCH.replace("0.98", "0.42"), true, "model").getKind());
        assertThrows(ServiceException.class, () -> VideoSquareHostingService.parse(MATCH, false, "model"));
    }

    @SuppressWarnings("unchecked")
    private SpeechRequest trigger() {
        RBucket<String> bucket = mock(RBucket.class);
        AtomicReference<String> stored = new AtomicReference<>();
        when(actions.bucket(eq("video-square-speech"), anyString())).thenReturn(bucket);
        doAnswer(call -> { stored.set(call.getArgument(0)); return null; }).when(bucket).set(anyString(), eq(60L), eq(TimeUnit.SECONDS));
        when(bucket.getAndDelete()).thenAnswer(call -> stored.getAndSet(null));
        request.setQuestion(null);
        request.setCondition("有木门");
        request.setAnnounce(true);
        answer(MATCH);
        Analysis result = analyze();
        assertNotNull(result.getTicket());
        assertFalse(stored.get().contains(result.getText()));
        SpeechRequest alert = new SpeechRequest();
        alert.setTicket(result.getTicket());
        alert.setWindowNumber(2);
        alert.setText(result.getText());
        alert.setSource(source);
        return alert;
    }

    @Test
    @SuppressWarnings("unchecked")
    void alarmProofBindsConversationFrameAndConditionEvenWhenSpeechIsDisabled() {
        RBucket<String> bucket = mock(RBucket.class);
        AtomicReference<String> stored = new AtomicReference<>();
        when(actions.bucket(eq("video-square-alert"), anyString())).thenReturn(bucket);
        doAnswer(call -> { stored.set(call.getArgument(0)); return null; }).when(bucket).set(anyString(), eq(120L), eq(TimeUnit.SECONDS));
        when(bucket.get()).thenAnswer(call -> stored.get());
        request.setQuestion(null);
        request.setCondition("有木门");
        request.setConversationId(java.util.UUID.randomUUID().toString());
        answer(MATCH);
        Analysis result = analyze();
        assertNotNull(result.getAlertTicket());
        assertNull(result.getTicket());
        assertFalse(stored.get().contains(request.getFrame()));
        VideoSquareHostingService.AlertRequest hit = new VideoSquareHostingService.AlertRequest();
        hit.setTicket(result.getAlertTicket());
        hit.setConversationId(request.getConversationId());
        hit.setSource(source);
        hit.setFrame(request.getFrame());
        hit.setCondition(request.getCondition());
        hit.setText(result.getText());
        hit.setModel(result.getModel());
        hit.setConfidence(result.getConfidence());
        assertTrue(service.verifyAlert("tenant", "user", hit) > 0);
        hit.setFrame(request.getFrame() + "A");
        assertThrows(ServiceException.class, () -> service.verifyAlert("tenant", "user", hit));
        hit.setFrame(request.getFrame());
        hit.setCondition("不同条件");
        assertThrows(ServiceException.class, () -> service.verifyAlert("tenant", "user", hit));
        hit.setCondition(request.getCondition());
        hit.setConversationId(java.util.UUID.randomUUID().toString());
        assertThrows(ServiceException.class, () -> service.verifyAlert("tenant", "user", hit));
        answer(MATCH.replace("0.98", "0.25"));
        assertNull(analyze().getAlertTicket());
        verifyNoInteractions(audio);
    }

    @Test
    void oneUseSpeechRechecksSourceAndChoosesTtsNotRecognition() {
        SpeechRequest alert = trigger();
        row.put("viewerAccess", "GRANTED");
        assertThrows(ServiceException.class, () -> service.speech("tenant", "user", alert));
        row.remove("viewerAccess");
        when(vision.listModels(provider)).thenReturn(Arrays.asList("SenseVoiceSmall", "gpt-4o-mini-tts"));
        when(audio.synthesize(eq(provider), eq("gpt-4o-mini-tts"), contains("2号窗口"), eq("alloy"), eq("mp3")))
            .thenReturn(new OpenAiAudioClient.SpeechResult(new byte[]{1, 2}, "audio/mpeg", "sample.mp3"));
        assertEquals("AQI=", service.speech("tenant", "user", alert).getData());
        assertThrows(ServiceException.class, () -> service.speech("tenant", "user", alert));
        verify(catalog, times(4)).page(1);
    }

    @Test
    void ticketCannotBeUsedForArbitrarySpeech() {
        SpeechRequest alert = trigger();
        alert.setText("replacement");
        assertThrows(ServiceException.class, () -> service.speech("tenant", "user", alert));
        verifyNoInteractions(audio);
    }

    @Test
    void failedDefaultSpeechIsExplicitAndVisualHitSurvivesMissingTicketStorage() {
        SpeechRequest alert = trigger();
        when(vision.listModels(provider)).thenReturn(Collections.singletonList("SenseVoiceSmall"));
        when(audio.synthesize(any(), eq("tts-1"), any(), any(), any())).thenThrow(new ServiceException("HTTP 404"));
        ServiceException failure = assertThrows(ServiceException.class, () -> service.speech("tenant", "user", alert));
        assertTrue(failure.getMessage().contains("目录未列出"));
        when(actions.bucket(anyString(), anyString())).thenThrow(new IllegalStateException());
        assertEquals("MATCH", analyze().getKind());
    }
}
