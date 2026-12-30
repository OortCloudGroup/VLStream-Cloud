package com.ruoyi.vlstream.test.vlstream.cloudai;

import cn.dev33.satoken.annotation.SaCheckLogin;
import cn.dev33.satoken.stp.StpUtil;
import cn.dev33.satoken.annotation.SaCheckPermission;
import com.fasterxml.jackson.databind.JsonNode;
import com.ruoyi.common.exception.ServiceException;
import lombok.RequiredArgsConstructor;
import org.springblade.core.tool.api.R;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/cloud-device")
@SaCheckLogin
@SaCheckPermission("vls:menu:cloud-algorithm-config")
@RequiredArgsConstructor
public class CloudDeviceController {
    private static final String REVIEW_PERMISSION = "vls:menu:llm-review-tasks";
    private final CloudDeviceService service;
    private final CloudAiService catalogue;
    private final CloudAiSources sources;
    private final CloudDeviceEvents events;
    private final CloudDevicePassages passages;
    @GetMapping("/nodes") public R<?> nodes(){return R.data(catalogue.nodeChoices());}
    @PostMapping("/nodes/{nodeId}/environment")
    public R<?> environment(@PathVariable Long nodeId) { return R.data(service.checkEnvironment(nodeId)); }
    @GetMapping("/models") public R<?> models(@RequestParam Long nodeId){return R.data(service.modelChoices(nodeId));}
    @PostMapping("/sources") public R<?> bind(@RequestBody CloudAiController.Token body){return R.data(sources.bind(body.token));}
    @GetMapping("/cameras")
    public R<?> cameras() { return R.data(service.managedCameras()); }

    @PostMapping("/cameras")
    public R<?> addCameras(@RequestBody java.util.List<CloudDeviceService.CameraRef> cameras) {
        service.addCameras(cameras);
        return R.data(true);
    }

    @DeleteMapping("/cameras/{protocol}/{rowId}")
    public R<?> removeCamera(@PathVariable String protocol, @PathVariable String rowId) {
        service.removeCamera(protocol, rowId);
        return R.data(true);
    }

    @GetMapping("/bindings")
    public R<?> list(@RequestParam(defaultValue="1") int page, @RequestParam(defaultValue="20") int size,
                     @RequestParam(required=false) String protocol, @RequestParam(required=false) String deviceRowId) {
        return R.data(service.page(page, size, StpUtil.hasPermission(REVIEW_PERMISSION), protocol, deviceRowId));
    }
    @PostMapping("/bindings")
    public R<?> apply(@RequestBody CloudDeviceService.Batch body) {
        if (body.reviews != null && !body.reviews.isEmpty()) StpUtil.checkPermission(REVIEW_PERMISSION);
        if (body != null && body.config != null) body.config.nodeId = null;
        return R.data(service.apply(body));
    }

    @PutMapping("/bindings/review")
    @SaCheckPermission(REVIEW_PERMISSION)
    public R<?> changeReviews(@RequestBody CloudDeviceService.ReviewBatch body) {
        service.changeReviews(body);
        return R.data(true);
    }
    public static class Toggle { public int revision;public boolean enabled; }
    @PutMapping("/bindings/{id}/enabled") public R<?> enabled(@PathVariable String id,@RequestBody Toggle body){service.enabled(id,body.revision,body.enabled);return R.success("配置已保存，正在应用");}
    @DeleteMapping("/bindings/{id}")
    public R<?> deleteBinding(@PathVariable String id, @RequestParam int revision) {
        service.deleteBinding(id, revision);
        return R.success("规则已删除，历史告警与通行日报仍保留");
    }
    @GetMapping("/events") public R<?> events(@RequestParam(defaultValue="1") int page, @RequestParam(defaultValue="20") int size,
                                             @RequestParam(required=false) String search,
                                             @RequestParam(required=false) String detectionClass) {
        return R.data(events.page(page, size, search, detectionClass, StpUtil.hasPermission(REVIEW_PERMISSION)));
    }
    @GetMapping("/events/{id}") public R<?> event(@PathVariable Long id){return R.data(events.detail(id, StpUtil.hasPermission(REVIEW_PERMISSION)));}

    @PutMapping({"/bindings/{id}/line-crossing", "/bindings/{id}/passage-rules"})
    public R<?> lineCrossing(@PathVariable String id, @RequestBody JsonNode body) {
        if (!body.has("lineCrossing") || !body.path("revision").isIntegralNumber() || !body.path("revision").canConvertToInt())
            throw new ServiceException("请提供配置版本和通行规则");
        service.setLine(id, body.path("revision").intValue(), body.get("lineCrossing"));
        return R.success("通行规则已保存");
    }

    @GetMapping("/bindings/{id}/latest-event")
    public R<?> latestBindingEvent(@PathVariable String id) {
        return R.data(events.latest(id, false, StpUtil.hasPermission(REVIEW_PERMISSION)));
    }

    @GetMapping("/vision/{id}/latest-event")
    @SaCheckPermission(REVIEW_PERMISSION)
    public R<?> latestVisionEvent(@PathVariable String id) {
        return R.data(events.latest(id, true, true));
    }

    @GetMapping("/bindings/{id}/calibration")
    public R<?> calibration(@PathVariable String id) {
        return R.data(events.calibration(id, service.executionScope()));
    }

    @GetMapping("/passage-report")
    public R<?> passageReport(@RequestParam(required = false) String day) {
        return R.data(passages.report(day));
    }
}
