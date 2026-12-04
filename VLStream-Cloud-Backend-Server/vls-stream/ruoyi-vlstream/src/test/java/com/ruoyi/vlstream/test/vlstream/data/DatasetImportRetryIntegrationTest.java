package com.ruoyi.vlstream.test.vlstream.data;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.extension.spring.MybatisSqlSessionFactoryBean;
import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.common.helper.TenantContextHolder;
import com.ruoyi.vlstream.test.vlstream.mapper.DatasetImportJobMapper;
import com.ruoyi.vlstream.test.vlstream.mapper.DatasetVersionMapper;
import com.ruoyi.vlstream.test.vlstream.mapper.VlsAlgorithmAnnotationMapper;
import org.apache.ibatis.session.SqlSessionFactory;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.sql.Connection;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

/** Runs the original service, tenant filters, project locks and job mapper against private in-memory tables. */
@Tag("dev")
class DatasetImportRetryIntegrationTest {
    private JdbcTemplate jdbc;
    private DatasetUploadService uploads;
    private TransactionTemplate transaction;
    private String previousTenant;
    private Connection keeper;

    @BeforeEach
    void setUp() throws Exception {
        previousTenant = TenantContextHolder.getTenantId();
        TenantContextHolder.setTenantId("owner");
        JdbcDataSource source = new JdbcDataSource();
        source.setURL("jdbc:h2:mem:import_retry_" + UUID.randomUUID() + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE");
        keeper = source.getConnection();
        jdbc = new JdbcTemplate(source);
        String migration = new String(Files.readAllBytes(Paths.get("../ruoyi-admin/src/main/resources/db/migration/mainline/"
            + "V1_2_0_013__dataset_sources_resumable_imports.sql")), StandardCharsets.UTF_8);
        String jobTable = migration.substring(migration.indexOf("CREATE TABLE vls_dataset_import_job"));
        jdbc.execute(jobTable.substring(0, jobTable.indexOf(") ENGINE=") + 1));
        jdbc.execute("ALTER TABLE vls_dataset_import_job ADD COLUMN progress_message VARCHAR(300) DEFAULT ''");
        jdbc.execute(new String(Files.readAllBytes(Paths.get("../ruoyi-admin/src/main/resources/db/migration/mainline/"
            + "V1_2_0_089__dataset_import_retry_revision.sql")), StandardCharsets.UTF_8));
        jdbc.execute("CREATE TABLE vls_algorithm_annotation (id BIGINT PRIMARY KEY, tenant_id VARCHAR(64),"
            + "annotation_name VARCHAR(100), annotation_type VARCHAR(40), dataset_path VARCHAR(100), total_count INT, annotated_count INT,"
            + "annotation_status INT, progress INT, annotation_rules TEXT, remark VARCHAR(255), project_code VARCHAR(50), project_type VARCHAR(50),"
            + "create_user VARCHAR(64), create_dept VARCHAR(64), create_time TIMESTAMP, update_user VARCHAR(64), update_time TIMESTAMP,"
            + "status INT DEFAULT 1, is_deleted INT DEFAULT 0)");
        jdbc.execute("CREATE TABLE vls_dataset_cleanup (annotation_id BIGINT, tenant_id VARCHAR(64), cleanup_state VARCHAR(24))");
        jdbc.update("INSERT INTO vls_algorithm_annotation (id, tenant_id, annotation_name) VALUES (10, 'owner', 'Retry fixture')");
        MybatisConfiguration config = new MybatisConfiguration();
        config.setMapUnderscoreToCamelCase(true);
        MybatisSqlSessionFactoryBean factory = new MybatisSqlSessionFactoryBean();
        factory.setDataSource(source);
        factory.setConfiguration(config);
        SqlSessionFactory built = factory.getObject();
        built.getConfiguration().addMapper(DatasetImportJobMapper.class);
        built.getConfiguration().addMapper(VlsAlgorithmAnnotationMapper.class);
        built.getConfiguration().addMapper(DatasetVersionMapper.class);
        SqlSessionTemplate session = new SqlSessionTemplate(built);
        DataManagementService projects = new DataManagementService(session.getMapper(VlsAlgorithmAnnotationMapper.class),
            null, null, null, session.getMapper(DatasetVersionMapper.class), null, null);
        uploads = new DatasetUploadService(session.getMapper(DatasetImportJobMapper.class), projects, null, null);
        transaction = new TransactionTemplate(new DataSourceTransactionManager(source));
    }

    @AfterEach
    void tearDown() throws Exception {
        TenantContextHolder.setTenantId(previousTenant);
        if (keeper != null) keeper.close();
    }

    private void insert(long id, String state, boolean expired) {
        jdbc.update("INSERT INTO vls_dataset_import_job (id, tenant_id, dataset_id, import_type, filename, job_state,"
                + " imported_files, skipped_files, failed_files, error_message, heartbeat_at, expires_at)"
                + " VALUES (?, 'owner', 10, 'local', 'samples.zip', ?, ?, 1, 1, 'previous error', CURRENT_TIMESTAMP, ?)",
            id, state, "PARTIAL".equals(state) ? 2 : 0, Timestamp.from(Instant.now().plusSeconds(expired ? -3600 : 3600)));
    }

    private void retry(long id) {
        transaction.executeWithoutResult(status -> uploads.retry(id));
    }

    @Test
    void confirmedCancellationBindsStateAndAttemptUnderTheJobLock() {
        insert(109,"QUEUED",false);
        jdbc.update("UPDATE vls_dataset_import_job SET import_type='s3-file',retry_revision=2 WHERE id=109");
        assertThrows(ServiceException.class, () -> transaction.executeWithoutResult(tx -> uploads.cancel(109L,"QUEUED",1)));
        assertThrows(ServiceException.class, () -> transaction.executeWithoutResult(tx -> uploads.cancel(109L,"UPLOADING",2)));
        assertEquals("QUEUED",uploads.get(109L).getJobState());
        jdbc.execute("CREATE TABLE IF NOT EXISTS vls_dataset_upload_part (job_id BIGINT)");
        transaction.executeWithoutResult(tx -> uploads.cancel(109L,"QUEUED",2));
        assertEquals("CANCELLED",uploads.get(109L).getJobState());
    }

    @Test
    void failedAndPartialRequeueTheSameRowAndKeepPriorCountsUntilWorkerFinishes() {
        insert(101, "FAILED", false);
        insert(102, "PARTIAL", false);
        for (long id : new long[] {101, 102}) {
            retry(id);
            DatasetImportJob job = uploads.get(id);
            assertEquals("QUEUED", job.getJobState());
            assertEquals(1, job.getRetryRevision().intValue());
            assertEquals("samples.zip", job.getFilename());
            assertEquals(id == 101 ? 0 : 2, job.getImportedFiles().intValue());
            assertEquals(1, job.getSkippedFiles().intValue());
            assertEquals(1, job.getFailedFiles().intValue());
            assertEquals("", job.getErrorMessage());
            assertNull(job.getHeartbeatAt());
            assertThrows(ServiceException.class, () -> retry(id));
        }
        assertEquals(2, jdbc.queryForObject("SELECT COUNT(*) FROM vls_dataset_import_job", Integer.class));
    }

    @Test
    void expiredAndCompletedJobsKeepTheirOriginalState() {
        insert(201, "FAILED", true);
        insert(202, "COMPLETED", false);
        assertTrue(assertThrows(ServiceException.class, () -> retry(201)).getMessage().contains("过期"));
        assertTrue(assertThrows(ServiceException.class, () -> retry(202)).getMessage().contains("仅失败或部分成功"));
        assertEquals("FAILED", uploads.get(201L).getJobState());
        assertEquals("previous error", uploads.get(201L).getErrorMessage());
        assertEquals("COMPLETED", uploads.get(202L).getJobState());
        insert(203, "FAILED", false);
        Integer preview = uploads.get(203L).getRetryRevision();
        jdbc.update("UPDATE vls_dataset_import_job SET expires_at=CURRENT_TIMESTAMP WHERE id=203");
        assertThrows(ServiceException.class, () -> transaction.executeWithoutResult(s -> uploads.retry(203L, preview)));
        assertEquals("FAILED", uploads.get(203L).getJobState());
        assertEquals(0, uploads.get(203L).getRetryRevision().intValue());
    }

    @Test
    void foreignTenantAndProjectUnderCleanupCannotMutateTheOriginalJob() {
        insert(301, "PARTIAL", false);
        TenantContextHolder.setTenantId("other");
        assertTrue(assertThrows(ServiceException.class, () -> retry(301)).getMessage().contains("无权访问"));
        TenantContextHolder.setTenantId("owner");
        jdbc.update("INSERT INTO vls_dataset_cleanup VALUES (10, 'owner', 'RUNNING')");
        assertThrows(ServiceException.class, () -> retry(301));
        assertEquals("PARTIAL", jdbc.queryForObject("SELECT job_state FROM vls_dataset_import_job WHERE id=301", String.class));
    }

    @Test
    void twoConfirmedPreviewsEnqueueOnceAndTheStalePreviewCannotRetryASecondFailure() throws Exception {
        insert(401, "FAILED", false);
        final int preview = uploads.get(401L).getRetryRevision();
        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch ready = new CountDownLatch(2), go = new CountDownLatch(1);
        java.util.concurrent.Callable<Boolean> request = () -> {
            TenantContextHolder.setTenantId("owner");
            try {
                ready.countDown();
                if (!go.await(5, TimeUnit.SECONDS)) throw new AssertionError("Parallel retry did not start");
                transaction.executeWithoutResult(s -> uploads.retry(401L, preview));
                return true;
            } catch (ServiceException rejected) {
                assertTrue(rejected.getMessage().contains("重试过") || rejected.getMessage().contains("仅失败或部分成功"));
                return false;
            } finally { TenantContextHolder.setTenantId(null); }
        };
        try {
            Future<Boolean> first = pool.submit(request), second = pool.submit(request);
            assertTrue(ready.await(5, TimeUnit.SECONDS));
            go.countDown();
            assertNotEquals(first.get(10, TimeUnit.SECONDS), second.get(10, TimeUnit.SECONDS));
        } finally { pool.shutdownNow(); }
        assertEquals("QUEUED", uploads.get(401L).getJobState());
        assertEquals(1, uploads.get(401L).getRetryRevision().intValue());

        // Supply the next terminal state directly in this private database. No worker or scheduler is started.
        jdbc.update("UPDATE vls_dataset_import_job SET job_state='FAILED' WHERE id=401");
        assertThrows(ServiceException.class, () -> transaction.executeWithoutResult(s -> uploads.retry(401L, preview)));
        assertEquals("FAILED", uploads.get(401L).getJobState());
        assertEquals(1, uploads.get(401L).getRetryRevision().intValue());
        transaction.executeWithoutResult(s -> uploads.retry(401L, 1));
        assertEquals(2, uploads.get(401L).getRetryRevision().intValue());
    }
}
