package com.ruoyi.vlstream.test.vlstream.service;

import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

@Tag("dev")
class VisionWindowTest {
    @Test
    void explicitInterpreterWinsOtherwiseUseConfiguredMediaRuntime() {
        Map<String,String> env = new HashMap<>();
        env.put("PLATFORM_RECORDING_PYTHON", "/opt/recording-venv/bin/python");
        env.put("VLS_VISION_PYTHON", "  ");
        assertEquals("/opt/recording-venv/bin/python", VisionWindow.interpreter(env));
        env.put("VLS_VISION_PYTHON", "/opt/vision/bin/python");
        assertEquals("/opt/vision/bin/python", VisionWindow.interpreter(env));
    }

    @Test
    void earlyExitIsNeverMisreportedAsTimeout() {
        assertTrue(VisionWindow.exitReason(41).contains("依赖"));
        assertTrue(VisionWindow.exitReason(42).contains("打开视频流"));
        assertTrue(VisionWindow.exitReason(43).contains("解码"));
        assertTrue(VisionWindow.exitReason(44).contains("编码器"));
        assertTrue(VisionWindow.exitReason(45).contains("CameraRTC"));
        assertTrue(VisionWindow.exitReason(137).contains("137"));
        assertFalse(VisionWindow.exitReason(1).contains("超时"));
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "VLS_VISION_PYTHON", matches = ".+")
    void actualReaderReturnsSafeFailureWithoutLeakingTheSource() throws Exception {
        try (VisionWindow window = new VisionWindow()) {
            window.live(JsonNodeFactory.instance.objectNode().put("type", "RTSP")
                .put("url", "file:///private-test-address"), 7000);
            long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(15);
            while (window.alive() && System.nanoTime() < until) Thread.sleep(50);
            assertFalse(window.alive());
            assertEquals(VisionWindow.exitReason(42), window.exitReason());
        }
    }
}
