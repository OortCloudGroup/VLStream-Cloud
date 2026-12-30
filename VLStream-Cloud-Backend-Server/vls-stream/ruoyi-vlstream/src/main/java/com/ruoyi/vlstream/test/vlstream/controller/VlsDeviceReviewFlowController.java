package com.ruoyi.vlstream.test.vlstream.controller;

import cn.dev33.satoken.annotation.SaCheckPermission;
import com.ruoyi.vlstream.test.vlstream.service.DeviceReviewFlows;
import lombok.RequiredArgsConstructor;
import org.springblade.core.tool.api.R;
import org.springframework.web.bind.annotation.*;

@RestController
@RequiredArgsConstructor
@RequestMapping("/vlsLlmReview/device-flows")
@SaCheckPermission({"vls:menu:llm-review-tasks", "vls:menu:vlstream:device"})
public class VlsDeviceReviewFlowController {
    private final DeviceReviewFlows flows;

    @GetMapping
    public R<DeviceReviewFlows.Inventory> inventory(@RequestParam String deviceId) {
        return R.data(flows.inventory(deviceId));
    }

    @PutMapping
    public R<Integer> change(@RequestBody DeviceReviewFlows.Change change) {
        return R.data(flows.change(change));
    }
}
