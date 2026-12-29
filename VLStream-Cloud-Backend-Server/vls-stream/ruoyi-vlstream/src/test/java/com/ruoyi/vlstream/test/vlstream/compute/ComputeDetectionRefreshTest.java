package com.ruoyi.vlstream.test.vlstream.compute;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;

import java.util.Date;

import static org.mockito.Mockito.*;

@Tag("dev")
class ComputeDetectionRefreshTest {
    @Test void reuseVerifiedResultsBackOffOnFailureAndRecheckAfterLock() {
        SingleConnectionDataSource db = new SingleConnectionDataSource("jdbc:h2:mem:gpu_check", "sa", "", true);
        try {
            ComputeNodeService nodes = mock(ComputeNodeService.class);
            ComputeHealthRefreshService health = new ComputeHealthRefreshService(null, nodes,
                new DataSourceTransactionManager(db));
            ComputeNode node = new ComputeNode();
            node.setId(7L);
            node.setEnabled(true);
            node.setResourceScope("PRIVATE");
            node.setProvider("self");
            node.setBillingType("FREE");
            node.setProbeState("READY");
            node.setProbeTime(new Date(System.currentTimeMillis() - 120000));
            when(nodes.lockServer(7L)).thenReturn(node);
            health.refreshForDetection(node, n -> true);
            verifyNoInteractions(nodes);

            // A training-only result cannot attest the detector. Do not keep probing a failed GPU.
            health.refreshForDetection(node, n -> false);
            verify(nodes).probeOwn(7L);
            node.setProbeState("ERROR");
            node.setProbeTime(new Date());
            health.refreshForDetection(node, n -> false);
            verify(nodes, times(1)).lockServer(7L);

            node.setProbeTime(new Date(0));
            when(nodes.lockServer(7L)).thenAnswer(invocation -> {
                node.setProbeTime(new Date());
                node.setProbeState("READY");
                return node;
            });
            health.refreshForDetection(node, n -> true);
            verify(nodes, times(2)).lockServer(7L);
            verify(nodes, times(1)).probeOwn(7L);
        } finally {
            db.destroy();
        }
    }
}
