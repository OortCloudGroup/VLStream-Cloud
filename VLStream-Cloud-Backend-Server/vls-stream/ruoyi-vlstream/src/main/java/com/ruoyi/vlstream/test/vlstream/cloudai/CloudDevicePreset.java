package com.ruoyi.vlstream.test.vlstream.cloudai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.vlstream.test.vlstream.compute.ComputeNode;
import java.io.IOException;

/** Fixed system model for continuous detection. Persisted model IDs are positive. */
final class CloudDevicePreset {
    static final long MODEL_ID = 0L;
    static final String ALGORITHM_ID = "preset:coco-detect";
    private static final String FILENAME = "yolov8m.pt";
    private static final String CHECK_REQUIRED = "当前 GPU 的预置人车模型暂不可用";

    private CloudDevicePreset() {}

    // Only the category contract belongs to the catalogue. The selected GPU must attest the actual file.
    static ObjectNode definition(ObjectMapper json) {
        String[] names = ("person,bicycle,car,motorcycle,airplane,bus,train,truck,boat,traffic light,fire hydrant,"
            + "stop sign,parking meter,bench,bird,cat,dog,horse,sheep,cow,elephant,bear,zebra,giraffe,backpack,"
            + "umbrella,handbag,tie,suitcase,frisbee,skis,snowboard,sports ball,kite,baseball bat,baseball glove,"
            + "skateboard,surfboard,tennis racket,bottle,wine glass,cup,fork,knife,spoon,bowl,banana,apple,sandwich,"
            + "orange,broccoli,carrot,hot dog,pizza,donut,cake,chair,couch,potted plant,bed,dining table,toilet,tv,"
            + "laptop,mouse,remote,keyboard,cell phone,microwave,oven,toaster,sink,refrigerator,book,clock,vase,"
            + "scissors,teddy bear,hair drier,toothbrush").split(",");
        ObjectNode model = identity(json).put("source", "PRESET").put("annotationType", "object_detection").put("available", true);
        ObjectNode labels = model.putObject("labels");
        for (int i = 0; i < names.length; i++) labels.put(Integer.toString(i), names[i]);
        return model;
    }

    static ObjectNode choice(ObjectMapper json, ComputeNode node) {
        try {
            ObjectNode model = snapshot(json, node);
            model.remove("sha256");
            model.remove("size");
            model.put("available", true);
            return model;
        } catch (ServiceException e) {
            ObjectNode model = identity(json);
            model.put("available", false);
            model.put("reason", CHECK_REQUIRED);
            return model;
        }
    }

    static ObjectNode snapshot(ObjectMapper json, ComputeNode node) {
        if (!node.isEnabled() || !"READY".equals(node.getProbeState()) || node.getProbeJson() == null)
            throw new ServiceException(CHECK_REQUIRED);
        JsonNode proof;
        try {
            proof = json.readTree(node.getProbeJson());
        } catch (IOException e) {
            throw new ServiceException(CHECK_REQUIRED);
        }
        if (proof == null || proof.path("contractVersion").asInt() != 1 || !proof.path("ready").asBoolean()
                || !"8.3.240".equals(proof.path("ultralytics").asText())) throw new ServiceException(CHECK_REQUIRED);
        JsonNode preset = proof.path("detectPreset");
        if (!FILENAME.equals(preset.path("filename").asText()) || !validArtifact(preset))
            throw new ServiceException(CHECK_REQUIRED);
        ObjectNode model = identity(json);
        model.set("sha256", preset.get("sha256"));
        model.set("size", preset.get("size"));
        model.set("labels", preset.get("labels").deepCopy());
        return model;
    }

    static boolean validArtifact(JsonNode model) {
        JsonNode labels = model.path("labels");
        if (!model.path("sha256").asText().matches("[a-f0-9]{64}") || !model.path("size").isIntegralNumber()
                || model.path("size").asLong() <= 0 || model.path("size").asLong() > 1024L * 1024 * 1024
                || !labels.isObject() || labels.size() != 80 || !"person".equals(labels.path("0").asText())
                || !"car".equals(labels.path("2").asText())) return false;
        for (int i = 0; i < 80; i++) {
            JsonNode label = labels.path(Integer.toString(i));
            if (!label.isTextual() || label.textValue().trim().isEmpty() || label.textValue().length() > 100) return false;
        }
        return true;
    }

    private static ObjectNode identity(ObjectMapper json) {
        ObjectNode model = json.createObjectNode();
        model.put("modelId", Long.toString(MODEL_ID));
        model.put("algorithmId", ALGORITHM_ID);
        model.put("name", "通用目标检测（含人、车）");
        model.put("version", 1);
        model.put("systemPreset", true);
        return model;
    }
}
