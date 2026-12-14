package com.ruoyi.vlstream.test.vlstream.compute;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

@Tag("dev")
class RunValidationMetricsTest {
    @Test void onlyPersistsAvailableNumericScores() throws Exception {
        ObjectMapper json = new ObjectMapper();
        JsonNode raw = json.readTree("{\"precision\":0,\"map50\":0.91,\"map\":-1,\"miou\":1.5,\"recall\":\"0.4\",\"other\":0.77}");
        JsonNode scores = json.readTree(CloudTrainingWorker.validationMetrics(raw));
        assertEquals(2, scores.size());
        assertEquals(0, scores.path("precision").asDouble());
        assertEquals(.91, scores.path("map50").asDouble());
        assertNull(CloudTrainingWorker.validationMetrics(json.createObjectNode()));
        assertNull(CloudTrainingWorker.validationMetrics(null));
    }
}
