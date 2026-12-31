package com.ruoyi.vlstream.test.vlstream.cloudai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.ruoyi.common.exception.ServiceException;
import org.apache.commons.lang3.StringUtils;

import java.util.Collections;

/** Node edges consume a single decision. Sibling models see exactly the same prior nodes. */
final class FlowNode {
    private FlowNode() {}

    static Iterable<JsonNode> members(JsonNode node) {
        return node.has("models") ? node.path("models") : Collections.singletonList(node);
    }

    static JsonNode member(JsonNode node, int index) {
        if (node.has("models")) {
            if (index >= 0 && index < node.path("models").size()) return node.path("models").get(index);
        } else if (index == 0 && !node.isMissingNode()) return node;
        throw invalid();
    }

    static ObjectNode failure(JsonNode model) {
        return JsonNodeFactory.instance.objectNode().put("kind", model.path("kind").asText())
            .put("modelName", model.path("modelName").asText()).put("confidence", 0)
            .put("hit", false).put("failed", true).put("uncertain", true).put("reason", "调用失败，请检查模型和输入");
    }

    static ObjectNode combine(JsonNode node, ArrayNode results) {
        if (!node.has("models")) return (ObjectNode) results.get(0);
        if (results.isEmpty() || results.size() != node.path("models").size()) throw invalid();
        boolean all = "ALL".equals(node.path("match").asText());
        int hits = 0, firstHit = -1;
        boolean uncertain = false;
        for (int i = 0; i < results.size(); i++) {
            JsonNode value = results.get(i);
            if (value.path("hit").asBoolean()) {
                hits++;
                // For a tracked frame, attribute evidence to the model that caused the transition.
                if (firstHit == -1 || !results.get(firstHit).has("trigger") && value.has("trigger")) firstHit = i;
            }
            uncertain |= value.path("uncertain").asBoolean();
        }
        boolean hit = all ? hits == results.size() : hits > 0;
        int index = firstHit < 0 ? 0 : firstHit;
        ObjectNode result = ((ObjectNode)results.get(index)).deepCopy();
        result.put("hit", hit).put("uncertain", !hit && uncertain).put("modelIndex", index)
            .put("match", all ? "ALL" : "ANY").put("alert", node.path("alert").asBoolean())
            .put("when", node.path("when").asText())
            .put("reason", StringUtils.left(hits + "/" + results.size() + " 个模型命中 · " + result.path("reason").asText(), 240))
            .set("results", results);
        return result;
    }

    /** Rebuild all identities, scores and aggregation from the trusted snapshot at the worker boundary. */
    static ObjectNode verify(JsonNode node, JsonNode raw, JsonNode tracking) {
        ArrayNode checked = JsonNodeFactory.instance.arrayNode();
        boolean many = node.has("models");
        if (many && (!raw.path("results").isArray() || raw.path("results").size() != node.path("models").size())) throw invalid();
        int i = 0;
        for (JsonNode model : members(node)) {
            JsonNode value = many ? raw.path("results").get(i) : raw;
            double score = value.path("confidence").asDouble(-1);
            boolean hit = value.path("hit").asBoolean();
            JsonNode geometry = tracking == null ? null : CloudPassageRules.geometry(tracking, i);
            boolean triggered = geometry != null && geometry.isObject() && hit;
            JsonNode trigger = value.path("trigger");
            if (triggered != value.has("trigger")) throw invalid();
            boolean observed = triggered && trigger.path("observation").asBoolean();
            if (triggered) {
                CloudDeviceEvents.validateTrigger(geometry, trigger);
                if (observed) {
                    ObjectNode evidence = checked.objectNode();
                    evidence.putArray("detections");
                    evidence.set("observation", trigger);
                    CloudDeviceEvents.validateEvidence(geometry, evidence);
                }
            }
            if (!model.path("kind").equals(value.path("kind")) || !value.path("hit").isBoolean()
                    || !value.path("confidence").isNumber() || !Double.isFinite(score) || score < 0 || score > 1
                    || hit && (value.path("uncertain").asBoolean() || value.path("failed").asBoolean()
                    || !observed && score + 0.00001 < model.path("confidence").asDouble())) throw invalid();
            ObjectNode item = checked.addObject().put("kind", model.path("kind").asText())
                .put("modelName", model.path("modelName").asText()).put("hit", hit).put("confidence", score)
                .put("uncertain", value.path("uncertain").asBoolean() || value.path("failed").asBoolean())
                .put("when", node.path("when").asText()).put("threshold", model.path("confidence").asDouble())
                .put("alert", node.path("alert").asBoolean()).put("reason", StringUtils.left(value.path("reason").asText(""), 240));
            if (value.path("failed").asBoolean()) item.put("failed", true);
            if (triggered) item.set("trigger", trigger);
            i++;
        }
        ObjectNode result = combine(node, checked);
        if (tracking != null && (!result.path("hit").asBoolean() || !result.has("trigger")
                || !result.path("trigger").equals(raw.path("trigger")))) throw invalid();
        if (!raw.path("hit").equals(result.path("hit")) || many && raw.path("modelIndex").asInt(-1) != result.path("modelIndex").asInt())
            throw invalid();
        return result;
    }

    private static ServiceException invalid() { return new ServiceException("节点与模型结果不一致"); }
}
