package com.ruoyi.vlstream.test.vlstream.cloudai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;

/** Translate an authorized WVP source into the exact device reference recorded on events. */
public final class AssistantEventDeviceId {
    private AssistantEventDeviceId() {
    }

    public static String fromDirectorySource(JsonNode source) {
        ObjectNode camera = JsonNodeFactory.instance.objectNode();
        camera.put("protocol", source.path("protocol").asText());
        camera.put("deviceRowId", source.path("rowId").asText());
        camera.put("deviceId", source.path("deviceId").asText(""));
        return CloudAiEvents.eventDeviceId(camera);
    }
}
