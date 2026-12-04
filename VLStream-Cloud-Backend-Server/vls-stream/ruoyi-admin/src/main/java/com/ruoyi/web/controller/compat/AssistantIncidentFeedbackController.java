package com.ruoyi.web.controller.compat;

import cn.dev33.satoken.annotation.SaCheckLogin;
import cn.dev33.satoken.stp.StpUtil;
import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.vlstream.test.vlstream.cloudai.CloudAiService;
import com.ruoyi.vlstream.test.vlstream.service.VlsEventReportApplicationService;
import lombok.RequiredArgsConstructor;
import org.springblade.core.tool.api.R;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import javax.servlet.http.HttpServletResponse;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@SaCheckLogin
@RestController
@RequiredArgsConstructor
public class AssistantIncidentFeedbackController {
    private final LocationTaskCompatService events;
    private final VlsEventReportApplicationService mode;

    @GetMapping("/vls/assistant/incidents/{id}/feedback")
    public R<Map<String,Object>> feedback(@PathVariable String id, @RequestParam(defaultValue="1") int page,
                                           HttpServletResponse response) {
        response.setHeader("Cache-Control", "no-store");
        StpUtil.checkPermission("active-safety:events:list");
        if (mode.isMultiTenant()) throw new ServiceException("本环境不提供本地告警反馈", 403);
        if (!id.matches("[A-Za-z0-9_-]{1,128}") || page < 1 || page > Integer.MAX_VALUE / 5)
            throw new ServiceException("事件编号或页码无效", 400);
        LocationTaskCompatService.UserContext user = new LocationTaskCompatService.UserContext(
            StpUtil.getTokenValue(), CloudAiService.tenant(), CloudAiService.actor(), "", "");
        Map<String,Object> query = new LinkedHashMap<>();
        query.put("id", id);
        LocationTaskResult<?> info = events.eventInfo(query, user);
        if (info.getCode() != 200 || !(info.getData() instanceof Map)) throw new ServiceException("无法查看此告警", 404);
        Map<?,?> event = (Map<?,?>) info.getData();
        if (!id.equals(event.get("id")) || !"2".equals(String.valueOf(event.get("mod_type"))))
            throw new ServiceException("无法查看此告警", 404);
        query.clear();
        query.put("task_event_id", id);
        query.put("page", page);
        query.put("pagesize", 5);
        LocationTaskResult<?> history = events.eventBackList(query, user);
        if (history.getCode() != 200 || !(history.getData() instanceof Map)) throw new ServiceException("读取反馈记录失败", 503);
        Map<?,?> source = (Map<?,?>) history.getData();
        List<Map<String,Object>> list = new ArrayList<>();
        for (Object item : (List<?>) source.get("list")) {
            Map<?,?> row = (Map<?,?>) item;
            if (!id.equals(row.get("task_event_id"))) throw new ServiceException("反馈记录不属于此事件", 409);
            Map<String,Object> selected = new LinkedHashMap<>();
            for (String key : new String[]{"id","task_event_id","created_at","describe"}) selected.put(key, row.get(key));
            list.add(selected);
        }
        Map<String,Object> result = new LinkedHashMap<>();
        result.put("eventId", id);
        result.put("page", source.get("page"));
        result.put("count", source.get("count"));
        result.put("list", list);
        return R.data(result);
    }
}
