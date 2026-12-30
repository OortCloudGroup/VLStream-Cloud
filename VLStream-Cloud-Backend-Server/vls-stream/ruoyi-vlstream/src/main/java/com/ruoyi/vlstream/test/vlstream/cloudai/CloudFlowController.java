package com.ruoyi.vlstream.test.vlstream.cloudai;

import cn.dev33.satoken.annotation.SaCheckLogin;
import cn.dev33.satoken.annotation.SaCheckPermission;
import cn.dev33.satoken.stp.StpUtil;
import lombok.RequiredArgsConstructor;
import org.springblade.core.tool.api.R;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/cloud-device/flows")
@SaCheckLogin
@SaCheckPermission("vls:menu:cloud-algorithm-config")
@RequiredArgsConstructor
public class CloudFlowController {
    private static final String REVIEW = "vls:menu:llm-review-tasks";
    private final CloudFlowService service;

    @GetMapping
    public R<?> list(@RequestParam String protocol, @RequestParam String deviceRowId) {
        return R.data(service.list(protocol, deviceRowId, StpUtil.hasPermission(REVIEW)));
    }

    @PostMapping
    public R<?> create(@RequestBody CloudDetectionPlan plan) {
        return R.data(service.save(null, plan, StpUtil.hasPermission(REVIEW)));
    }

    @PutMapping("/{id}")
    public R<?> update(@PathVariable String id, @RequestBody CloudDetectionPlan plan) {
        return R.data(service.save(id, plan, StpUtil.hasPermission(REVIEW)));
    }

    @PutMapping("/{id}/enabled")
    public R<?> toggle(@PathVariable String id, @RequestBody CloudDeviceController.Toggle toggle) {
        service.change(id, toggle.revision, toggle.enabled, false, StpUtil.hasPermission(REVIEW));
        return R.success("检测流程状态已更新");
    }

    @DeleteMapping("/{id}")
    public R<?> delete(@PathVariable String id, @RequestParam int revision) {
        service.change(id, revision, false, true, StpUtil.hasPermission(REVIEW));
        return R.success("检测流程已删除，历史事件仍保留");
    }
}
