package com.ruoyi.vlstream.test.vlstream.cloudai;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.vlstream.test.vlstream.compute.ComputeNode;
import com.ruoyi.vlstream.test.vlstream.service.ModelArtifactObjectStore;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

@Tag("dev")
class CloudDevicePresetTest {
    private final ObjectMapper json = new ObjectMapper();

    private ObjectNode proof() {
        ObjectNode result = json.createObjectNode();
        result.put("contractVersion", 1).put("ready", true).put("ultralytics", "8.3.240");
        ObjectNode preset = result.putObject("detectPreset");
        preset.put("filename", "yolov8m.pt").put("sha256", ModelArtifactObjectStore.hash("preset"));
        preset.put("size", 52_000_000);
        ObjectNode labels = preset.putObject("labels");
        for (int i = 0; i < 80; i++) labels.put(String.valueOf(i), "class-" + i);
        labels.put("0", "person").put("2", "car");
        return result;
    }

    private ComputeNode ready(ObjectNode proof) {
        ComputeNode node = new ComputeNode();
        node.setEnabled(true);
        node.setProbeState("READY");
        node.setProbeJson(proof.toString());
        return node;
    }

    @Test void choicesExposeClassesWhileRunsFreezeTheVerifiedDigest() {
        ComputeNode node = ready(proof());
        ObjectNode choice = CloudDevicePreset.choice(json, node);
        assertTrue(choice.path("available").asBoolean());
        assertEquals("0", choice.path("modelId").textValue());
        assertEquals("person", choice.path("labels").path("0").textValue());
        assertFalse(choice.has("sha256"));
        ObjectNode fixed = CloudDevicePreset.snapshot(json, node);
        assertTrue(CloudDevicePreset.validArtifact(fixed));
        assertFalse(fixed.has("path"));
        assertEquals(52_000_000, fixed.path("size").asLong());
    }

    @Test void oldOrStaleEnvironmentCannotAdvertiseAUsablePreset() {
        ObjectNode legacy = proof();
        legacy.remove("detectPreset");
        assertFalse(CloudDevicePreset.choice(json, ready(legacy)).path("available").asBoolean());
        ComputeNode offline = ready(proof());
        offline.setProbeState("ERROR");
        assertThrows(ServiceException.class, () -> CloudDevicePreset.snapshot(json, offline));
        ObjectNode incomplete = proof();
        ((ObjectNode) incomplete.path("detectPreset").path("labels")).remove("4");
        assertThrows(ServiceException.class, () -> CloudDevicePreset.snapshot(json, ready(incomplete)));
        ObjectNode replaced = proof();
        ((ObjectNode) replaced.path("detectPreset")).put("filename", "other.pt");
        assertFalse(CloudDevicePreset.choice(json, ready(replaced)).path("available").asBoolean());
    }
}
