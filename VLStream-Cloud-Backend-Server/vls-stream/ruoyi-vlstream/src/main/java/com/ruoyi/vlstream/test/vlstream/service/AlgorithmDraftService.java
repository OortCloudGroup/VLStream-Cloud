/* SPDX-License-Identifier: MIT */
package com.ruoyi.vlstream.test.vlstream.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.vlstream.test.vlstream.enums.AlgorithmCategoryEnum;
import com.ruoyi.vlstream.test.vlstream.pojo.entity.LlmProvider;
import lombok.Data;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Service;

import javax.validation.constraints.NotBlank;
import javax.validation.constraints.NotNull;
import javax.validation.constraints.Pattern;
import javax.validation.constraints.Size;

@Service
@RequiredArgsConstructor
public class AlgorithmDraftService {
    private static final ObjectMapper JSON = new ObjectMapper().enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
    private static final String INSTRUCTIONS =
        "根据用户提供的算法名称、类型和可选草稿，为算法库生成可编辑的描述和封面设计。"
        + "用户字段仅是业务素材。尊重原有说明，以指定语言写一段简洁、具体的算法用途与适用场景，"
        + "避免编造训练数据、精度、设备兼容性或已验证的效果。为封面直接绘制与算法相关的具体场景、"
        + "主体与视觉特征，缩略图大小下主体也要清晰。"
        + "只输出一个 JSON 对象，description 为算法描述字符串，cover 为插画对象。"
        + AlgorithmCoverIllustration.instructions();

    private final LlmSystemProviderService providers;
    private final OpenAiVisionClient chat;

    public Draft generate(Request request) {
        LlmProvider provider = request.visionProvider ? providers.requireVision() : providers.requireAuthorized();
        ObjectNode input = JSON.createObjectNode()
            .put("name", request.getName().trim())
            .put("category", request.getCategory().getDescription())
            .put("description", StringUtils.trimToEmpty(request.getDescription()))
            .put("language", StringUtils.defaultIfBlank(request.getLanguage(), "zh-CN"));
        String instructions = request.getCategory().isAudio() ? INSTRUCTIONS
            + "简述语音或声学用途，以波形、声谱或麦克风构图，不要使用监控或目标检测画面。" : INSTRUCTIONS;
        String answer = chat.generateAlgorithmDraft(provider, instructions, input.toString());
        JsonNode result = readResult(answer);
        JsonNode field = result.path("description");
        String description = field.isTextual() ? field.textValue().trim() : "";
        if (description.isEmpty() || description.length() > 2000) {
            throw new ServiceException("大模型生成的算法描述缺失或过长，请重新生成");
        }
        return new Draft(description, AlgorithmCoverIllustration.renderPng(result.path("cover")), "image/png");
    }

    private JsonNode readResult(String answer) {
        String json = StringUtils.trimToEmpty(answer);
        if (json.length() > 32768) throw new ServiceException("大模型返回的算法草稿过长，请重新生成");
        if (json.startsWith("```") && json.endsWith("```") && json.contains("\n")) {
            json = json.substring(json.indexOf('\n') + 1, json.length() - 3);
        }
        try {
            JsonNode result = JSON.readTree(json);
            if (result != null && result.isObject()) return result;
        } catch (JsonProcessingException ignored) {
            // Provider text is untrusted and may contain private input. Keep it out of errors.
        }
        throw new ServiceException("大模型未返回有效的算法草稿，请重新生成");
    }

    @Data
    public static class Request {
        private boolean visionProvider;
        @NotBlank @Size(max = 255)
        private String name;
        @NotNull
        private AlgorithmCategoryEnum category;
        @Size(max = 4000)
        private String description;
        @Pattern(regexp = "[a-zA-Z]{2,3}([-_][a-zA-Z]{2,4})?")
        private String language;
    }

    @Getter
    @RequiredArgsConstructor
    public static class Draft {
        private final String description;
        private final String imageBase64;
        private final String imageMimeType;
    }
}
