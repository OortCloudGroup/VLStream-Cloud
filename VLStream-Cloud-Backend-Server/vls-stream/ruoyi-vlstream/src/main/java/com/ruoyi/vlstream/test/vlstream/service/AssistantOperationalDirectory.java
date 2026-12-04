package com.ruoyi.vlstream.test.vlstream.service;

import cn.dev33.satoken.stp.StpUtil;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.ruoyi.common.core.domain.entity.SysMenu;
import com.ruoyi.common.core.domain.model.LoginUser;
import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.common.helper.LoginHelper;
import com.ruoyi.system.service.ISysMenuService;
import com.ruoyi.vlstream.test.vlstream.cloudai.CloudAiService;
import com.ruoyi.vlstream.test.vlstream.compute.ComputeMarketService;
import com.ruoyi.vlstream.test.vlstream.pojo.entity.LlmReviewTask;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class AssistantOperationalDirectory {
    public interface PlatformDefinitions {
        String list(boolean parsers);
        default String platformName() { return null; }
        default String tenantLabel(String currentTenant) { return "当前租户（未取得名称）"; }
    }
    private final ISysMenuService menus;
    private final ComputeMarketService market;
    private final CloudAiService cloud;
    private final LlmReviewTaskService reviews;
    private final PlatformDefinitions definitions;

    String definitions(boolean parsers) { return definitions.list(parsers); }

    String identity() {
        LoginUser user = LoginHelper.getLoginUser();
        if (user == null || !CloudAiService.tenant().equals(user.getTenantId()) || !CloudAiService.actor().equals(user.getUserId()))
            throw new ServiceException("登录身份与租户上下文不一致，请重新登录。", 403);
        String roles = user.getRoles() == null ? "" : user.getRoles().stream().filter(Objects::nonNull)
            .map(role -> role.getRoleName()).filter(Objects::nonNull).collect(Collectors.joining("、"));
        String name = definitions.platformName();
        if (name == null || name.trim().isEmpty()) name = user.getNickName();
        if (name == null || name.trim().isEmpty()) name = user.getUsername();
        if (name != null && name.matches("p_[a-fA-F0-9]{16,}")) name = "平台用户（未提供显示名）";
        return "当前登录用户：" + show(name) + "。所属租户：" + definitions.tenantLabel(user.getTenantId())
            + "，用户编号 " + user.getUserId() + "，租户编号 "
            + user.getTenantId() + "。" + (roles.isEmpty() ? "" : "\n角色：" + roles);
    }

    String menus() {
        List<String> pages = new ArrayList<>();
        collectMenus(menus.selectMenuTreeByUserId(CloudAiService.actor()), "", pages);
        return listing("当前账号的可见功能", pages.size(), pages);
    }

    private static void collectMenus(List<SysMenu> rows, String path, List<String> out) {
        if (rows == null) return;
        for (SysMenu row : rows) {
            if (row == null || "1".equals(row.getVisible()) || "1".equals(row.getStatus()) || "F".equals(row.getMenuType())) continue;
            String name = path + show(row.getMenuName());
            if ("C".equals(row.getMenuType())) out.add(name);
            collectMenus(row.getChildren(), name + " / ", out);
        }
    }

    String resources() {
        StpUtil.checkPermission("vls:menu:compute-market");
        List<ComputeMarketService.Resource> rows = market.list(false);
        List<String> lines = rows.stream().limit(VlsAssistantDataTools.LIST_LIMIT)
            .map(row -> "#" + show(row.getId()) + "　" + show(row.getName()) + "　" + show(row.getGpuModel()))
            .collect(Collectors.toList());
        return listing("当前算力市场可见资源", rows.size(), lines);
    }

    String cloud(String type) {
        String title;
        if ("scene".equals(type)) {
            StpUtil.checkPermissionOr("vls:menu:scene-governance", "vls:menu:algorithm-task", "vls:menu:task-status",
                "vls:menu:intelligent-analysis-request");
            title = "我的智能编排场景";
        } else if ("task".equals(type)) {
            StpUtil.checkPermission("vls:menu:algorithm-task");
            title = "我的智能编排任务配置";
        } else {
            StpUtil.checkPermissionOr("vls:menu:algorithm-task", "vls:menu:task-status");
            title = "我的智能编排运行记录";
        }
        Map<String,Object> page = cloud.page(type, 1, VlsAssistantDataTools.LIST_LIMIT, null, null, null);
        List<?> records = (List<?>) page.get("records");
        List<String> lines = new ArrayList<>();
        for (Object record : records) {
            Map<?,?> row = (Map<?,?>) record;
            String details = "run".equals(type) ? show(row.get("state")) : show(row.get("name"));
            lines.add(show(row.get("id")) + "　" + details);
        }
        return listing(title, ((Number) page.get("total")).longValue(), lines);
    }

    String reviews(String scope) {
        StpUtil.checkPermission("vls:menu:llm-review-tasks");
        VlsAssistantDataTools.allow(scope, "all", "pending", "processing", "retry", "confirmed", "rejected", "manual_review", "error");
        String status = "all".equals(scope) ? null : scope.toUpperCase(java.util.Locale.ROOT);
        String tenant = CloudAiService.tenant();
        IPage<LlmReviewTask> page = reviews.page(1, VlsAssistantDataTools.LIST_LIMIT, status, null);
        return reviewListing(page, tenant, status);
    }

    static String reviewListing(IPage<LlmReviewTask> page, String tenant, String status) {
        List<String> lines = new ArrayList<>();
        java.text.SimpleDateFormat time = new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss");
        time.setTimeZone(java.util.TimeZone.getTimeZone("Asia/Shanghai"));
        for (LlmReviewTask task : page.getRecords()) {
            if (!tenant.equals(task.getTenantId())) throw new ServiceException("复核任务租户不一致。", 403);
            String device = "";
            if (task.getEventPayloadJson() != null) {
                try {
                    com.fasterxml.jackson.databind.JsonNode payload = VlsAssistantQuery.JSON.readTree(task.getEventPayloadJson());
                    if (payload != null && payload.path("deviceName").isTextual())
                        device = org.apache.commons.lang3.StringUtils.abbreviate(payload.path("deviceName").textValue().replaceAll("[\\p{Cntrl}]", " ").trim(), 80);
                } catch (java.io.IOException ignored) { /* Historical tasks can lack a readable snapshot. */ }
            }
            lines.add((lines.size()+1) + ". " + (device.isEmpty() ? "" : device + "　") + (task.getCreateTime() == null ? "" : time.format(task.getCreateTime()) + "　") + reviewLabel(task.getReviewStatus()));
        }
        VlsAssistantMemory.capture("review_task_list", page.getRecords().stream().limit(VlsAssistantDataTools.LIST_LIMIT)
            .map(row -> row.getId() == null ? "" : row.getId().toString()).collect(Collectors.toList()));
        return listing("当前租户" + (status == null ? "" : "（" + reviewLabel(status) + "）") + "视觉复核任务", page.getTotal(), lines);
    }

    private static String reviewLabel(String status) {
        switch (status == null ? "" : status) {
            case "PENDING": return "待模型复核";
            case "PROCESSING": return "复核中";
            case "RETRY": return "等待重试";
            case "CONFIRMED": return "确认事件";
            case "REJECTED": return "确认误报";
            case "MANUAL_REVIEW": return "需要人工复核";
            case "ERROR": return "复核失败";
            default: return "状态未知";
        }
    }

    private static String listing(String title, long total, List<String> rows) {
        String text = title + "共 " + total + " 项。";
        if (rows.isEmpty()) return text;
        List<String> shown = rows.subList(0, Math.min(rows.size(), VlsAssistantDataTools.LIST_LIMIT));
        return text + "\n本次列出 " + shown.size() + " 项\n" + String.join("\n", shown);
    }

    private static String show(Object value) { return VlsAssistantDataTools.display(value); }
}
