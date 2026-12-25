package com.ruoyi.vlstream.test.vlstream.cloudai;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.ruoyi.common.exception.ServiceException;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

@Tag("dev")
class CloudDeviceEventsTest {
    @Test
    void cameraAndAudioEventsUseTheSameBoundedDeviceIdentity() {
        ObjectNode camera = new ObjectMapper().createObjectNode().put("protocol", "GB28181")
            .put("deviceRowId", "123").put("deviceId", "34020000001320000001:34020000001320000002");
        assertEquals("GB28181:123", CloudDeviceEvents.eventDeviceId(camera));
        camera.put("protocol", "VLSTREAM");
        assertThrows(ServiceException.class, () -> CloudDeviceEvents.eventDeviceId(camera));
        camera.put("deviceId", "CAM-123");
        assertEquals("CAM-123", CloudDeviceEvents.eventDeviceId(camera));
        camera.remove("deviceId");
        assertThrows(ServiceException.class, () -> CloudDeviceEvents.eventDeviceId(camera));
    }
}
