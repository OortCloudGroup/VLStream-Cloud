package com.ruoyi.vlstream.test.vlstream.cloudai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.vlstream.test.vlstream.pojo.entity.LlmProvider;
import com.ruoyi.vlstream.test.vlstream.service.JevDecisionClient;
import com.ruoyi.vlstream.test.vlstream.service.LlmReviewManagementService;
import com.ruoyi.vlstream.test.vlstream.service.ModelArtifactObjectStore;
import com.ruoyi.vlstream.test.vlstream.service.VisionCapabilities;
import com.ruoyi.vlstream.test.vlstream.service.OpenAiVisionClient;
import org.apache.commons.lang3.StringUtils;

import java.util.*;

/** A linear graph. The incoming edge belongs to its destination, not to a model ID. */
public final class CloudDetectionPlan {
    public String operationId;
    public Integer revision;
    public boolean legacyBinding;
    public String name;
    public List<String> cameras;
    @com.fasterxml.jackson.annotation.JsonIgnore public Long nodeId;
    public boolean enabled;
    @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
    public String detectionMode;
    public double sampleFps = 1;
    public int preSeconds = 5;
    public int postSeconds = 10;
    public List<Step> steps;

    public static final class Step {
        public String kind;
        public String modelName; // For display on read. Always replaced from the trusted catalogue on save.
        public String when;
        public Boolean alert;
        public Long modelId;
        public Long providerId;
        public String annotationType; // Catalogue is authoritative, including on edits.
        public Double minAreaRatio;
        public JsonNode lineCrossing;
        public List<Integer> classes = Collections.emptyList();
        public Double confidence;
        public int reportInterval = 30;
        public String prompt;
        // Absent on original single-model nodes. The incoming edge and alarm belong to the node.
        public List<Step> models;
        public String match;

        List<Step> members() {
            return models == null ? Collections.singletonList(this) : models;
        }

        String incomingRule() {
            return StringUtils.defaultIfEmpty(when, "ALWAYS");
        }
    }

    static final int MAX_STEPS = 32;
    private static final Set<String> KINDS = new HashSet<>(Arrays.asList("SMALL", "VISION", "MULTIMODAL", "JEV"));

    static String kind(LlmProvider p) {
        if (JevDecisionClient.supports(p)) return "JEV";
        if (!VisionCapabilities.supported(VisionCapabilities.mode(p))) return null;
        return p.isVisionProvider() ? "VISION" : "MULTIMODAL";
    }

    static String providerIdentity(LlmProvider provider) {
        return ModelArtifactObjectStore.hash(provider.getBaseUrl() + "\n" + provider.getModelName());
    }

    static boolean requiresReview(JsonNode plan) {
        for (JsonNode step : plan.path("steps"))
            if (!"SMALL".equals(step.path("kind").asText())) return true;
        return false;
    }

    static void checkReview(boolean allowed) {
        if (!allowed) throw new ServiceException("大模型节点需要大模型复核权限", 403);
    }

    static void checkOperation(String id) {
        if (id == null || !id.matches("[a-f0-9]{8}(-[a-f0-9]{4}){3}-[a-f0-9]{12}"))
            throw new ServiceException("请提供有效的操作编号");
    }

    /** Validate the graph before resolving cameras, probing resources or retrieving credentials. */
    CloudAiConfiguration validate(boolean editing, boolean canReview) {
        checkOperation(operationId);
        if (legacyBinding && !editing) throw new ServiceException("请选择需要转为流程的原配置");
        if (StringUtils.isBlank(name) || name.length() > 100) throw new ServiceException("请填写 1 至 100 字的流程名称");
        if (steps == null || steps.isEmpty() || steps.size() > MAX_STEPS) throw new ServiceException("请添加 1 至 32 个检测节点");
        if (cameras == null || cameras.isEmpty() || cameras.size() > (editing ? 1 : 20)
                || cameras.stream().anyMatch(StringUtils::isBlank)) throw new ServiceException("请选择有效的视频源");
        if (detectionMode != null && !"REALTIME".equals(detectionMode) && !"COMPLETE".equals(detectionMode))
            throw new ServiceException("请选择有效的检测模式");
        if (!Double.isFinite(sampleFps) || sampleFps < 0.2 || sampleFps > 30 || preSeconds < 0 || preSeconds > 60
                || postSeconds < 1 || postSeconds > 120) throw new ServiceException("检测频率或录像时长无效");
        return validateSteps(canReview);
    }

