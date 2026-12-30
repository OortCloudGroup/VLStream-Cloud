package com.ruoyi.vlstream.test.vlstream.compute;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.*;

@Tag("dev")
class ComputeTaskDirectoryTest {
    private final JdbcTemplate jdbc = new JdbcTemplate(new DriverManagerDataSource(
        "jdbc:h2:mem:task_servers_" + UUID.randomUUID() + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1", "sa", ""));
    private final ConfiguredComputeRegistry registry = mock(ConfiguredComputeRegistry.class);
    private final ComputeNodeOwnershipService ownership = mock(ComputeNodeOwnershipService.class);
    private final CompanyComputeOfferService company = new CompanyComputeOfferService(jdbc, null);
    private final ComputeTaskDirectory directory = new ComputeTaskDirectory(jdbc, registry, ownership, company, null);

    @BeforeEach void setup() {
        jdbc.execute("CREATE TABLE vls_compute_node(id BIGINT PRIMARY KEY,name VARCHAR,tenant_id VARCHAR,"
            + "resource_scope VARCHAR,management_owner_subject VARCHAR,provider VARCHAR DEFAULT 'ssh',"
            + "provider_instance_id VARCHAR,enabled INT DEFAULT 1,public_instance_key VARCHAR,"
            + "scheduling_mode VARCHAR DEFAULT 'INSTANCE_EXCLUSIVE',gpu_index INT DEFAULT 0,"
            + "provider_gpu_amount INT,power_checked_at TIMESTAMP,capacity_state VARCHAR,capacity_checked_at TIMESTAMP,"
            + "probe_time TIMESTAMP,probe_json TEXT)");
        jdbc.execute("CREATE TABLE vls_company_compute_offer(node_id BIGINT,provider VARCHAR,provider_instance_id VARCHAR,published INT)");
        when(registry.canonicalId(anyLong())).thenAnswer(call -> call.getArgument(0));
        when(registry.canonicalId(99L)).thenReturn(-99L);
        when(registry.publishedNames()).thenReturn(Collections.singletonMap(-99L, "Configured"));
        when(ownership.viewer()).thenReturn("mine");
        when(ownership.legacyViewer()).thenReturn("my-legacy-id");
    }

    private void node(long id, String scope, String tenant, String owner) {
        jdbc.update("INSERT INTO vls_compute_node(id,name,resource_scope,tenant_id,management_owner_subject) VALUES(?,?,?,?,?)",
            id, "Server " + id, scope, tenant, owner);
    }

    @Test void taskDirectoryUsesPublishedSupplyAndOnlyMyEligiblePrivateNodes() {
        node(1, "PLATFORM", "other", "other");
        node(2, "PRIVATE", "a", "mine");
        node(3, "PRIVATE", "a", "my-legacy-id");
        node(4, "PRIVATE", "b", "mine");
        node(5, "PRIVATE", "a", "someone");
        node(6, "PRIVATE", "a", null);
        node(7, "COMPANY", "a", "mine");
        node(99, "PLATFORM", "a", "mine");
        for (long id = 10; id <= 14; id++) node(id, "PRIVATE", "a", "mine");
        jdbc.update("UPDATE vls_compute_node SET enabled=0 WHERE id=10");
        jdbc.update("UPDATE vls_compute_node SET public_instance_key='claimed' WHERE id=11");
        jdbc.update("UPDATE vls_compute_node SET provider='self' WHERE id=12");
        jdbc.update("UPDATE vls_compute_node SET provider_gpu_amount=0,power_checked_at=CURRENT_TIMESTAMP WHERE id=13");
        jdbc.update("UPDATE vls_compute_node SET capacity_state='UNAVAILABLE',capacity_checked_at=CURRENT_TIMESTAMP WHERE id=14");
        when(ownership.administrator()).thenReturn(true);
        Map<Long,String> result = directory.local("a", false);
        assertEquals(new HashSet<>(Arrays.asList(-99L, 1L, 2L, 3L)), result.keySet());
        assertEquals("Configured", result.get(-99L));
        when(ownership.legacyViewer()).thenReturn(null);
        assertFalse(directory.local("a", false).containsKey(3L));
        verify(registry, never()).published();
    }

    @Test void companyPublicationRequiresAValidLinkAndDoesNotDuplicateWorkUp() {
        node(21, "PLATFORM", "b", null);
        node(22, "PLATFORM", "b", null);
        node(23, "PLATFORM", "b", null);
        jdbc.update("UPDATE vls_compute_node SET provider_instance_id='linked'");
        jdbc.update("INSERT INTO vls_company_compute_offer VALUES(21,'ssh','linked',1),(22,'ssh','linked',0),(23,'ssh','different',1)");
        assertEquals(new HashSet<>(Arrays.asList(-99L, 21L)), directory.local("a", false).keySet());
        assertEquals(Collections.singleton(-99L), directory.local("a", true).keySet());
    }
}
