package com.ruoyi.vlstream.test.vlstream.controller;

import cn.dev33.satoken.annotation.SaCheckPermission;
import com.ruoyi.vlstream.test.vlstream.cloudai.CloudAiService;
import com.ruoyi.vlstream.test.vlstream.service.VideoSquareHostingService;
import com.ruoyi.vlstream.test.vlstream.service.VideoSquareAlarmService;
import com.ruoyi.vlstream.test.vlstream.service.VideoSquareHostingService.Analysis;
import com.ruoyi.vlstream.test.vlstream.service.VideoSquareHostingService.AnalysisRequest;
import com.ruoyi.vlstream.test.vlstream.service.VideoSquareHostingService.Speech;
import com.ruoyi.vlstream.test.vlstream.service.VideoSquareHostingService.SpeechRequest;
import lombok.RequiredArgsConstructor;
import org.springblade.core.tool.api.R;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import javax.servlet.http.HttpServletResponse;

@RestController
@RequiredArgsConstructor
@RequestMapping("/vls/assistant/video-square")
@SaCheckPermission("vls:menu:video-square")
public class VideoSquareHostingController {
    private final VideoSquareHostingService service;
    private final VideoSquareAlarmService alarms;

    @PostMapping("/alert")
    public R<String> alert(@RequestAttribute("vls.assistant.verifiedPlatformId") String platformId,
                           @RequestBody VideoSquareHostingService.AlertRequest request, HttpServletResponse response) {
        response.setHeader("Cache-Control", "no-store");
        return R.data(alarms.publish(platformId, request));
    }

    @PostMapping("/analyze")
    public R<Analysis> analyze(@RequestAttribute("vls.assistant.verifiedPlatformId") String platformId,
                               @RequestBody AnalysisRequest request, HttpServletResponse response) {
        response.setHeader("Cache-Control", "no-store");
        CloudAiService.actor();
        return R.data(service.analyze(CloudAiService.tenant(), platformId, request));
    }

    @PostMapping("/speech")
    public R<Speech> speech(@RequestAttribute("vls.assistant.verifiedPlatformId") String platformId,
                            @RequestBody SpeechRequest request, HttpServletResponse response) {
        response.setHeader("Cache-Control", "no-store");
        CloudAiService.actor();
        return R.data(service.speech(CloudAiService.tenant(), platformId, request));
    }

    // Jackson exceptions may contain a fragment of a camera image.
    @ExceptionHandler(HttpMessageNotReadableException.class)
    public R<Void> invalidBody() {
        return R.fail("视频广场请求格式无效");
    }
}