    CloudAiConfiguration validateSteps(boolean canReview) {
        CloudAiConfiguration gpu = new CloudAiConfiguration();
        gpu.enabled = enabled;
        gpu.cameras = cameras;
        // The server selects an eligible GPU after validating all requested weights.
        gpu.sampleFps = sampleFps;
        gpu.preSeconds = preSeconds;
        gpu.postSeconds = postSeconds;
        Set<Long> weights = new HashSet<>();
        for (Step node : steps) {
            if (node == null || !KINDS.contains(node.kind) || node.members().isEmpty()
                    || node.match != null && !Arrays.asList("ANY", "ALL").contains(node.match)
                    || node.when != null && !Arrays.asList("HIT", "ALWAYS").contains(node.when)
                    || node.reportInterval < 1 || node.reportInterval > 86400)
                throw new ServiceException("请核对节点类型、模型、连线、告警间隔及命中方式");
            Set<Long> ids = new HashSet<>();
            for (Step step : node.members()) {
                if (step == null || !node.kind.equals(step.kind) || node.models != null && step.models != null)
                    throw new ServiceException("同一节点只能选择同类模型");
                if (!ids.add("SMALL".equals(step.kind) ? step.modelId : step.providerId))
                    throw new ServiceException("同一节点不能重复选择同一模型");
                if (step.lineCrossing != null && !step.lineCrossing.isNull()
                        && (node != steps.get(0) || !"SMALL".equals(step.kind) || cameras == null || cameras.size() != 1))
                    throw new ServiceException("请在单台摄像机的首个目标检测节点画线或画区域");
                if (step.when != null && !"ALWAYS".equals(step.when) && !"HIT".equals(step.when))
                    throw new ServiceException("请选择命中后继续或始终继续");
                if (step.confidence != null && (!Double.isFinite(step.confidence) || step.confidence < 0.01 || step.confidence > 1)
                        || step.reportInterval < 1 || step.reportInterval > 86400)
                    throw new ServiceException("置信度须为 1% 至 100%，告警间隔须为 1 至 86400 秒");
                if ("SMALL".equals(step.kind)) {
                    if (step.modelId == null || step.modelId == Long.MIN_VALUE || step.providerId != null)
                        throw new ServiceException("请选择小模型");
                    if (step.minAreaRatio != null && (!Double.isFinite(step.minAreaRatio) || step.minAreaRatio < 0 || step.minAreaRatio > 1))
                        throw new ServiceException("最小画面占比须在 0% 至 100% 之间");
                    if (weights.add(step.modelId)) {
                        CloudAiConfiguration.ModelRule rule = new CloudAiConfiguration.ModelRule();
                        rule.modelId = step.modelId;
                        gpu.models.add(rule);
                    }
                } else {
                    checkReview(canReview);
                    if (step.providerId == null || step.modelId != null || StringUtils.isBlank(step.prompt)
                            || step.prompt.length() > OpenAiVisionClient.MAX_CONDITION_LENGTH)
                        throw new ServiceException("请选择大模型并填写 1 至 " + OpenAiVisionClient.MAX_CONDITION_LENGTH + " 字的判断条件");
                }
            }
        }
        if (weights.size() > 16) throw new ServiceException("每台 GPU 最多使用 16 个不同的小模型");
        return gpu;
    }

