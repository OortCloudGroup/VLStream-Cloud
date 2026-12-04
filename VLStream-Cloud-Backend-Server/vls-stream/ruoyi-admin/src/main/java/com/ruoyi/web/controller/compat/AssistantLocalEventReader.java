package com.ruoyi.web.controller.compat;

import cn.dev33.satoken.stp.StpUtil;
import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.vlstream.test.vlstream.cloudai.CloudAiService;
import com.ruoyi.vlstream.test.vlstream.service.VlsAssistantLocalEvents;
import com.ruoyi.vlstream.test.vlstream.service.AssistantIncidentOperations;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Service
@RequiredArgsConstructor
public class AssistantLocalEventReader implements VlsAssistantLocalEvents, AssistantIncidentOperations.LocalFeedback {
    private final LocationTaskCompatService events;

    @Override
    public String detail(String id) {
        StpUtil.checkPermission("active-safety:events:list");
        Map<String, Object> query = new LinkedHashMap<>();
        query.put("id", id);
        LocationTaskResult<?> result = events.eventInfo(query,
            new LocationTaskCompatService.UserContext(StpUtil.getTokenValue(), CloudAiService.tenant(), CloudAiService.actor(), "", ""));
        if (result.getCode() != 200 || !(result.getData() instanceof Map)) throw new ServiceException("这条告警已无法查看，请重新查询列表。", 404);
        Map<?, ?> event = (Map<?, ?>) result.getData();
        if (!id.equals(event.get("id"))) throw new ServiceException("告警记录已变化，请重新查询列表。", 409);
        return java.util.stream.Stream.of("created_at", "name", "describe").map(event::get)
            .filter(java.util.Objects::nonNull).map(Object::toString).filter(v -> !v.trim().isEmpty())
            .collect(java.util.stream.Collectors.joining(" · "));
    }

    @Override
    public void feedback(String id, String classification, String status, String note) {
        StpUtil.checkPermission("active-safety:events:list");
        LocationTaskEventContracts.AlarmStatus alarm = java.util.Arrays.stream(LocationTaskEventContracts.AlarmStatus.values())
            .filter(value -> value.getLabel().equals(classification)).findFirst().orElseThrow(IllegalArgumentException::new);
        LocationTaskEventContracts.EventStatus resolution = java.util.Arrays.stream(LocationTaskEventContracts.EventStatus.values())
            .filter(value -> value.getLabel().equals(status)).findFirst().orElseThrow(IllegalArgumentException::new);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("id", id);
        body.put("status", resolution.getCode());
        body.put("mod_status", alarm.getCode());
        body.put("describe", note);
        LocationTaskCompatService.UserContext user = new LocationTaskCompatService.UserContext(
            StpUtil.getTokenValue(), CloudAiService.tenant(), CloudAiService.actor(), "", "");
        LocationTaskResult<?> result = events.activeSafetyFeedback(body, user);
        if (result.getCode() != 200) throw new ServiceException(result.getMsg(), 422);
    }

    @Override
    @SuppressWarnings("unchecked")
    public Map<String, Object> page(LocalDate firstDay, LocalDate lastDay, List<String> deviceIds, int size) {
        StpUtil.checkPermission("active-safety:events:list");
        Map<String, Object> query = new LinkedHashMap<>();
        query.put("mod_type", 2);
        query.put("page", 1);
        query.put("pagesize", size);
        if (firstDay != null) {
            query.put("start_at", firstDay + " 00:00:00");
            query.put("end_at", lastDay + " 23:59:59");
        }
        if (deviceIds != null) {
            query.put("device_filter_active", true);
            query.put("device_ids", deviceIds);
        }
        LocationTaskCompatService.UserContext user = new LocationTaskCompatService.UserContext(
            StpUtil.getTokenValue(), CloudAiService.tenant(), CloudAiService.actor(), "", "");
        LocationTaskResult<?> result = events.eventList(query, user);
        if (result.getCode() != 200 || !(result.getData() instanceof Map)) {
            throw new ServiceException("主动安全事件查询失败", 503);
        }
        return (Map<String, Object>) result.getData();
    }
}
