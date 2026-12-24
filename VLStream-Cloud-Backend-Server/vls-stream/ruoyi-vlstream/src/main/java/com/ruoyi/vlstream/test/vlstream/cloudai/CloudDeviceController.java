package com.ruoyi.vlstream.test.vlstream.cloudai;

import cn.dev33.satoken.annotation.SaCheckLogin;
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
    private final CloudDeviceService service;
    private final CloudAiService catalogue;
    private final CloudAiSources sources;
    private final CloudDeviceEvents events;
    private final CloudDevicePassages passages;
    @GetMapping("/nodes") public R<?> nodes(){return R.data(catalogue.nodeChoices());}
    @GetMapping("/models") public R<?> models(@RequestParam Long nodeId){return R.data(service.modelChoices(nodeId));}
    @PostMapping("/sources") public R<?> bind(@RequestBody CloudAiController.Token body){return R.data(sources.bind(body.token));}
    @GetMapping("/bindings") public R<?> list(@RequestParam(defaultValue="1") int page,@RequestParam(defaultValue="20") int size){return R.data(service.page(page,size));}
    @PostMapping("/bindings") public R<?> apply(@RequestBody CloudDeviceService.Batch body){return R.data(service.apply(body));}
    public static class Toggle { public int revision;public boolean enabled; }
    @PutMapping("/bindings/{id}/enabled") public R<?> enabled(@PathVariable String id,@RequestBody Toggle body){service.enabled(id,body.revision,body.enabled);return R.success("配置已保存，正在应用");}
    @GetMapping("/events") public R<?> events(@RequestParam(defaultValue="1") int page, @RequestParam(defaultValue="20") int size,
                                             @RequestParam(required=false) String search) {
        return R.data(events.page(page, size, search, null, null, null));
    }
    @GetMapping("/events/{id}") public R<?> event(@PathVariable Long id){return R.data(events.detail(id));}

    @PutMapping({"/bindings/{id}/line-crossing", "/bindings/{id}/passage-rules"})
    public R<?> lineCrossing(@PathVariable String id, @RequestBody JsonNode body) {
        if (!body.has("lineCrossing") || !body.path("revision").isIntegralNumber() || !body.path("revision").canConvertToInt())
            throw new ServiceException("请提供配置版本和通行规则");
        service.setLine(id, body.path("revision").intValue(), body.get("lineCrossing"));
        return R.success("通行规则已保存");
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