    ObjectNode freeze(JsonNode gpu, LlmReviewManagementService providers) {
        ObjectNode plan = JsonNodeFactory.instance.objectNode().put("name", name.trim()).put("sampleFps", sampleFps)
            .put("preSeconds", preSeconds).put("postSeconds", postSeconds);
        Map<String, JsonNode> models = new HashMap<>();
        if (gpu != null) {
            if (gpu.hasNonNull("nodeId"))
                plan.put("nodeId", gpu.path("nodeId").asText()).put("nodeName", gpu.path("nodeName").asText());
            for (JsonNode model : gpu.path("models")) models.put(model.path("modelId").asText(), model);
            plan.set("weights", gpu.path("models"));
        }
        Map<Long, LlmProvider> selected = new HashMap<>();
        ArrayNode frozen = plan.putArray("steps");
        for (int i = 0; i < steps.size(); i++) {
            Step node = steps.get(i);
            ArrayNode members = frozen.arrayNode();
            for (Step step : node.members()) {
                boolean small = "SMALL".equals(step.kind);
                ObjectNode item = members.addObject().put("kind", step.kind)
                    .put("when", i == 0 ? "ALWAYS" : i == 1 && CloudPassageRules.tracked(plan) ? "HIT" : node.incomingRule())
                    .put("alert", node.alert == null ? i == steps.size() - 1 : node.alert)
                    .put("reportInterval", node.reportInterval)
                    .put("confidence", step.confidence == null ? (small ? 0.5 : 0.8) : step.confidence);
                if (small) {
                    String id = String.valueOf(step.modelId);
                    JsonNode model = models.get(id);
                    if (model == null) throw new ServiceException("小模型未通过校验");
                    String type = model.path("annotationType").asText("object_detection");
                    item.put("modelId", id).put("modelName", model.path("name").asText()).put("annotationType", type);
                    if (CloudModelCatalog.segmentation(type))
                        item.put("minAreaRatio", step.minAreaRatio == null ? 0.01 : step.minAreaRatio);
                    Set<Integer> classes = new TreeSet<>();
                    if (step.lineCrossing != null && !step.lineCrossing.isNull()) {
                        if (i != 0 || !"object_detection".equals(type) || !step.lineCrossing.isObject())
                            throw new ServiceException("只能在第一个节点的目标检测小模型上画线或画区域");
                        ObjectNode raw = (ObjectNode) step.lineCrossing.deepCopy();
                        // Whole-frame alerts would bypass the trigger. Geometry owns its own target classes.
                        ObjectNode rule = CloudPassageRules.validate(raw.put("keepAlerts", false), model.path("labels"));
                        boolean triggers = rule.has("ax");
                        for (JsonNode zone : rule.path("zones")) triggers |= zone.path("alerts").asBoolean();
                        if (!triggers && (steps.size() > 1 || item.path("alert").asBoolean()))
                            throw new ServiceException("请至少选择一个区域触发流程，或绘制计数线");
                        for (JsonNode zone : rule.path("zones")) if (zone.hasNonNull("campus"))
                            ((ObjectNode) zone).put("campusEvent", CloudCampusRules.valueOf(zone.path("campus").asText()).event);
                        if (node.members().size() == 1) {
                            plan.set("lineCrossing", rule);
                            plan.set("labels", model.path("labels"));
                        } else {
                            item.set("lineCrossing", rule);
                        }
                    } else if (step.classes != null) for (Integer category : step.classes) {
                        if (category == null || !model.path("labels").has(category.toString()))
                            throw new ServiceException("检测类别不属于所选小模型");
                        classes.add(category);
                    }
                    ArrayNode ids = item.putArray("classes");
                    classes.forEach(ids::add);
                } else {
                    LlmProvider p = selected.computeIfAbsent(step.providerId, providers::requireAvailable);
                    if (p == null || !step.kind.equals(kind(p))) throw new ServiceException("模型能力与检测节点不匹配，请重新选择");
                    item.put("providerId", String.valueOf(step.providerId)).put("modelName", p.getModelName())
                        .put("inputMode", VisionCapabilities.mode(p)).put("providerIdentity", providerIdentity(p))
                        .put("prompt", step.prompt.trim());
                }
            }
            ObjectNode first = (ObjectNode) members.get(0);
            // Keep the first model as the legacy projection for event and list readers.
            if (members.size() == 1) frozen.add(first);
            else {
                ObjectNode group = first.deepCopy();
                group.put("match", "ALL".equals(node.match) ? "ALL" : "ANY").set("models", members);
                frozen.add(group);
            }
        }
        return plan;
    }

    static ObjectNode publicPlan(JsonNode source) {
        ObjectNode plan = ((ObjectNode) source).deepCopy();
        if (plan.has("lineCrossing")) {
            ObjectNode first = (ObjectNode) plan.path("steps").get(0);
            first.set("lineCrossing", plan.remove("lineCrossing"));
            if (first.has("models")) ((ObjectNode) first.path("models").get(0)).set("lineCrossing", first.get("lineCrossing"));
        }
        plan.remove(Arrays.asList("weights", "nodeName", "nodeId", "labels"));
        for (JsonNode step : plan.path("steps")) {
            ((ObjectNode) step).remove("providerIdentity");
            for (JsonNode member : step.path("models")) ((ObjectNode) member).remove("providerIdentity");
        }
        return plan;
    }
}
