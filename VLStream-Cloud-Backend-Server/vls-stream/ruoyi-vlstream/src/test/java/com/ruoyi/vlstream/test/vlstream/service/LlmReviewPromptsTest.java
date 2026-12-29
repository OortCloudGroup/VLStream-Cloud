package com.ruoyi.vlstream.test.vlstream.service;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

@Tag("dev")
class LlmReviewPromptsTest {
    @Test void timeSensitiveEvidenceDependsOnAlgorithmAndModel() {
        assertEquals("VIDEO", LlmReviewPrompts.evidence("未戴安全帽", true, false));
        assertEquals("VIDEO", LlmReviewPrompts.evidence("车辆逆行", true, false));
        assertEquals("VIDEO", LlmReviewPrompts.evidence("打架斗殴", true, false));
        assertEquals("FRAMES", LlmReviewPrompts.evidence("人员摔倒", false, false));
        assertEquals("TRACK_VIDEO", LlmReviewPrompts.evidence("人员离岗", true, false));
        assertEquals("TRACK_FRAMES", LlmReviewPrompts.evidence("区域检测", false, true));
    }
}
