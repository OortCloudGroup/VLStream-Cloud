package com.ruoyi.vlstream.test.vlstream.service;

import cn.dev33.satoken.stp.StpUtil;
import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.vlstream.test.vlstream.cloudai.CloudAiService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import java.time.Instant;
import java.util.Collections;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Service
@RequiredArgsConstructor
public class AssistantSceneSwitch {
    private static final String PERMISSION = "vls:menu:scene-governance";
    private static final Pattern COMMAND = Pattern.compile("(?:请|帮我)?(启用|停用)(?:智能)?编排场景\\s*(?:编号|ID)?\\s*[:：#]?\\s*([A-Za-z0-9_-]{1,80})[。！!]?");
    private final CloudAiService cloud;
    private final VlsAssistantActionService actions;
    private final VlsEventReportApplicationService mode;

    VlsAssistantService.Answer preview(String question) {
        Matcher command = COMMAND.matcher(question.trim());
        if (!command.matches()) return null;
        StpUtil.checkPermission(PERMISSION);
        String id = command.group(2);
        boolean enabled = "启用".equals(command.group(1));
        Map<String,Object> scene = cloud.scene(id);
        Number revision = (Number) scene.get("revision");
        if (revision == null) throw new ServiceException("场景版本无法核实。", 409);
        String name = VlsAssistantDataTools.display(scene.get("name"));
        String description = command.group(1) + "场景“" + name + "”（" + id + "，版本 " + revision + "）。"
            + (enabled ? "已配置的任务可在符合调度条件时使用此场景。" : "后续任务将按停用状态调度，已运行的任务需要单独停止。");
        String key = UUID.randomUUID().toString();
        actions.bucket(namespace(), key).set(id + "\n" + revision + "\n" + enabled, 10, TimeUnit.MINUTES);
        return new VlsAssistantService.Answer("请核对场景和调度影响。", Collections.singleton("智能编排场景"),
            Instant.now().toString(), Collections.singletonList("cloud_scene_switch"), "confirm_action", null, false,
            new VlsAssistantActionService.Preview("scene-" + key, description, Instant.now().plusSeconds(600).toString()));
    }

    public VlsAssistantActionService.Result confirm(String id) {
        StpUtil.checkPermission(PERMISSION);
        String ticket = actions.bucket(namespace(), id).getAndDelete();
        if (ticket == null) throw new ServiceException("此场景确认已过期或已使用。", 409);
        String[] fields = ticket.split("\n");
        boolean enabled = Boolean.parseBoolean(fields[2]);
        cloud.sceneEnabledAtRevision(fields[0], enabled, Long.valueOf(fields[1]));
        return new VlsAssistantActionService.Result("场景 " + fields[0] + (enabled ? " 已启用。" : " 已停用。"), fields[0]);
    }

    public void cancel(String id) { actions.bucket(namespace(), id).delete(); }

    private String namespace() { return mode.isMultiTenant() ? "multi-scene-switch" : "single-scene-switch"; }
}
