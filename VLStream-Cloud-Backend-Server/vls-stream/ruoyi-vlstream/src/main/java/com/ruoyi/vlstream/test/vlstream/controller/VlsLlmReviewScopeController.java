package com.ruoyi.vlstream.test.vlstream.controller;

import cn.dev33.satoken.annotation.SaCheckPermission;
import cn.dev33.satoken.stp.StpUtil;
import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.vlstream.test.vlstream.cloudai.CloudAiService;
import com.ruoyi.vlstream.test.vlstream.config.VlsLlmReviewProperties;
import com.ruoyi.vlstream.test.vlstream.service.LlmReviewScopes;
import com.ruoyi.vlstream.test.vlstream.service.LlmReviewManagementService;
import org.apache.commons.lang3.StringUtils;
import lombok.RequiredArgsConstructor;
import org.springblade.core.tool.api.R;
import org.springframework.web.bind.annotation.*;
import com.ruoyi.vlstream.test.vlstream.pojo.dto.ReviewScopeRule;
import java.util.HashSet;
import java.util.Set;
import java.util.Map;

@RestController
@RequiredArgsConstructor
@RequestMapping("/vlsLlmReview/scopes/{type}/{id}")
@SaCheckPermission("vls:menu:llm-review-tasks")
public class VlsLlmReviewScopeController {
    private final LlmReviewScopes scopes;
    private final VlsLlmReviewProperties properties;
    private final LlmReviewManagementService management;

    @GetMapping("/settings")
    public R<ReviewScopeRule> settings(@PathVariable String type, @PathVariable String id) {
        String key = checkedKey(type, id);
        if ("DEVICE".equals(type)) {
            ReviewScopeRule device = scopes.deviceRule(key);
            device.setDefaults(management.deviceDefaults());
            return R.data(device);
        }
        LlmReviewScopes.Settings settings = scopes.settings(CloudAiService.tenant(), key);
        ReviewScopeRule rule = new ReviewScopeRule();
        rule.setEnabled(settings != null);
        if (settings != null) {
            rule.setProviderId(settings.getProviderId());
            rule.setPromptTemplate(settings.getPromptTemplate());
        }
        return R.data(rule);
    }

    @PutMapping("/settings")
    public R<Boolean> configure(@PathVariable String type, @PathVariable String id, @RequestBody ReviewScopeRule rule) {
        String key = checkedKey(type, id);
        if (rule.getEnabled() == null) throw new ServiceException("请选择复核开关状态");
        if (rule.getMode() != null || rule.getAlgorithms() != null || rule.getRevision() != null) {
            if (!"DEVICE".equals(type)) throw new ServiceException("只有设备可按算法设置复核");
            rule.validateDevice();
            if (rule.getEnabled()) {
                if (!Boolean.TRUE.equals(properties.getEnabled())) throw new ServiceException("当前环境的大模型复核服务未启用");
                Set<Long> providers = new HashSet<>(), inactive = new HashSet<>();
                if (rule.getProviderId() != null) providers.add(rule.getProviderId());
                for (ReviewScopeRule.Algorithm item : rule.getAlgorithms()) {
                    if (item.getReviewFlow() != null || item.getProviderId() == null) continue;
                    if ("ALL".equals(rule.getMode()) || item.isSelected()) providers.add(item.getProviderId());
                    else inactive.add(item.getProviderId());
                }
                providers.forEach(management::requireVisual);
                scopes.prepareDeviceFlows(key, rule);
                inactive.removeAll(providers);
                inactive.forEach(management::getProvider);
            }
            scopes.saveDevice(key, rule);
        } else if (!rule.getEnabled()) {
            scopes.setEnabled(key, false);
        } else {
            if (!Boolean.TRUE.equals(properties.getEnabled())) throw new ServiceException("当前环境的大模型复核服务未启用");
            Long idToCheck = rule.getProviderId() == null ? management.getEventReviewConfig().getProviderId() : rule.getProviderId();
            management.requireVisual(idToCheck);
            if (StringUtils.length(rule.getPromptTemplate()) > 2000) throw new ServiceException("补充提示词不能超过 2000 字");
            scopes.configure(key, rule.getProviderId(), StringUtils.trimToNull(rule.getPromptTemplate()));
        }
        return R.data(rule.getEnabled());
    }

    private String checkedKey(String type, String id) {
        StpUtil.checkPermission("SCENE".equals(type) ? "vls:menu:scene-governance" : "vls:menu:vlstream:device");
        scopes.validateTarget(type, id);
        return type + ":" + id;
    }

    @GetMapping
    public R<Boolean> get(@PathVariable String type, @PathVariable String id) {
        return R.data(scopes.enabled(CloudAiService.tenant(), checkedKey(type, id)));
    }

    @PutMapping
    public R<Boolean> set(@PathVariable String type, @PathVariable String id, @RequestBody Map<String,Object> body) {
        String key = checkedKey(type, id);
        Object enabled = body.get("enabled");
        if (!(enabled instanceof Boolean)) throw new ServiceException("请选择复核开关状态");
        if (Boolean.TRUE.equals(enabled) && !Boolean.TRUE.equals(properties.getEnabled()))
            throw new ServiceException("当前环境的大模型复核服务未启用");
        scopes.setEnabled(key, (Boolean)enabled);
        return R.data((Boolean)enabled);
    }
}
