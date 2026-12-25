package com.ruoyi.vlstream.test.vlstream.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.vlstream.test.vlstream.pojo.dto.ActiveSafetyEventReport;
import com.ruoyi.vlstream.test.vlstream.pojo.dto.ActiveSafetyEventReportResult;
import com.ruoyi.vlstream.test.vlstream.pojo.entity.EventManagement;
import com.ruoyi.vlstream.test.vlstream.service.VideoSquareHostingService.AlertRequest;
import com.ruoyi.vlstream.test.vlstream.service.VideoSquareHostingService.Source;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.io.IOException;
import java.util.Arrays;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@Tag("dev")
class VideoSquareAlarmServiceTest {
    private final VideoSquareHostingService video = mock(VideoSquareHostingService.class);
    private final VlsAssistantHistory history = mock(VlsAssistantHistory.class);
    private final CloudAiEvidenceStore evidence = mock(CloudAiEvidenceStore.class);
    private final VlsEventReportApplicationService events = mock(VlsEventReportApplicationService.class);
    private final ActiveSafetyEventReportService local = mock(ActiveSafetyEventReportService.class);
    private final VideoSquareAlarmService alarms = new VideoSquareAlarmService(video, history, evidence, events, local);
    private final AlertRequest hit = new AlertRequest();
    private final VlsAssistantHistory.Scope owner = new VlsAssistantHistory.Scope("tenant", "actor", "grants");
    private final Source source = new Source();
    private final String ticket = UUID.randomUUID().toString();

    @BeforeEach
    void setup() throws Exception {
        source.setProtocol("ONVIF");
        source.setRowId("22");
        source.setCatalogId("CUSTOM:9");
        hit.setSource(source);
        hit.setConversationId("thread");
        hit.setTicket(ticket);
        hit.setText("有人离开");
        hit.setCondition("有人离开房间");
        hit.setFrame("YWJj");
        when(history.scope("user")).thenReturn(owner);
        when(video.verifyAlert("tenant", "user", hit)).thenReturn(7000L);
        when(video.requireSource("tenant", source)).thenReturn(new ObjectMapper().createObjectNode().put("deviceName", "入口"));
        when(evidence.archiveHosting(any(), eq(ticket), anyString(), eq(false))).thenReturn("current");
        when(evidence.archiveHosting(any(), eq(ticket), anyString(), eq(true))).thenReturn("before");
    }

    @Test
    void multiUsesEventAndOutboxServiceWithActualProtocolIdentityAndTwoBoundPictures() {
        hit.setPrevious("YWJk");
        when(events.isMultiTenant()).thenReturn(true);
        EventManagement saved = new EventManagement();
        saved.setId(9007199254740993L);
        when(events.persistActiveSafetyEvent(any(), any())).thenReturn(saved);
        assertEquals("9007199254740993", alarms.publish("user", hit));
        ArgumentCaptor<ActiveSafetyEventReport> capture = ArgumentCaptor.forClass(ActiveSafetyEventReport.class);
        verify(events).persistActiveSafetyEvent(capture.capture(), argThat(d -> "tenant".equals(d.getTenantId())));
        ActiveSafetyEventReport report = capture.getValue();
        assertEquals("ONVIF:22", report.getDeviceId());
        assertEquals("video-square:" + ticket, report.getSourceMessageId());
        assertEquals(Arrays.asList("current", "before"), report.getImageMediaIds());
        assertEquals(7000L, report.getEventTime().getTime());
        assertFalse(report.getMqttPayloadJson().contains("YWJj"));
        verify(history).recordAlert(eq("thread"), eq(ticket), contains("有人离开"), eq("9007199254740993"));
        verifyNoInteractions(local);
    }

    @Test
    void singleGoesToActiveSafetyWithBusinessDeviceId() {
        source.setProtocol("VLSTREAM");
        source.setDeviceId("camera-9");
        when(local.report(any())).thenReturn(ActiveSafetyEventReportResult.builder().activeSafetyEventId("a-1").build());
        assertEquals("a-1", alarms.publish("user", hit));
        verify(local).report(argThat(r -> "camera-9".equals(r.getDeviceId()) && r.getImageMediaIds().size() == 1));
        verify(events, never()).persistActiveSafetyEvent(any(), any());
    }

    @Test
    void repeatReturnsOriginalNumberAndNeverReuploadsOrResends() {
        when(history.lockAlert(owner, "thread", source, ticket)).thenReturn("123");
        assertEquals("123", alarms.publish("user", hit));
        verifyNoInteractions(evidence, events, local);
    }

    @Test
    void lossOfAccessAndStorageFailureDoNotCreateIncompleteEvents() throws Exception {
        when(evidence.archiveHosting(any(), anyString(), anyString(), anyBoolean())).thenThrow(new IOException());
        assertThrows(ServiceException.class, () -> alarms.publish("user", hit));
        when(video.requireSource("tenant", source)).thenThrow(new ServiceException("denied"));
        assertThrows(ServiceException.class, () -> alarms.publish("user", hit));
        verifyNoInteractions(events, local);
    }
}
