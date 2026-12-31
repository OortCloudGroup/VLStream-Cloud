package com.ruoyi.vlstream.test.vlstream.service;

import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import java.nio.file.Files;
import java.nio.file.Path;
import org.springframework.test.util.ReflectionTestUtils;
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

    private Path segment(Path pending, String id, long at) throws Exception {
        Path folder = Files.createDirectory(pending.resolve(id));
        Files.write(folder.resolve("ready"), Long.toString(at).getBytes(java.nio.charset.StandardCharsets.US_ASCII));
        return folder;
    }

    @Test
    void selectAfterWaitingForCapacityAndKeepTheInputStableAcrossAllSteps() throws Exception {
        try (VisionWindow window = new VisionWindow()) {
            ReflectionTestUtils.setField(window, "live", true);
            ReflectionTestUtils.setField(window, "realtime", true);
            ReflectionTestUtils.setField(window, "maxAgeMs", 7000);
            Path pending = Files.createDirectory(window.clipPath().getParent().resolve("segments"));
            long now = System.currentTimeMillis();
            Path first = segment(pending, "000000000001", now - 3000);
            assertTrue(window.ready());
            Files.move(first, pending.getParent().resolve("retired"));
            assertFalse(window.claimLatest());
            segment(pending, "000000000004", now);
            assertTrue(window.claimLatest());
            assertEquals(3, window.missed());
            assertEquals(0, window.waiting());
            segment(pending, "000000000008", now + 1);
            assertEquals(1, window.waiting());
            assertEquals(6, window.missed());
            assertEquals(now, window.capturedAt());
            window.consumed(7000);
            assertFalse(window.ready());
        }
    }

    @Test
    void realtimeDropsStalledCaptureAndOrderedInputKeepsItsHead() throws Exception {
        try (VisionWindow window = new VisionWindow()) {
            ReflectionTestUtils.setField(window, "live", true);
            ReflectionTestUtils.setField(window, "realtime", true);
            ReflectionTestUtils.setField(window, "maxAgeMs", 7000);
            Path pending = Files.createDirectory(window.clipPath().getParent().resolve("segments"));
            segment(pending, "000000000001", 1);
            assertFalse(window.claimLatest());
            assertFalse(window.ready());
            ReflectionTestUtils.setField(window, "realtime", false);
            segment(pending, "000000000002", 2);
            segment(pending, "000000000003", 3);
            assertTrue(window.ready());
            assertEquals(2, window.capturedAt());
            assertEquals(1, window.waiting());
        }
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
