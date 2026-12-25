package com.ruoyi.framework.interceptor;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

@Tag("dev")
class PlusWebInvokeTimeInterceptorTest {
    @Test
    void neverReadCameraFramesOrSpeechTicketsForDebugLogs() {
        assertTrue(PlusWebInvokeTimeInterceptor.isSensitiveRequest("/api/vls/assistant/video-square/analyze", null));
        assertTrue(PlusWebInvokeTimeInterceptor.isSensitiveRequest("/vls/assistant/video-square/speech", null));
        assertTrue(PlusWebInvokeTimeInterceptor.isSensitiveRequest("/vls/assistant/video-square/alert", null));
        assertTrue(PlusWebInvokeTimeInterceptor.isSensitiveRequest("/vls/assistant/history/id/messages", null));
        assertTrue(PlusWebInvokeTimeInterceptor.isSensitiveRequest("/context/encoded", "/vls/assistant/history/{id}/messages"));
        assertFalse(PlusWebInvokeTimeInterceptor.isSensitiveRequest("/context/encoded", null));
        assertTrue(PlusWebInvokeTimeInterceptor.isSensitiveRequest("/context/encoded", "/vls/assistant/video-square/analyze"));
    }
}
