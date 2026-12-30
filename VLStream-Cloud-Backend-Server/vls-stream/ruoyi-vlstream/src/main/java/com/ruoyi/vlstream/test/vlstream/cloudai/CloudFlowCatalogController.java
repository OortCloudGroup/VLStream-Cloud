package com.ruoyi.vlstream.test.vlstream.cloudai;

import cn.dev33.satoken.annotation.SaCheckLogin;
import cn.dev33.satoken.annotation.SaCheckPermission;
import cn.dev33.satoken.annotation.SaMode;
import cn.dev33.satoken.stp.StpUtil;
import lombok.RequiredArgsConstructor;
import org.springblade.core.tool.api.R;
import org.springframework.web.bind.annotation.*;

/** Device review can browse the same model catalogue without acquiring camera-management rights. */
@RestController
@RequestMapping("/cloud-device/flows")
@SaCheckLogin
@SaCheckPermission(value = {"vls:menu:cloud-algorithm-config", "vls:menu:vlstream:device", "vls:menu:algorithm-arrangement"}, mode = SaMode.OR)
@RequiredArgsConstructor
public class CloudFlowCatalogController {
    private static final String REVIEW = "vls:menu:llm-review-tasks";
    private final CloudGpuAllocator allocator;
    private final CloudFlowService service;

    @GetMapping("/providers")
    @SaCheckPermission(REVIEW)
    public R<?> providers() { return R.data(service.providers()); }

    @GetMapping("/compute")
    @SaCheckPermission("vls:menu:cloud-algorithm-config")
    public R<?> compute() {
        return R.data(java.util.Collections.singletonMap("notice", allocator.admissionNotice()));
    }

    @GetMapping("/models/{id}/passage-rules")
    @SaCheckPermission("vls:menu:cloud-algorithm-config")
    public R<?> passageRules(@PathVariable Long id) {
        return R.data(CloudCampusRules.choices(allocator.labels(id)));
    }

    @PostMapping("/models")
    public R<?> models(@RequestParam(defaultValue = "false") boolean refresh,
                       @RequestParam(defaultValue = "false") boolean includePreset) {
        if (!StpUtil.hasPermission("vls:menu:cloud-algorithm-config")) StpUtil.checkPermission(REVIEW);
        return R.data(includePreset ? allocator.withRegionPreset() : allocator.catalog());
    }

    @GetMapping("/models/{id}/labels")
    public R<?> labels(@PathVariable Long id) {
        if (!StpUtil.hasPermission("vls:menu:cloud-algorithm-config")) StpUtil.checkPermission(REVIEW);
        return R.data(allocator.labels(id));
    }
}
