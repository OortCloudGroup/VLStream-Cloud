package com.ruoyi.vlstream.test.vlstream.cloudai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.vlstream.test.vlstream.config.VlsLlmReviewProperties;
import com.ruoyi.vlstream.test.vlstream.service.LlmReviewManagementService;
import lombok.RequiredArgsConstructor;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Service;

import java.util.*;

/** The device result is immutable input. Only the ordered cloud suffix is editable. */
@Service
@RequiredArgsConstructor
public class DeviceReviewPlans {
    private final ObjectMapper json;
    private final org.springframework.jdbc.core.JdbcTemplate jdbc;
    private final CloudDeviceService devices;
    private final LlmReviewManagementService providers;
    private final VlsLlmReviewProperties properties;

    public String scope() { return devices.executionScope(); }

    public String freeze(String modelId, String name, JsonNode body) {
        if (!Boolean.TRUE.equals(properties.getEnabled())) throw new ServiceException("当前环境未启用复核服务");
        if (body == null || !body.isObject() || !body.path("steps").isArray() || body.path("steps").isEmpty()
                || body.path("steps").size() >= CloudDetectionPlan.MAX_STEPS
                || body.has("deviceAlert") && !body.path("deviceAlert").isBoolean())
            throw new ServiceException("设备小模型后请配置 1 至 31 个云端复核节点");
        CloudDetectionPlan input = new CloudDetectionPlan();
        input.name = StringUtils.defaultIfBlank(name, modelId);
        input.cameras = Collections.emptyList();
        input.steps = new ArrayList<>();
        try {
            for (JsonNode step : body.path("steps")) input.steps.add(json.treeToValue(step, CloudDetectionPlan.Step.class));
        } catch (Exception invalid) { throw new ServiceException("复核步骤的格式不正确"); }
        CloudAiConfiguration gpu = input.validateSteps(true);
        ObjectNode weights = gpu.models.isEmpty() ? null : devices.reviewWeights(gpu);
        ObjectNode flow = input.freeze(weights, providers);
        flow.remove(Arrays.asList("nodeName","nodeId","weights","preSeconds","postSeconds","sampleFps"));
        flow.put("configuredAt", System.currentTimeMillis()).put("deviceModelId", modelId).put("deviceAlert", body.path("deviceAlert").asBoolean(false))
            .put("actor", CloudAiService.actor()).put("executionScope", devices.executionScope());
        JsonNode first = flow.path("steps").get(0);
        ((ObjectNode)first).put("when", input.steps.get(0).incomingRule());
        for (JsonNode member : first.path("models")) ((ObjectNode)member).put("when", first.path("when").asText());
        if (weights != null) {
            weights.remove(Arrays.asList("cameras","description"));
            flow.set("gpu", weights);
        }
        return flow.toString();
    }

    public JsonNode read(String frozen) { return devices.read(frozen); }

    public void track(com.ruoyi.vlstream.test.vlstream.pojo.entity.LlmReviewTask task, String frozen) {
        JsonNode flow = read(frozen);
        JsonNode event = read(task.getEventPayloadJson());
        if (!flow.path("deviceModelId").equals(event.path("deviceModelId")))
            throw new ServiceException("设备上报与复核起点不符");
        ArrayNode trace = json.createArrayNode();
        ObjectNode first = trace.addObject().put("kind", "SMALL").put("device", true).put("hit", true)
            .put("modelName", flow.path("name").asText()).put("modelId", flow.path("deviceModelId").asText())
            .put("reason", StringUtils.left(event.path("eventType").asText() + " " + event.path("description").asText(""), 240));
        JsonNode confidence = event.path("mqttPayload").path("confidence");
        if (confidence.isNumber() && confidence.asDouble() >= 0 && confidence.asDouble() <= 1)
            first.set("confidence", confidence);
        jdbc.update("INSERT INTO vls_device_review_execution(task_id,tenant_id,execution_scope,flow_json,trace_json,phase)"
            + " VALUES(?,?,?,?,?,'READY')", task.getId(), task.getTenantId(), flow.path("executionScope").asText(), frozen, trace.toString());
    }

    public ObjectNode forDisplay(String value) {
        if (value == null) return null;
        ObjectNode frozen = CloudDetectionPlan.publicPlan(devices.read(value));
        ObjectNode result = json.createObjectNode().put("deviceAlert", frozen.path("deviceAlert").asBoolean());
        ArrayNode steps = result.putArray("steps");
        for (JsonNode node : frozen.path("steps")) {
            ((ObjectNode)node).remove(Arrays.asList("inputMode","reportInterval"));
            for (JsonNode member : node.path("models")) ((ObjectNode)member).remove(Arrays.asList("inputMode", "reportInterval"));
            steps.add(node);
        }
        return result;
    }
}
