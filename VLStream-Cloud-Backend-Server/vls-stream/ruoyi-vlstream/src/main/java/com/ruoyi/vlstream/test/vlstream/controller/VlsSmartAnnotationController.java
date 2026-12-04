package com.ruoyi.vlstream.test.vlstream.controller;

import cn.dev33.satoken.annotation.SaCheckPermission;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.ruoyi.vlstream.test.vlstream.data.*;
import lombok.RequiredArgsConstructor;
import org.springblade.core.tool.api.R;
import org.springframework.util.StreamUtils;
import org.springframework.web.bind.annotation.*;
import javax.servlet.http.HttpServletResponse;
import javax.validation.Valid;
import java.io.IOException;
import java.io.InputStream;
import java.util.List;
import java.util.Map;
import com.ruoyi.vlstream.test.vlstream.service.LlmAnnotationProviderService;

@RestController
@SaCheckPermission("vls:menu:smart-annotation")
@RequestMapping("/vlsData/smart-annotation")
@RequiredArgsConstructor
public class VlsSmartAnnotationController {
    private final SmartAnnotationService service;
    private final SmartAnnotationWorker worker;

    @GetMapping
    public R<IPage<SmartAnnotationTask>> list(@RequestParam(required = false) Long datasetId, @RequestParam(defaultValue = "1") int page,
                                             @RequestParam(name = "mode", defaultValue = "compute") String mode, @RequestParam(name = "taskName", required = false) String taskName) {
        return R.data(service.list(datasetId, page, mode, taskName));
    }
    @GetMapping("/options/{datasetId}")
    public R<Map<String, Object>> options(@PathVariable Long datasetId, @RequestParam(defaultValue = "false") boolean forActiveLearning) {
        return R.data(service.options(datasetId, forActiveLearning));
    }
    @PostMapping public R<SmartAnnotationTask> create(@Valid @RequestBody SmartAnnotationRequests.Create request) { return R.data(service.create(request)); }
    @GetMapping("/llm/providers")
    public R<List<LlmAnnotationProviderService.ProviderOption>> llmProviders() { return R.data(service.llmProviders()); }
    @GetMapping("/llm/providers/{id}/models")
    public R<List<String>> llmModels(@PathVariable Long id) { return R.data(service.llmModels(id)); }
    @GetMapping("/{id}") public R<Map<String, Object>> detail(@PathVariable Long id) { return R.data(service.detail(id)); }
    @GetMapping("/{id}/predictions") public R<Map<String, Object>> predictions(@PathVariable Long id, @RequestParam(defaultValue = "1") int page,
        @RequestParam(defaultValue = "PENDING") String state, @RequestParam(defaultValue = "false") boolean hardOnly,
        @RequestParam(required = false) String reviewKind) { return R.data(service.predictions(id, page, state, hardOnly, reviewKind)); }
    @PostMapping("/{id}/predictions/{candidateId}") public R<Boolean> review(@PathVariable Long id, @PathVariable Long candidateId, @Valid @RequestBody SmartAnnotationRequests.Review request) { service.review(id, candidateId, request); return R.data(true); }
    @PostMapping("/{id}/confirm") public R<Boolean> confirm(@PathVariable Long id, @Valid @RequestBody SmartAnnotationRequests.ConfirmBatch request) { service.confirmBatch(id, request.getIds()); return R.data(true); }
    @PostMapping("/{id}/confirm-all") public R<Boolean> confirmAll(@PathVariable Long id, @RequestParam(required = false) Long expectedRoundId) {
        service.confirmAll(id, expectedRoundId);
        return R.data(true);
    }
    @GetMapping("/{id}/predictions/{candidateId}") public R<Map<String, Object>> prediction(@PathVariable Long id, @PathVariable Long candidateId) { return R.data(service.prediction(id, candidateId)); }
    @GetMapping("/{id}/predictions/{candidateId}/content")
    public void predictionImage(@PathVariable Long id, @PathVariable Long candidateId, HttpServletResponse response) throws IOException {
        try (InputStream image = service.predictionImage(id, candidateId)) {
            response.setContentType("application/octet-stream");
            response.setHeader("Cache-Control", "private, no-store");
            response.setHeader("X-Content-Type-Options", "nosniff");
            StreamUtils.copy(image, response.getOutputStream());
        }
    }
    @PostMapping("/{id}/next") public R<Boolean> next(@PathVariable Long id, @RequestParam(required = false) Long expectedRoundId) {
        service.next(id, expectedRoundId);
        return R.data(true);
    }
    @PostMapping("/{id}/continue-llm")
    public R<Boolean> continueLlm(@PathVariable Long id, @Valid @RequestBody(required = false) SmartAnnotationRequests.PilotPrompt request) {
        if (request == null) request = new SmartAnnotationRequests.PilotPrompt();
        service.continueLlm(id, request.getPrompt(), request.getExpectedRoundId(), request.getExpectedPrompt());
        return R.data(true);
    }
    @PostMapping("/{id}/rerun-llm-pilot")
    public R<Boolean> rerunLlmPilot(@PathVariable Long id, @Valid @RequestBody(required = false) SmartAnnotationRequests.PilotPrompt request) {
        if (request == null) request = new SmartAnnotationRequests.PilotPrompt();
        service.rerunLlmPilot(id, request.getPrompt(), request.getExpectedRoundId(), request.getExpectedPrompt());
        return R.data(true);
    }
    @PostMapping("/{id}/finish") public R<Boolean> finish(@PathVariable Long id, @RequestParam(required = false) String expectedReviewRevision) {
        service.finish(id, expectedReviewRevision);
        return R.data(true);
    }
    @PostMapping(value = "/{id}/finish", params = "versionReceipt=true")
    public R<DatasetVersion> finishVersion(@PathVariable Long id, @RequestParam String expectedReviewRevision) {
        return R.data(service.finishVersion(id, expectedReviewRevision));
    }
    @PostMapping("/{id}/retry") public R<Boolean> retry(@PathVariable Long id) { service.retry(id); return R.data(true); }
    @PostMapping("/{id}/cancel") public R<Boolean> cancel(@PathVariable Long id) { service.cancel(id); return R.data(true); }
    @GetMapping("/{id}/logs") public R<String> logs(@PathVariable Long id) { return R.data(worker.logs(id)); }
}
