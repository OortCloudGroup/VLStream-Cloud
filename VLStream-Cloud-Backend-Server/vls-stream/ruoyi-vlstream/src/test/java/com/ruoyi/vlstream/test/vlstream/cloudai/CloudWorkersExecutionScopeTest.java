package com.ruoyi.vlstream.test.vlstream.cloudai;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.vlstream.test.vlstream.compute.ComputeCatalogProperties;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import java.util.Collections;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@Tag("dev")
class CloudWorkersExecutionScopeTest {
    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final CloudAiService ai = mock(CloudAiService.class);
    private final CloudDeviceService device = mock(CloudDeviceService.class);
    private final ComputeCatalogProperties catalog = mock(ComputeCatalogProperties.class);
    private final CloudExecutionGuard guard = new CloudExecutionGuard(catalog);
    private final CloudAiWorker aiWorker = new CloudAiWorker(jdbc, ai, null, null, null, null, null, null, null, null, guard);
    private final CloudDeviceWorker deviceWorker = new CloudDeviceWorker(jdbc, device, null, null, null, null, null, null, null, null, null, guard);

    @Test void scanBeforeTheExecutionEnvironmentIsAssignedSkipsTheTickInsteadOfFailing() {
        when(ai.executionScope()).thenThrow(new ServiceException("云端检测执行环境标识未配置"));
        when(device.executionScope()).thenThrow(new ServiceException("云端检测执行环境标识未配置"));
        // The first ticks run before the catalog service assigns the environment; they must wait, not throw.
        aiWorker.scan();
        deviceWorker.scan();
        verifyNoInteractions(jdbc);
    }

    @Test void scanWithAnAssignedScopeQueriesPendingWorkOnce() {
        when(catalog.getEnvironmentId()).thenReturn("vm");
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
        verify(jdbc, never()).queryForList(contains("executionRevision"), eq(String.class), anyString(), anyLong());
    }

    @Test void sameNamedStandaloneScopeExcludesCatalogJobsAtSelectionAndClaim() {
        when(ai.executionScope()).thenReturn("localhost:multi");
        when(device.executionScope()).thenReturn("localhost:multi");
        when(jdbc.queryForList(anyString(), eq(String.class), eq("localhost:multi"), anyLong()))
            .thenReturn(Collections.singletonList("candidate"));
        aiWorker.scan();
        deviceWorker.scan();
        String filter = "JSON_EXTRACT(snapshot_json,'$.resource.executionRevision') IS NULL";
        verify(jdbc, times(2)).queryForList(contains(filter), eq(String.class), eq("localhost:multi"), anyLong());
        verify(jdbc, times(2)).update(contains(filter), anyString(), anyLong(), eq("candidate"), eq("localhost:multi"), anyLong());
    }

    @Test void privateJobsStillRunLocallyAndPlatformJobsRequireTheOriginalAssignment() {
        String scope = "localhost:multi";
        ObjectNode snapshot = new ObjectMapper().createObjectNode().put("executionScope", scope);
        ObjectNode resource = snapshot.putObject("resource").put("nodeId", "12");
        assertTrue(guard.allows(scope, snapshot));
        resource.put("executionRevision", 3).put("executionEnvironment", "localhost");
        assertFalse(guard.allows(scope, snapshot));
        when(catalog.getEnvironmentId()).thenReturn("localhost");
        assertTrue(guard.allows(scope, snapshot));
        resource.put("executionEnvironment", "other");
        assertFalse(guard.allows(scope, snapshot));
    }
}
