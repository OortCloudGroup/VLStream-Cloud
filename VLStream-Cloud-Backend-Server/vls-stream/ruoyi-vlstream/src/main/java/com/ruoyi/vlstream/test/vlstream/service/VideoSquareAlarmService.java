package com.ruoyi.vlstream.test.vlstream.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.ruoyi.common.exception.ServiceException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.ruoyi.vlstream.test.vlstream.pojo.dto.ActiveSafetyEventReport;
import com.ruoyi.vlstream.test.vlstream.pojo.entity.DeviceInfo;
import com.ruoyi.vlstream.test.vlstream.service.VideoSquareHostingService.AlertRequest;
import com.ruoyi.vlstream.test.vlstream.service.VideoSquareHostingService.Source;
import lombok.RequiredArgsConstructor;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.IOException;
import java.math.BigDecimal;
import java.util.*;

@Service
@RequiredArgsConstructor
public class VideoSquareAlarmService {
    private static final ObjectMapper JSON = new ObjectMapper();
    private final VideoSquareHostingService video;
    private final VlsAssistantHistory history;
    private final CloudAiEvidenceStore evidence;
    private final VlsEventReportApplicationService events;
    private final ActiveSafetyEventReportService local;

    @Transactional(rollbackFor = Exception.class)
    public String publish(String platform, AlertRequest input) {
        VlsAssistantHistory.Scope owner = history.scope(platform);
        Source source = input.getSource();
        String ticket = input.getTicket(), id = input.getConversationId();
        VlsAssistantHistory.checkId(ticket);
        long detected = video.verifyAlert(owner.getTenant(), platform, input);
        JsonNode camera = video.requireSource(owner.getTenant(), source);
        String prior = history.lockAlert(owner, id, source, ticket);
        if (prior != null) return prior;

        String deviceId = "VLSTREAM".equals(source.getProtocol()) ? source.getDeviceId()
            : source.getProtocol() + ":" + source.getRowId();
        if (StringUtils.isBlank(deviceId) || deviceId.length() > 40) throw new ServiceException("摄像机告警编号无效");
        DeviceInfo device = new DeviceInfo();
        device.setTenantId(owner.getTenant());
        device.setDeviceId(deviceId);
        device.setDeviceName(StringUtils.defaultIfBlank(camera.path("deviceName").asText(""), deviceId));
        device.setAddress(StringUtils.truncate(camera.path("address").asText(""), 255));
        device.setLongitude(coordinate(camera.path("longitude"), 180));
        device.setLatitude(coordinate(camera.path("latitude"), 90));

        List<String> images = new ArrayList<>();
        try {
            images.add(evidence.archiveHosting(Base64.getDecoder().decode(input.getFrame()), ticket, deviceId, false));
            if (input.getPrevious() != null) {
                images.add(evidence.archiveHosting(Base64.getDecoder().decode(input.getPrevious()), ticket, deviceId, true));
            }
        } catch (IOException | RuntimeException error) {
            throw new ServiceException("AI 托管命中，但平台未能归档抓拍，请检查事件存储", 503);
        }
        String condition = VlsAssistantHistory.safeText(input.getCondition(), 400);
        String reason = VlsAssistantHistory.safeText(input.getText(), 1000);
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("source", "VIDEO_SQUARE_HOSTING");
        data.put("cameraReference", source);
        data.put("model", input.getModel());
        data.put("condition", condition);
        data.put("reason", reason);
        data.put("confidence", input.getConfidence());
        data.put("imageMediaIds", images);
        String summary = condition + " · " + reason;
        ActiveSafetyEventReport report = ActiveSafetyEventReport.builder()
            .sourceMessageId("video-square:" + ticket).deviceEventId(ticket)
            .deviceId(deviceId).deviceName(device.getDeviceName()).address(device.getAddress())
            .longitude(device.getLongitude()).latitude(device.getLatitude())
            .eventType("AI托管告警").description(StringUtils.abbreviate(summary, 255)).eventTime(new Date(detected))
            .mediaId(images.get(0)).imageMediaIds(images).videoMediaIds(Collections.emptyList())
            .mqttPayloadJson(JSON.valueToTree(data).toString()).build();
        String eventId = events.isMultiTenant()
            ? events.persistActiveSafetyEvent(report, device).getId().toString()
            : local.report(report).getActiveSafetyEventId();
        if (StringUtils.isBlank(eventId)) throw new ServiceException("未收到平台事件编号");
        history.recordAlert(id, ticket, summary, eventId);
        return eventId;
    }

    private static BigDecimal coordinate(JsonNode node, int limit) {
        try {
            BigDecimal value = new BigDecimal(node.asText());
            return value.abs().compareTo(BigDecimal.valueOf(limit)) <= 0 ? value : null;
        } catch (NumberFormatException missing) {
            return null;
        }
    }
}
