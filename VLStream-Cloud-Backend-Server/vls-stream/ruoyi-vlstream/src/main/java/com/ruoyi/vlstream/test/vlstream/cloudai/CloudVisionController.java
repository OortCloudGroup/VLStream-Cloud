package com.ruoyi.vlstream.test.vlstream.cloudai;

import cn.dev33.satoken.annotation.SaCheckLogin;
import cn.dev33.satoken.annotation.SaCheckPermission;
import lombok.RequiredArgsConstructor;
import org.springblade.core.tool.api.R;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/cloud-device/vision")
@SaCheckLogin
@SaCheckPermission({"vls:menu:cloud-algorithm-config", "vls:menu:llm-review-tasks"})
@RequiredArgsConstructor
public class CloudVisionController {
    private final CloudVisionRules rules;

    @GetMapping public R<?> list() { return R.data(rules.list()); }

    @PostMapping public R<?> create(@RequestBody CloudVisionRules.Input input) { return R.data(rules.create(input)); }

    @PutMapping("/{id}")
    public R<?> change(@PathVariable String id, @RequestBody CloudVisionRules.Input input) {
        rules.change(id, input);
        return R.data(true);
    }

    @DeleteMapping("/{id}")
    public R<?> delete(@PathVariable String id, @RequestParam int revision) {
        rules.delete(id, revision);
        return R.success("规则已删除，历史告警仍保留");
    }
}
