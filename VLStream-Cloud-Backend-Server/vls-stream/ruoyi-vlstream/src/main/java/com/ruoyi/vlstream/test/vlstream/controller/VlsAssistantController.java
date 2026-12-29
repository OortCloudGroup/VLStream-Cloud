package com.ruoyi.vlstream.test.vlstream.controller;

import cn.dev33.satoken.annotation.SaCheckLogin;
import com.ruoyi.vlstream.test.vlstream.cloudai.CloudAiService;
import com.ruoyi.vlstream.test.vlstream.service.VlsAssistantService;
import com.ruoyi.vlstream.test.vlstream.service.VlsAssistantEntryService;
import com.ruoyi.vlstream.test.vlstream.service.VlsAssistantPagePlanner;
import lombok.RequiredArgsConstructor;
import org.springblade.core.tool.api.R;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import javax.servlet.http.HttpServletResponse;

@SaCheckLogin
@RestController
@RequiredArgsConstructor
@RequestMapping("/vls/assistant")
public class VlsAssistantController {
    private final com.ruoyi.vlstream.test.vlstream.service.LlmSystemProviderService providers;
    private final VlsAssistantEntryService assistant;
    private final VlsAssistantPagePlanner pagePlanner;

    private final com.ruoyi.vlstream.test.vlstream.service.AssistantTurnPlanner turns;

    @org.springframework.web.bind.annotation.GetMapping("/access")
    public R<Boolean> access(HttpServletResponse response) {
        response.setHeader("Cache-Control", "no-store");
        return R.data(true);
    }

    @org.springframework.web.bind.annotation.GetMapping("/models")
    public R<java.util.Map<String,String>> models(HttpServletResponse response) {
        response.setHeader("Cache-Control", "no-store");
        java.util.Map<String,String> options = new java.util.LinkedHashMap<>();
        com.ruoyi.vlstream.test.vlstream.pojo.entity.LlmProvider cloud = providers.requireGrant();
        if (providers.isAuthorized(cloud)) options.put("llm", cloud.getModelName());
        if (providers.visionConfigured()) options.put("vision", providers.requireVision().getModelName());
        return R.data(options);
    }

    @PostMapping("/turn")
    public R<java.util.Map<String,String>> turn(@RequestBody com.ruoyi.vlstream.test.vlstream.service.AssistantTurnPlanner.Input input, HttpServletResponse response) {
        response.setHeader("Cache-Control", "no-store");
        java.util.Map<String,String> plan = turns.plan(input);
        if (plan.containsKey("checkReviewEvent")) {
            CloudAiService.tenant();
            return R.data(java.util.Collections.singletonMap("answer",assistant.checkReviewEligibility(plan.get("checkReviewEvent"), input.isVisionProvider())));
        }
        return R.data(plan);
    }

    @PostMapping("/page-plan")
    public R<VlsAssistantPagePlanner.Step> plan(@RequestBody VlsAssistantPagePlanner.Input input, HttpServletResponse response) {
        CloudAiService.tenant();
        response.setHeader("Cache-Control", "no-store");
        return R.data(pagePlanner.plan(input));
    }

    @PostMapping("/query")
    public R<VlsAssistantService.Answer> query(@RequestBody VlsAssistantService.Request request, HttpServletResponse response) {
        CloudAiService.tenant();
        response.setHeader("Cache-Control", "no-store");
        return R.data(assistant.query(request));
    }
}
