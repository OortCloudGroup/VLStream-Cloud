/* SPDX-License-Identifier: MIT */
package com.ruoyi.vlstream.test.vlstream.pojo.dto;

import com.ruoyi.common.exception.ServiceException;
import lombok.Data;
import org.apache.commons.lang3.StringUtils;

import java.math.BigDecimal;
import java.util.*;

@Data
public class ReviewScopeRule {
    private Boolean enabled;
    private Long providerId;
    private String promptTemplate;
    private BigDecimal decisionThreshold;
    private Integer maxRetries;
    @com.fasterxml.jackson.annotation.JsonProperty(access = com.fasterxml.jackson.annotation.JsonProperty.Access.READ_ONLY)
    private Map<String, Parameters> defaults;
    @lombok.Value
    public static class Parameters {
        BigDecimal decisionThreshold;
        Integer maxRetries;
    }
    private String mode;
    private Long revision;
    private List<Algorithm> algorithms;

    @Data
    public static class Algorithm {
        private BigDecimal decisionThreshold;
        private Integer maxRetries;
        private String modelId;
        private String modelName;
        private boolean selected;
        private com.fasterxml.jackson.databind.JsonNode reviewFlow;
        @com.fasterxml.jackson.annotation.JsonIgnore
        private String frozenReview;
        private Long providerId;
        private String promptTemplate;
    }

    public void validateDevice() {
        if (revision == null || revision < 0 || !Arrays.asList("ALL", "SELECTED", "OFF").contains(mode)
                || !Boolean.valueOf(!"OFF".equals(mode)).equals(enabled)) {
            throw new ServiceException("请刷新设备复核设置后重试", 409);
        }
        // Stopping must remain possible when a provider is offline or its authorization was revoked.
        if (!enabled) return;
        boolean needsDefault = "ALL".equals(mode);
        validateParameters(decisionThreshold, maxRetries);
        promptTemplate = cleanPrompt(promptTemplate);
        if (algorithms == null || algorithms.size() > 512) throw new ServiceException("设备算法清单无效");
        Set<String> keys = new HashSet<>();
        boolean selected = false;
        for (Algorithm item : algorithms) {
            if (item == null || StringUtils.isBlank(item.modelId) || item.modelId.length() > 128
                    || !item.modelId.equals(item.modelId.trim()) || item.modelId.chars().anyMatch(Character::isISOControl)
                    || !keys.add(item.modelId)) {
                throw new ServiceException("设备模型编号无效或重复，请刷新清单");
            }
            validateParameters(item.decisionThreshold, item.maxRetries);
            item.modelName = StringUtils.left(StringUtils.trimToNull(item.modelName), 200);
            item.promptTemplate = cleanPrompt(item.promptTemplate);
            if (item.reviewFlow != null && item.reviewFlow.isNull()) item.reviewFlow = null;
            if (item.selected && item.reviewFlow == null) needsDefault = true;
            selected |= item.selected;
        }
        if (needsDefault && providerId == null) throw new ServiceException("请选择整机复核模型");
        if ("SELECTED".equals(mode) && !selected) throw new ServiceException("请至少开启一个算法的复核");
    }

    private static void validateParameters(BigDecimal threshold, Integer retries) {
        if (threshold != null && (threshold.signum() <= 0 || threshold.compareTo(BigDecimal.ONE) > 0
                || threshold.stripTrailingZeros().scale() > 4))
            throw new ServiceException("复核置信度须大于 0 且不超过 100%");
        if (retries != null && (retries < 0 || retries > 5))
            throw new ServiceException("失败重试次数须为 0 至 5 次");
    }

    private static String cleanPrompt(String text) {
        if (StringUtils.length(text) > 2000) throw new ServiceException("补充提示词不能超过 2000 字");
        return StringUtils.trimToNull(text);
    }
}
