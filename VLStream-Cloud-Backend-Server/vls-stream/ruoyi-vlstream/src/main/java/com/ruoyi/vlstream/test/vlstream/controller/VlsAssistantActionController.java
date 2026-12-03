package com.ruoyi.vlstream.test.vlstream.controller;

import cn.dev33.satoken.annotation.SaCheckLogin;
import com.ruoyi.vlstream.test.vlstream.service.VlsAssistantActionService;
import com.ruoyi.vlstream.test.vlstream.service.AssistantIncidentOperations;
import com.ruoyi.vlstream.test.vlstream.service.AssistantSceneSwitch;
import lombok.RequiredArgsConstructor;
import org.springblade.core.tool.api.R;
import org.springframework.web.bind.annotation.*;
import javax.servlet.http.HttpServletResponse;

@SaCheckLogin
@RestController
@RequiredArgsConstructor
@RequestMapping("/vls/assistant/actions")
public class VlsAssistantActionController {
    private final VlsAssistantActionService actions;
    private final AssistantIncidentOperations incidents;
    private final AssistantSceneSwitch scenes;

    @PostMapping("/{id}/confirm")
    public R<VlsAssistantActionService.Result> confirm(@PathVariable String id, HttpServletResponse response) {
        response.setHeader("Cache-Control", "no-store");
        if (id.startsWith("workorder-")) return R.data(incidents.confirmWorkOrder(id.substring(10)));
        if (id.startsWith("scene-")) return R.data(scenes.confirm(id.substring(6)));
        return R.data(id.startsWith("review-") ? incidents.confirmReview(id.substring(7)) : actions.confirm(id));
    }

    @DeleteMapping("/{id}")
    public R<String> cancel(@PathVariable String id, HttpServletResponse response) {
        response.setHeader("Cache-Control", "no-store");
        if (id.startsWith("review-")) incidents.cancelReview(id.substring(7));
        else if (id.startsWith("workorder-")) incidents.cancelWorkOrder(id.substring(10));
        else if (id.startsWith("scene-")) scenes.cancel(id.substring(6));
        else actions.cancel(id);
        return R.data("已取消操作");
    }
}
