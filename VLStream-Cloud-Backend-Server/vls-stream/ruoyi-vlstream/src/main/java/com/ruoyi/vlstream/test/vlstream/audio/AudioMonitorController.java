package com.ruoyi.vlstream.test.vlstream.audio;

import cn.dev33.satoken.annotation.SaCheckLogin;
import cn.dev33.satoken.annotation.SaCheckPermission;
import cn.dev33.satoken.annotation.SaMode;
import com.ruoyi.vlstream.test.vlstream.cloudai.CloudAiController;
import com.ruoyi.vlstream.test.vlstream.cloudai.CloudAiSources;
import lombok.RequiredArgsConstructor;
import org.springblade.core.tool.api.R;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequestMapping("/audio-monitor")
@SaCheckLogin
@RequiredArgsConstructor
public class AudioMonitorController {
    private static final String CONFIG = "vls:menu:cloud-algorithm-config";
    private final AudioLocalModelRuntime runtime;
    private final AudioMonitorService service;
    private final AudioMonitorEvents events;
    private final CloudAiSources sources;

    @GetMapping("/runtime")
    @SaCheckPermission(CONFIG)
    public R<?> runtime(@RequestParam(defaultValue = "false") boolean force) {
        return R.data(runtime.probe(force));
    }

    @GetMapping("/models")
    @SaCheckPermission(CONFIG)
    public R<?> models(@RequestParam(required = false) String taskType) {
        return R.data(runtime.listLocalModels(taskType));
    }

    @GetMapping("/algorithms")
    @SaCheckPermission(CONFIG)
    public R<?> algorithms() {
        return R.data(service.listAlgorithms());
    }

    @PostMapping("/sources")
    @SaCheckPermission(CONFIG)
    public R<?> bind(@RequestBody CloudAiController.Token body) {
        return R.data(sources.bind(body.token));
    }

    @GetMapping("/rules")
    @SaCheckPermission(CONFIG)
    public R<?> rules(@RequestParam(defaultValue = "1") int page, @RequestParam(defaultValue = "20") int size,
                      @RequestParam(required = false) String protocol, @RequestParam(required = false) String deviceRowId,
                      @RequestParam(required = false) String sourceMode) {
        return R.data(service.listRules(page, size, protocol, deviceRowId, sourceMode));
    }

    @PostMapping("/rules")
    @SaCheckPermission(CONFIG)
    public R<?> create(@RequestBody AudioMonitorService.Rule rule) {
        return R.data(service.createRule(rule));
    }

    @PutMapping("/rules/{id}")
    @SaCheckPermission(CONFIG)
    public R<?> update(@PathVariable String id, @RequestBody AudioMonitorService.Rule rule) {
        return R.data(service.updateRule(id, rule));
    }

    public static class Toggle {
        public boolean enabled;
        public Integer revision;
    }

    @PutMapping({"/rules/{id}/enabled", "/rules/{id}/toggle"})
    @SaCheckPermission(CONFIG)
    public R<?> toggle(@PathVariable String id, @RequestBody Toggle request) {
        service.toggleRule(id, request.enabled, request.revision);
        return R.success("音频规则状态已更新");
    }

    @DeleteMapping("/rules/{id}")
    @SaCheckPermission(CONFIG)
    public R<?> delete(@PathVariable String id) {
        service.deleteRule(id);
        return R.success("音频规则已删除");
    }

    @PostMapping(value = "/rules/{id}/simulate", consumes = "multipart/form-data")
    @SaCheckPermission(CONFIG)
    public R<?> simulate(@PathVariable String id, @RequestPart("file") MultipartFile file,
                         @RequestParam(defaultValue = "false") boolean createEvent) {
        return R.data(service.simulateTrigger(id, file, createEvent));
    }

    @GetMapping("/events")
    @SaCheckPermission(CONFIG)
    public R<?> events(@RequestParam(defaultValue = "1") int page, @RequestParam(defaultValue = "20") int size,
                       @RequestParam(required = false) String search, @RequestParam(required = false) String ruleId) {
        return R.data(events.page(page, size, search, ruleId));
    }

    @GetMapping("/events/{eventId}")
    @SaCheckPermission(value = {CONFIG, "active-safety:events:list"}, mode = SaMode.OR)
    public R<?> detail(@PathVariable String eventId) {
        return R.data(events.detail(eventId));
    }
}
