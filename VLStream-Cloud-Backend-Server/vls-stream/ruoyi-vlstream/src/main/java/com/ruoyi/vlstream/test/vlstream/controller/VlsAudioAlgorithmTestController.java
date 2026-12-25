package com.ruoyi.vlstream.test.vlstream.controller;

import cn.dev33.satoken.annotation.SaCheckPermission;
import com.ruoyi.vlstream.test.vlstream.service.AudioAlgorithmTestService;
import lombok.RequiredArgsConstructor;
import org.springblade.core.tool.api.R;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequiredArgsConstructor
@SaCheckPermission("vls:menu:algorithm-management")
@RequestMapping("/vlsAlgorithm")
public class VlsAudioAlgorithmTestController {
    private final AudioAlgorithmTestService testService;

    @GetMapping("/audio/local-models")
    public R<?> localModels(@RequestParam(required = false) String category) {
        return R.data(testService.localModels(category));
    }

    @GetMapping("/audio/providers")
    public R<?> providers() {
        return R.data(testService.listProviders());
    }

    @GetMapping("/audio/providers/{providerId}/models")
    public R<?> models(@PathVariable Long providerId) {
        return R.data(testService.listModels(providerId));
    }

    @PostMapping(value = "/{algorithmId}/audio-test", consumes = "multipart/form-data")
    public R<?> test(@PathVariable Long algorithmId,
            @RequestParam(required = false) Long providerId,
            @RequestParam(defaultValue = "relay") String engine,
            @RequestParam(required = false) Long modelId,
            @RequestParam(required = false) Double confidence,
            @RequestParam(required = false) String modelName,
            @RequestParam(required = false) String text,
            @RequestParam(required = false) String voice,
            @RequestParam(required = false) String responseFormat,
            @RequestParam(required = false) String language,
            @RequestParam(required = false) String targetLanguage,
            @RequestParam(required = false) String wakeWord,
            @RequestParam(required = false) String candidateLabels,
            @RequestParam(required = false) String prompt,
            @RequestPart(value = "file", required = false) MultipartFile file) {
        AudioAlgorithmTestService.TestRequest request = new AudioAlgorithmTestService.TestRequest();
        request.setProviderId(providerId);
        request.setEngine(engine);
        request.setModelId(modelId);
        request.setConfidence(confidence);
        request.setModelName(modelName);
        request.setText(text);
        request.setVoice(voice);
        request.setResponseFormat(responseFormat);
        request.setLanguage(language);
        request.setTargetLanguage(targetLanguage);
        request.setWakeWord(wakeWord);
        request.setCandidateLabels(candidateLabels);
        request.setPrompt(prompt);
        request.setFile(file);
        return R.data(testService.runTest(algorithmId, request));
    }
}
