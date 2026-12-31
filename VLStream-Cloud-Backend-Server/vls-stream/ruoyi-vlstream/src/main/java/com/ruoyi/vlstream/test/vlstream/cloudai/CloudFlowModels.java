package com.ruoyi.vlstream.test.vlstream.cloudai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.vlstream.test.vlstream.pojo.entity.LlmProvider;
import com.ruoyi.vlstream.test.vlstream.service.JevDecisionClient;
import com.ruoyi.vlstream.test.vlstream.service.LlmReviewManagementService;
import com.ruoyi.vlstream.test.vlstream.service.OpenAiVisionClient;
import com.ruoyi.vlstream.test.vlstream.service.VisionCapabilities;
import lombok.RequiredArgsConstructor;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Service;

import java.util.List;

/** The only side of the flow protocol that has access to model credentials. */
@Service
@RequiredArgsConstructor
public class CloudFlowModels {
    private final LlmReviewManagementService providers;
    private final OpenAiVisionClient client;
    private final JevDecisionClient jev;

    static LlmProvider resolve(LlmReviewManagementService providers, JsonNode step) {
        LlmProvider p = providers.requireAvailable(step.path("providerId").asLong());
        if (p == null || !step.path("kind").asText().equals(CloudDetectionPlan.kind(p))
                || !step.path("providerIdentity").asText().equals(CloudDetectionPlan.providerIdentity(p))
                || !step.path("inputMode").asText().equals(VisionCapabilities.mode(p)))
            throw new ServiceException("检测模型、地址或能力已变更，请重新配置流程");
        return p;
    }

    // Select a live member for reader cadence only. Each call still verifies its own frozen identity.
    static LlmProvider cadenceProvider(LlmReviewManagementService providers, JsonNode node) {
        for (JsonNode model : FlowNode.members(node)) {
            try {
                return resolve(providers, model);
            } catch (ServiceException unavailable) {
                if (!node.has("models")) throw unavailable;
            }
        }
        throw new ServiceException("当前节点暂无可用模型");
    }

    static boolean accepts(JsonNode step, JsonNode previous) {
        return previous.isEmpty() || "ALWAYS".equals(step.path("when").asText())
            || previous.get(previous.size() - 1).path("hit").asBoolean();
    }

    static ObjectNode summary(JsonNode step, OpenAiVisionClient.VisionDecision decision) {
        if (decision == null || decision.getConfidence() == null) throw new ServiceException("模型未返回有效概率");
        double confidence = decision.getConfidence().doubleValue();
        if (!Double.isFinite(confidence) || confidence < 0 || confidence > 1)
            throw new ServiceException("模型返回的概率无效");
        boolean jev = "JEV".equals(step.path("kind").asText());
        boolean affirmative = "CONFIRMED".equals(decision.getDecision());
        boolean conflict = !jev && affirmative
            && VisualCondition.contradicts(step.path("prompt").asText(), decision.getReason());
        boolean hit = (jev || affirmative && !conflict) && confidence >= step.path("confidence").asDouble();
        String reason = StringUtils.defaultString(decision.getReason());
        if (conflict) reason = "判断与画面依据矛盾，结果不确定。" + reason;
        return JsonNodeFactory.instance.objectNode().put("kind", step.path("kind").asText())
            .put("modelName", step.path("modelName").asText()).put("hit", hit).put("confidence", confidence)
            .put("threshold", step.path("confidence").asDouble()).put("alert", step.path("alert").asBoolean())
            .put("when", step.path("when").asText())
            .put("uncertain", !jev && (conflict || "UNCERTAIN".equals(decision.getDecision()) || confidence < step.path("confidence").asDouble()))
            .put("reason", StringUtils.left(reason, 240));
    }

    public ObjectNode evaluate(JsonNode step, ArrayNode previous, List<byte[]> frames, byte[] clip) {
        if (!accepts(step, previous)) throw new ServiceException("未满足节点执行条件");
        if ((frames == null || frames.isEmpty()) && (clip == null || clip.length == 0)) throw new ServiceException("当前画面不可用");
        LlmProvider p = resolve(providers, step);
        p.setTimeoutSeconds(60);
        OpenAiVisionClient.VisionDecision decision;
        if ("JEV".equals(step.path("kind").asText())) {
            if (frames == null || frames.isEmpty()) throw new ServiceException("缺少当前画面");
            decision = jev.decide(p, step.path("prompt").asText(), frames.get(frames.size() - 1), previous);
        } else {
            boolean video = "VIDEO".equals(step.path("inputMode").asText()) && clip != null && clip.length > 0;
            if (!video && (frames == null || frames.isEmpty())) throw new ServiceException("缺少当前画面");
            String prompt = VisualCondition.prompt(step.path("prompt").asText(),
                video ? "无声短片" : frames.size() == 1 ? "单帧画面" : "按时间排序的多张画面", previous, video && p.isVisionProvider());
            decision = video ? client.reviewLiveVideo(p, prompt, clip) : client.review(p, prompt, frames);
        }
        resolve(providers, step);
        return summary(step, decision);
    }
}
