package com.ruoyi.vlstream.test.vlstream.service;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.vlstream.test.vlstream.cloudai.CloudAiService;
import com.ruoyi.vlstream.test.vlstream.mapper.VlsEventManagementMapper;
import com.ruoyi.vlstream.test.vlstream.pojo.entity.EventManagement;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

@Service
@RequiredArgsConstructor
public class AssistantEventQuery {
    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss").withZone(ZONE);
    private final VlsEventReportApplicationService mode;
    private final VlsEventManagementMapper events;
    private final VlsAssistantLocalEvents localEvents;
    private final AssistantDeviceDirectory devices;

    public String answer(String scope, boolean list) {
        LocalDate today = LocalDate.now(ZONE);
        LocalDate first = today;
        LocalDate last = today;
        String period;
        List<String> deviceIds = null;
        switch (scope) {
            case "all": first = null; period = "全部时间"; break;
            case "today": period = "今天"; break;
            case "yesterday": first = last = today.minusDays(1); period = "昨天"; break;
            case "week": first = today.minusDays(6); period = "最近七个自然日"; break;
            case "today_offline":
                period = "今天当前离线设备上报的";
                deviceIds = devices.offlineEventIds();
                break;
            default: throw new ServiceException("不支持这个事件筛选条件", 422);
        }
        String source = mode.isMultiTenant() ? "VLS 多租户事件管理" : "主动安全事件管理";
        List<String> lines = new ArrayList<>();
        List<String> ids = new ArrayList<>();
        long total;
        if (deviceIds != null && deviceIds.isEmpty()) {
            total = 0;
        } else if (mode.isMultiTenant()) {
            QueryWrapper<EventManagement> query = new QueryWrapper<EventManagement>()
                .eq("tenant_id", CloudAiService.tenant()).eq("is_deleted", 0)
                .apply(VlsEventManagementMapper.EXCLUDE_REJECTED_REVIEWS);
            if (first != null) {
                query.ge("report_time", first + " 00:00:00").lt("report_time", last.plusDays(1) + " 00:00:00");
            }
            if (deviceIds != null) query.in("report_device", deviceIds);
            if (list) {
                query.select("id", "event_type", "report_device", "report_time").orderByDesc("report_time", "id");
                Page<EventManagement> page = events.selectPage(new Page<>(1, VlsAssistantDataTools.LIST_LIMIT), query);
                total = page.getTotal();
                for (EventManagement event : page.getRecords()) {
                    String time = event.getReportTime() == null ? null : TIME.format(event.getReportTime().toInstant());
                    ids.add(event.getId() == null ? null : event.getId().toString());
                    lines.add(row(ids.size(), event.getId(), event.getEventType(), event.getReportDevice(), time));
                }
            } else {
                total = events.selectCount(query);
            }
        } else {
            Map<String, Object> page = localEvents.page(first, last, deviceIds, list ? VlsAssistantDataTools.LIST_LIMIT : 1);
            total = ((Number) page.get("count")).longValue();
            if (list) {
                for (Object object : (List<?>) page.get("list")) {
                    Map<?, ?> item = (Map<?, ?>) object;
                    ids.add(item.get("id") == null ? null : item.get("id").toString());
                    lines.add(row(ids.size(), item.get("id"), item.get("name"), item.get("device_id"), item.get("created_at")));
                }
            }
        }
        if (list) VlsAssistantMemory.capture("event_list", ids);
        String summary = period + "共 " + total + " 条正式事件。";
        if (!lines.isEmpty()) summary += "\n列出最近 " + lines.size() + " 条\n" + String.join("\n", lines);
        return summary + "\n来源：" + source + (deviceIds == null ? "" : "、WVP 当前设备目录");
    }

    private static String row(int ordinal, Object id, Object type, Object device, Object time) {
        return ordinal + ". " + VlsAssistantDataTools.display(id) + " · " + VlsAssistantDataTools.display(time) + " · " + VlsAssistantDataTools.display(type)
            + " · 上报设备 " + VlsAssistantDataTools.display(device);
    }
}
