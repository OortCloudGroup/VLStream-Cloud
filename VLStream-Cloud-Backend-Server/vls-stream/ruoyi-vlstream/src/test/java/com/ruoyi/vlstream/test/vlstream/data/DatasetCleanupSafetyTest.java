package com.ruoyi.vlstream.test.vlstream.data;
import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.common.helper.TenantContextHolder;
import org.junit.jupiter.api.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import static org.junit.jupiter.api.Assertions.*;
@Tag("dev")
class DatasetCleanupSafetyTest {
    @Test void staleAssistantNameStopsBeforeCreatingCleanupIntent() {
        DriverManagerDataSource source = new DriverManagerDataSource("jdbc:h2:mem:assistant_delete_guard;MODE=MySQL;DB_CLOSE_DELAY=-1", "sa", "");
        JdbcTemplate jdbc = new JdbcTemplate(source);
        jdbc.execute("CREATE TABLE IF NOT EXISTS vls_algorithm_annotation(id BIGINT PRIMARY KEY,tenant_id VARCHAR(64),annotation_name VARCHAR(100),dataset_path VARCHAR(256),is_deleted INT)");
        jdbc.update("MERGE INTO vls_algorithm_annotation KEY(id) VALUES(1,'tenant-a','new name',NULL,0)");
        DatasetCleanupService service = new DatasetCleanupService(jdbc, new DataSourceTransactionManager(source), null, null, null, null, null, null);
        TenantContextHolder.setTenantId("tenant-a");
        try {
            ServiceException stale = assertThrows(ServiceException.class, () -> service.delete(1L, "old name"));
            assertEquals(409, stale.getCode().intValue());
            assertEquals(Integer.valueOf(0), jdbc.queryForObject("SELECT is_deleted FROM vls_algorithm_annotation WHERE id=1", Integer.class));
        } finally { TenantContextHolder.clear(); }
    }
    @Test void neverTreatsModelsAsDatasetFiles() {
        for(String name:new String[]{"best.pt","best.onnx","best.om","best.rknn","model.bin","unknown","custom.py","RUN_TRAINING.py"}) assertFalse(DatasetRemoteCleanup.datasetFile(name));
        assertTrue(DatasetRemoteCleanup.datasetFile("image.png")); assertTrue(DatasetRemoteCleanup.datasetFile("dataset.yaml"));
        assertTrue(DatasetRemoteCleanup.datasetFile("run_training.py")); assertTrue(DatasetRemoteCleanup.datasetFile("four_task_runtime.py"));
    }
    @Test void requiresExactPositiveProjectRoot() {
        assertThrows(IllegalArgumentException.class,()->DatasetRemoteCleanup.root(null));
        assertThrows(IllegalArgumentException.class,()->DatasetRemoteCleanup.root(0L));
        assertTrue(DatasetRemoteCleanup.root(123L).endsWith("/vls/annotation_123"));
    }
    @Test void rejectsUnknownBucketAndTraversal() {
        assertThrows(RuntimeException.class,()->DatasetCleanupService.key("http://host/other/a.png","images"));
        assertThrows(RuntimeException.class,()->DatasetCleanupService.key("../a.png","images"));
        assertEquals("a.png",DatasetCleanupService.key("http://host/images/a.png?expired=yes","images"));
    }
}
