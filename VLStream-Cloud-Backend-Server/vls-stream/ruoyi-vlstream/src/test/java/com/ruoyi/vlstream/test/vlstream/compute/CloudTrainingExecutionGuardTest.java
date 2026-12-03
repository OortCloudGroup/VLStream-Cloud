package com.ruoyi.vlstream.test.vlstream.compute;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.vlstream.test.vlstream.enums.AlgorithmTrainingStatusEnum;
import com.ruoyi.vlstream.test.vlstream.pojo.entity.AlgorithmTraining;
import com.ruoyi.vlstream.test.vlstream.service.RemoteTrainingService;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@Tag("dev")
class CloudTrainingExecutionGuardTest {
    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final CloudTrainingService service = new CloudTrainingService(jdbc, null, null, null, null, null, null, new ObjectMapper());

    @Test void retrainingRequiresTheDisplayedRunAndSavedOutputFromThatRun() {
        Map<String,Object> task = new HashMap<>();
        task.put("config_params", "{\"cloudJobId\":\"last\"}");
        task.put("train_status", "completed");
        task.put("model_output_path", "run/last/best.pt");
        when(jdbc.queryForMap(contains("FOR UPDATE"), eq("tenant"), eq(17L))).thenReturn(task);
        assertTrue(assertThrows(ServiceException.class, () -> service.verifyPreviewedRun("tenant", 17L, "older")).getMessage().contains("轮次已变化"));
        assertTrue(assertThrows(ServiceException.class, () -> service.verifyPreviewedRun("tenant", 17L, "last")).getMessage().contains("尚未保存"));
        when(jdbc.queryForList(contains("BINARY model_path"), eq("tenant"), eq(17L), eq("run/last/best.pt")))
            .thenReturn(Collections.singletonList(Collections.singletonMap("id", 19L)));
        assertDoesNotThrow(() -> service.verifyPreviewedRun("tenant", 17L, "last"));
    }

    @Test void freshDraftAcceptsOnlyAnEmptyPriorExecution() {
        when(jdbc.queryForMap(contains("FOR UPDATE"), eq("tenant"), eq(3L))).thenReturn(Collections.singletonMap("train_status", "pending"));
        assertDoesNotThrow(() -> service.verifyPreviewedRun("tenant", 3L, ""));
        assertThrows(ServiceException.class, () -> service.verifyPreviewedRun("tenant", 3L, "unrelated"));
    }

    @Test void stoppingTheWrongRunNeverTouchesTheQueueAndProgressIdentifiesTheRealRun() {
        CloudTrainingService runs = spy(service);
        AlgorithmTraining task = new AlgorithmTraining();
        task.setId(17L); task.setTrainStatus(AlgorithmTrainingStatusEnum.stop);
        CloudTrainingJob current = new CloudTrainingJob();
        current.setId("active"); current.setJobState("CANCELLED"); current.setCancelRequested(true);
        doReturn(current).when(runs).current(task);
        assertThrows(ServiceException.class, () -> runs.stop(task, "older"));
        verifyNoInteractions(jdbc);
        RemoteTrainingService.TrainingProgress progress = runs.progress(task);
        assertEquals("active", progress.getExecutionId());
        assertEquals("CANCELLED", progress.getExecutionState());
        assertEquals(Boolean.TRUE, progress.getCancelRequested());
    }
}
