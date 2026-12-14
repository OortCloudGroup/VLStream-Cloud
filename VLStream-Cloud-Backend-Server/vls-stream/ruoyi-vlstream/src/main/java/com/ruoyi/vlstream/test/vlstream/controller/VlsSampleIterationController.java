package com.ruoyi.vlstream.test.vlstream.controller;

import cn.dev33.satoken.annotation.SaCheckPermission;
import com.ruoyi.vlstream.test.vlstream.data.IterationAnalysisService;
import com.ruoyi.vlstream.test.vlstream.data.SampleIterationService;
import lombok.RequiredArgsConstructor;
import org.springblade.core.tool.api.R;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import javax.validation.Valid;
import javax.validation.constraints.*;
import java.io.IOException;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/vlsData/projects/{id}/iteration")
@Validated
@RequiredArgsConstructor
public class VlsSampleIterationController {
    private static final String DATA = "vls:menu:data-management";
    private static final String TRAIN = "vls:menu:algorithm-training";
    private final SampleIterationService samples;
    private final IterationAnalysisService analysis;

    @SaCheckPermission(DATA)
    @PostMapping("/augment")
    public R<Map<String, Object>> augment(@PathVariable Long id, @Valid @RequestBody SampleIterationService.AugmentRequest request) throws IOException {
        return R.data(samples.augment(id, request));
    }

    @SaCheckPermission(DATA)
    @PostMapping("/returns")
    public R<Map<String, Object>> mark(@PathVariable Long id, @Valid @RequestBody SampleIterationService.ReturnRequest request) {
        return R.data(samples.mark(id, request));
    }

    @SaCheckPermission(DATA)
    @PostMapping("/upload")
    public R<Map<String, Object>> upload(@PathVariable Long id, @RequestParam String kind, @RequestParam MultipartFile file) throws IOException {
        return R.data(samples.upload(id, kind, file));
    }

    @SaCheckPermission(DATA)
    @GetMapping("/synthetic")
    public R<Map<String, Object>> list(@PathVariable Long id, @RequestParam @Pattern(regexp = "pending|approved|rejected") String state,
            @RequestParam @Min(1) int page, @RequestParam @Min(1) @Max(50) int size) {
        return R.data(samples.list(id, state, page, size));
    }

    @SaCheckPermission(DATA)
    @PostMapping("/synthetic/{reviewId}")
    public R<String> review(@PathVariable Long id, @PathVariable String reviewId, @Valid @RequestBody SampleIterationService.Review request) throws IOException {
        samples.review(id, reviewId, request);
        return R.data("已完成审核");
    }

    @SaCheckPermission(DATA)
    @GetMapping("/quality")
    public R<List<Map<String, Object>>> stats(@PathVariable Long id) {
        return R.data(samples.stats(id));
    }

    @SaCheckPermission({DATA, TRAIN})
    @GetMapping("/runs")
    public R<List<Map<String, Object>>> runs(@PathVariable Long id) {
        return R.data(analysis.runs(id));
    }

    @SaCheckPermission({DATA, TRAIN})
    @GetMapping("/compare")
    public R<Map<String, Object>> compare(@PathVariable Long id, @RequestParam String before, @RequestParam String after) {
        return R.data(analysis.compare(id, before, after));
    }
}
