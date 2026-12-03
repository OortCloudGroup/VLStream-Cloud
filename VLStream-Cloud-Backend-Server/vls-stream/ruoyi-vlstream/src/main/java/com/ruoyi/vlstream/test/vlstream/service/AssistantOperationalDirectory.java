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
        return "当前登录账号 " + show(user.getUsername()) + "，用户编号 " + user.getUserId() + "，租户编号 "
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
        VlsAssistantDataTools.allow(scope, "all", "pending", "confirmed", "rejected");
        String status = "all".equals(scope) ? null : scope.toUpperCase(java.util.Locale.ROOT);
        IPage<LlmReviewTask> page = reviews.page(1, VlsAssistantDataTools.LIST_LIMIT, status, null);
        String tenant = CloudAiService.tenant();
        List<String> lines = new ArrayList<>();
        for (LlmReviewTask task : page.getRecords()) {
            if (!tenant.equals(task.getTenantId())) throw new ServiceException("复核任务租户不一致。", 403);
            lines.add(show(task.getId()) + "　" + show(task.getReviewStatus()));
        }
        return listing("当前租户" + (status == null ? "" : "（" + status + "）") + "视觉复核任务", page.getTotal(), lines);
    }

    private static String listing(String title, long total, List<String> rows) {
        String text = title + "共 " + total + " 项。";
        if (rows.isEmpty()) return text;
        List<String> shown = rows.subList(0, Math.min(rows.size(), VlsAssistantDataTools.LIST_LIMIT));
        return text + "\n本次列出 " + shown.size() + " 项\n" + String.join("\n", shown);
    }

    private static String show(Object value) { return VlsAssistantDataTools.display(value); }
}
