package com.ruoyi.vlstream.test.vlstream.cloudai;

import com.ruoyi.common.exception.ServiceException;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import java.util.Collections;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@Tag("dev")
class CloudWorkersExecutionScopeTest {
    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final CloudAiService ai = mock(CloudAiService.class);
    private final CloudDeviceService device = mock(CloudDeviceService.class);
    private final CloudAiWorker aiWorker = new CloudAiWorker(jdbc, ai, null, null, null, null, null, null, null, null);
    private final CloudDeviceWorker deviceWorker = new CloudDeviceWorker(jdbc, device, null, null, null, null, null, null, null, null, null);

    @Test void scanBeforeTheExecutionEnvironmentIsAssignedSkipsTheTickInsteadOfFailing() {
        when(ai.executionScope()).thenThrow(new ServiceException("云端检测执行环境标识未配置"));
        when(device.executionScope()).thenThrow(new ServiceException("云端检测执行环境标识未配置"));
        // The first ticks run before the catalog service assigns the environment; they must wait, not throw.
        aiWorker.scan();
        deviceWorker.scan();
        verifyNoInteractions(jdbc);
    }

    @Test void scanWithAnAssignedScopeQueriesPendingWorkOnce() {
        when(ai.executionScope()).thenReturn("vm:single");
        when(device.executionScope()).thenReturn("vm:single");
        doReturn(Collections.emptyList()).when(jdbc).queryForList(contains("FROM vls_cloud_ai_run"), eq(String.class), eq("vm:single"), anyLong());
        doReturn(Collections.emptyList()).when(jdbc).queryForList(contains("FROM vls_cloud_device_run"), eq(String.class), eq("vm:single"), anyLong());
        aiWorker.scan();
        deviceWorker.scan();
        verify(ai).executionScope();
        verify(device).executionScope();
        verify(jdbc).queryForList(contains("FROM vls_cloud_ai_run"), eq(String.class), eq("vm:single"), anyLong());
        verify(jdbc).queryForList(contains("FROM vls_cloud_device_run"), eq(String.class), eq("vm:single"), anyLong());
    }
}
