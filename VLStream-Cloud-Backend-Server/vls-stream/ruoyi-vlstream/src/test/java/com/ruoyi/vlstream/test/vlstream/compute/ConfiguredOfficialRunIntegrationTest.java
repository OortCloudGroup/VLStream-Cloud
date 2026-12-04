package com.ruoyi.vlstream.test.vlstream.compute;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.ruoyi.vlstream.test.vlstream.compute.billing.*;
import com.ruoyi.vlstream.test.vlstream.data.*;
import com.ruoyi.vlstream.test.vlstream.enums.AlgorithmCategoryEnum;
import com.ruoyi.vlstream.test.vlstream.enums.AlgorithmTrainingStatusEnum;
import com.ruoyi.vlstream.test.vlstream.mapper.VlsAlgorithmMapper;
import com.ruoyi.vlstream.test.vlstream.pojo.entity.*;
import com.ruoyi.vlstream.test.vlstream.service.*;
import java.math.BigDecimal;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import org.springframework.core.io.FileSystemResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.BeanPropertyRowMapper;
import org.springframework.jdbc.datasource.init.ScriptUtils;
import org.springframework.test.util.ReflectionTestUtils;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** No compute-node rows, real application journals/ownership, H2 and explicit supplier/wallet fixtures. */
@Tag("dev")
class ConfiguredOfficialRunIntegrationTest {
    static final String LEASE_SCOPE=String.join("", Collections.nCopies(64,"a"));
    ComputePaidRunIntegrationTest f;
    JdbcTemplate jdbc;
    ConfiguredComputeProperties properties;
    ConfiguredComputeProperties.Resource resource;
    ConfiguredComputeRegistry registry;
    ComputeNodeService nodes;
    ConfiguredPaidPowerService power;
    Instant started,stopped;

    @BeforeEach void setup() throws Exception {
        f=new ComputePaidRunIntegrationTest();f.setup();jdbc=f.jdbc;
        jdbc.update("DELETE FROM vls_compute_node");
        jdbc.execute("CREATE TABLE vls_compute_public_instance(instance_key VARCHAR(64) PRIMARY KEY,provider VARCHAR(20),account_scope VARCHAR(128),provider_instance_id VARCHAR(100),public_state VARCHAR(20) DEFAULT 'FREE',owner_subject VARCHAR(64),claim_id VARCHAR(36),generation BIGINT DEFAULT 0,workspace_dirty BOOLEAN DEFAULT FALSE)");
        jdbc.execute("ALTER TABLE vls_cloud_training_job ADD COLUMN public_instance_key VARCHAR(64)");
        Path root=Paths.get(System.getProperty("user.dir")).toAbsolutePath();
        while(root!=null&&!Files.exists(root.resolve("ruoyi-admin/src/main/resources/db/migration/mainline/V1_2_0_057__configured_official_power_outbox.sql")))root=root.getParent();
        assertNotNull(root);
        try(java.sql.Connection connection=jdbc.getDataSource().getConnection()){ScriptUtils.executeSqlScript(connection,new FileSystemResource(root.resolve("ruoyi-admin/src/main/resources/db/migration/mainline/V1_2_0_057__configured_official_power_outbox.sql").toFile()));}
        properties=new ConfiguredComputeProperties();resource=new ConfiguredComputeProperties.Resource();
        resource.setCode("official-autodl");resource.setProvider("autodl");resource.setNodeId(-6000L);resource.setName("Official fixture");resource.setGpuModel("RTX 6000D");
        resource.setInstanceId("pro-123456abcdef");resource.setAccountScope("official-fixture");resource.setTenantId("official-platform");
        resource.setHost("fixture.invalid");resource.setPort(22);resource.setUsername("root");resource.setPythonPath("/fixture/python");resource.setWorkDir("/fixture/vls-official/localhost");
        byte[] type="ssh-ed25519".getBytes(StandardCharsets.US_ASCII);ByteBuffer host=ByteBuffer.allocate(4+type.length+4+32);host.putInt(type.length).put(type).putInt(32).put(new byte[32]);resource.setHostKey(Base64.getEncoder().encodeToString(host.array()));
        resource.setPrivateKeyFile("C:/fixture/official_ed25519");resource.setPublicKeyFingerprint("SHA256:"+Base64.getEncoder().withoutPadding().encodeToString(new byte[32]));resource.setProviderApiToken("SYNTHETIC_OFFICIAL_API");
        ConfiguredComputeProperties.FixedPrice price=new ConfiguredComputeProperties.FixedPrice();price.setPerInstanceHour(new BigDecimal("13.00"));resource.setFixedPrice(price);properties.getResources().add(resource);
        registry=new ConfiguredComputeRegistry(properties,new ComputeTrustedSelfAssetsProperties(),f.json,jdbc);registry.initialize();
        nodes=new ComputeNodeService(jdbc,mock(ComputeCredentialCipher.class),mock(ComputeSsh.class),f.json);ReflectionTestUtils.setField(nodes,"configured",registry);
        ComputePublicInventoryService inventory=new ComputePublicInventoryService(jdbc);ComputePlatformAuthorization auth=mock(ComputePlatformAuthorization.class);when(auth.requireIdentity()).thenReturn(f.actor);
        ReflectionTestUtils.setField(inventory,"authorization",auth);ReflectionTestUtils.setField(nodes,"publicInventory",inventory);
        ComputeNodeOwnershipService ownership=mock(ComputeNodeOwnershipService.class);when(ownership.identity()).thenReturn(f.actor);ReflectionTestUtils.setField(nodes,"ownership",ownership);
        ReflectionTestUtils.setField(f.runs,"nodes",nodes);ReflectionTestUtils.setField(f.lifecycle,"nodes",nodes);
        f.properties.setMaximumHoldQuota("1000000");((ObjectNode)f.config.path("quota_per_currency_unit")).put("numerator","500000");
        when(f.supplier.status(any())).thenAnswer(call->{ComputePowerProvider.Snapshot value=new ComputePowerProvider.Snapshot(f.wallet.power,"AVAILABLE_HINT","FIXTURE_ONLY");value.chargeType="payg";value.gpuAmount=1;value.providerStartedAt=started;value.providerStoppedAt=stopped;if("STOPPED".equals(value.power))value.stoppedMode="AUTODL_PRO_PHYSICAL_STOPPED";return value;});
        doAnswer(call->{assertFalse(org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive());if("start".equals(call.getArgument(1))){started=Instant.now();f.wallet.power="RUNNING";}else{stopped=Instant.now();f.wallet.power="STOPPED";}return null;}).when(f.supplier).submit(any(),anyString(),anyString());
        installPower();
    }
    void installPower(){DefaultListableBeanFactory beans=new DefaultListableBeanFactory();beans.registerSingleton("supplier",f.supplier);power=new ConfiguredPaidPowerService(jdbc,registry,beans.getBeanProvider(ComputePowerProvider.class),f.ledger,f.settlements);ReflectionTestUtils.setField(f.runs,"configuredPower",power);ReflectionTestUtils.setField(f.lifecycle,"configuredPower",power);}
    @AfterEach void cleanup(){f.clear();}
    ComputeNode node(){return nodes.get(-6000L);}
    String accepted(){ComputePaidRunService.View quote=f.runs.quote(-6000L,f.payer,f.config);assertEquals("13.00",quote.getHourlyPrice());f.runs.accept(quote.getRunId(),f.payer);return quote.getRunId();}
    void queued(String id){f.runs.tick(id);f.runs.tick(id);assertEquals("STARTING",f.runs.get(id,f.payer).getState());}
    void running(String id){queued(id);f.runs.tick(id);assertEquals("RUNNING",f.runs.get(id,f.payer).getState());}
    void settle(String id){String usage=f.runs.get(id,f.payer).getUsageId();f.coordinator.tick(usage,f.lifecycle);for(String ref:jdbc.queryForList("SELECT merchant_charge_id FROM vls_compute_billing_slice",String.class))f.settlements.dispatch(ref);}
    void finish(String id){f.runs.stop(id,f.payer);f.runs.tick(id);f.runs.tick(id);settle(id);for(int i=0;i<5;i++)f.runs.tick(id);}

    ComputeExecutionCoordinator enableCentralLease() throws Exception {
        Path root=Paths.get(System.getProperty("user.dir")).toAbsolutePath();
        while(root!=null&&!Files.exists(root.resolve("ruoyi-admin/src/main/resources/db/migration/mainline/V1_2_0_079__paid_run_compute_execution_lease.sql")))root=root.getParent();
        assertNotNull(root);
        try(java.sql.Connection connection=jdbc.getDataSource().getConnection()) {
            ScriptUtils.executeSqlScript(connection,new FileSystemResource(root.resolve("ruoyi-admin/src/main/resources/db/migration/mainline/V1_2_0_079__paid_run_compute_execution_lease.sql").toFile()));
        }
        jdbc.execute("CREATE ALIAS GET_LOCK FOR 'com.ruoyi.vlstream.test.vlstream.compute.ConfiguredComputeIntegrationTest.acquireLock'");
        jdbc.execute("CREATE ALIAS RELEASE_LOCK FOR 'com.ruoyi.vlstream.test.vlstream.compute.ConfiguredComputeIntegrationTest.releaseLock'");
        for(String table:Arrays.asList("vls_cloud_ai_run","vls_cloud_device_run"))
            jdbc.execute("CREATE TABLE "+table+"(node_id BIGINT,state VARCHAR(32),snapshot_json TEXT)");
        jdbc.execute("ALTER TABLE vls_cloud_training_job ADD COLUMN options_json TEXT");
        jdbc.execute("CREATE TABLE vls_shared_training_workspace_cleanup(job_id CHAR(36) PRIMARY KEY)");
        resource.setExecutionRevision(1);
        registry.initialize();
        ComputeCatalogProperties catalog=mock(ComputeCatalogProperties.class);
        when(catalog.configured()).thenReturn(true);
        when(catalog.getEnvironmentId()).thenReturn("localhost");
        when(catalog.getMaximumAgeMillis()).thenReturn(60000L);
        ReflectionTestUtils.setField(registry,"catalogProperties",catalog);
        ReflectionTestUtils.setField(registry,"catalogFresh",true);
        ReflectionTestUtils.setField(registry,"catalogCheckedAt",System.currentTimeMillis());
        ComputeExecutionCoordinator leases=mock(ComputeExecutionCoordinator.class);
        when(leases.managed()).thenReturn(true);
        when(leases.scopeFingerprint()).thenReturn(LEASE_SCOPE);
        when(leases.acquire(any(ComputeNode.class),anyString())).thenReturn(true);
        ReflectionTestUtils.setField(f.runs,"executionCoordinator",leases);
        return leases;
    }

    @Test void occupiedOrUnreachableCentralLeaseNeverFundsAndCancellationQueuesTheOriginalRef() throws Exception {
        ComputeExecutionCoordinator leases=enableCentralLease();
        String id=accepted();
        assertEquals(-6000L,jdbc.queryForObject("SELECT central_lease_node_id FROM vls_compute_paid_run WHERE run_id=?",Long.class,id));
        assertEquals(id,jdbc.queryForObject("SELECT central_lease_root_run_id FROM vls_compute_paid_run WHERE run_id=?",String.class,id));
        assertEquals(0,f.wallet.holdPosts);
        when(leases.acquire(any(ComputeNode.class),eq("paid:"+id))).thenReturn(false)
            .thenThrow(new com.ruoyi.common.exception.ServiceException("fixture unavailable"));
        f.runs.tick(id);
        assertEquals("COMPUTE_LEASE_WAITING",f.runs.get(id,f.payer).getErrorCode());
        f.runs.tick(id);
        assertEquals("FUNDING",f.runs.get(id,f.payer).getState());
        assertEquals(0,f.wallet.holdPosts);
        verify(f.supplier,never()).submit(any(),anyString(),anyString());
        f.runs.stop(id,f.payer);
        assertEquals("CANCELLED",f.runs.get(id,f.payer).getState());
        f.runs.scanCentralReleases();
        f.runs.scanCentralReleases();
        verify(leases).enqueueRelease(-6000L,"paid:"+id,LEASE_SCOPE);
        assertNotNull(jdbc.queryForObject("SELECT central_lease_release_queued_ms FROM vls_compute_paid_run WHERE run_id=?",Long.class,id));
        assertEquals(0,f.wallet.holdPosts);
    }

    @Test void paidLeaseWaitsForPhysicalStopSettlementAndCleanWorkspace() throws Exception {
        ComputeExecutionCoordinator leases=enableCentralLease();
        String id=accepted();
        when(leases.acquire(any(ComputeNode.class),eq("paid:"+id))).thenAnswer(call->{
            assertEquals(0,f.wallet.holdPosts);
            assertFalse(org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive());
            return true;
        });
        running(id);
        assertNotNull(jdbc.queryForObject("SELECT central_lease_acquired_ms FROM vls_compute_paid_run WHERE run_id=?",Long.class,id));
        f.runs.scanCentralReleases();
        verify(leases,never()).enqueueRelease(anyLong(),anyString(),anyString());
        jdbc.update("UPDATE vls_compute_public_instance SET workspace_dirty=1");
        f.runs.stop(id,f.payer);
        f.runs.tick(id);f.runs.tick(id);
        assertEquals("STOPPED",f.wallet.power);
        assertTrue(f.wallet.remaining()>0);
        f.runs.scanCentralReleases();
        verify(leases,never()).enqueueRelease(anyLong(),anyString(),anyString());
        settle(id);for(int i=0;i<5;i++)f.runs.tick(id);
        assertEquals("COMPLETED",f.runs.get(id,f.payer).getState());
        assertEquals(0,f.wallet.remaining());
        f.runs.scanCentralReleases();
        verify(leases,never()).enqueueRelease(anyLong(),anyString(),anyString());
        jdbc.update("UPDATE vls_compute_public_instance SET workspace_dirty=0");
        doThrow(new IllegalStateException("fixture outbox write failed")).doNothing()
            .when(leases).enqueueRelease(-6000L,"paid:"+id,LEASE_SCOPE);
        f.runs.scanCentralReleases();
        assertNull(jdbc.queryForObject("SELECT central_lease_release_queued_ms FROM vls_compute_paid_run WHERE run_id=?",Long.class,id));
        assertEquals("OCCUPIED",nodes.publicInventory().read(node(),false).getPublicState());
        f.runs.scanCentralReleases();
        f.runs.scanCentralReleases();
        verify(leases,times(2)).enqueueRelease(-6000L,"paid:"+id,LEASE_SCOPE);
        assertEquals("FREE",nodes.publicInventory().read(node(),false).getPublicState());
        verify(leases).acquire(any(ComputeNode.class),eq("paid:"+id));
    }

    @Test void mysqlDatetimeObjectsAreNormalizedByTheDriversTypedTimestampInBothConsumers() throws Exception {
        java.time.LocalDateTime local=java.time.LocalDateTime.of(2026,11,9,4,18,56);
        java.sql.Timestamp typed=java.sql.Timestamp.valueOf(local);
        java.sql.ResultSet rows=mock(java.sql.ResultSet.class);java.sql.ResultSetMetaData metadata=mock(java.sql.ResultSetMetaData.class);
        when(rows.getMetaData()).thenReturn(metadata);when(metadata.getColumnCount()).thenReturn(2);
        when(metadata.getColumnLabel(1)).thenReturn("billing_start_at");when(metadata.getColumnLabel(2)).thenReturn("billing_end_at");
        when(rows.getObject(1)).thenReturn(local);when(rows.getObject(2)).thenReturn(local);
        when(rows.getTimestamp("billing_start_at")).thenReturn(typed);when(rows.getTimestamp("billing_end_at")).thenReturn(typed);
        Map<String,Object> raw=new org.springframework.jdbc.core.ColumnMapRowMapper().mapRow(rows,0);
        assertTrue(raw.get("billing_start_at") instanceof java.time.LocalDateTime);
        assertThrows(ClassCastException.class,()->{java.sql.Timestamp ignored=(java.sql.Timestamp)raw.get("billing_start_at");});
        JdbcTemplate mysql=mock(JdbcTemplate.class);
        when(mysql.queryForObject(anyString(),org.mockito.ArgumentMatchers.<org.springframework.jdbc.core.RowMapper<Map<String,Object>>>any(),eq("fixture-usage")))
            .thenAnswer(call->{org.springframework.jdbc.core.RowMapper<Map<String,Object>> mapper=call.getArgument(1);return mapper.mapRow(rows,0);});
        ReflectionTestUtils.setField(f.runs,"jdbc",mysql);ReflectionTestUtils.setField(power,"jdbc",mysql);
        for(Object consumer:new Object[]{f.runs,power}) {
            Map<String,Object> normalized=ReflectionTestUtils.invokeMethod(consumer,"usage","fixture-usage");
            assertSame(typed,normalized.get("billing_start_at"));assertSame(typed,normalized.get("billing_end_at"));
        }
    }
    @Test void recoveryDiagnosticsExcludeExceptionMessagesCausesAndFullStackTraces() {
        String id="diagnostic-fixture";JdbcTemplate unavailable=mock(JdbcTemplate.class);
        when(unavailable.update(contains("SET worker_lease_until_ms=?"),anyLong(),eq(id),anyLong())).thenReturn(1);
        ClassCastException failure=new ClassCastException("SENSITIVE_FIXTURE_BODY");failure.initCause(new IllegalStateException("SENSITIVE_FIXTURE_CAUSE"));
        failure.setStackTrace(new StackTraceElement[]{new StackTraceElement("com.ruoyi.vlstream.test.vlstream.compute.ConfiguredPaidPowerService","advance","ConfiguredPaidPowerService.java",134)});
        when(unavailable.queryForList(anyString(),eq(id))).thenAnswer(call->{throw failure;});ReflectionTestUtils.setField(f.runs,"jdbc",unavailable);
        ch.qos.logback.classic.Logger logger=(ch.qos.logback.classic.Logger)org.slf4j.LoggerFactory.getLogger(ComputePaidRunService.class);
        ch.qos.logback.core.read.ListAppender<ch.qos.logback.classic.spi.ILoggingEvent> messages=new ch.qos.logback.core.read.ListAppender<>();messages.start();logger.addAppender(messages);
        try {
            f.runs.tick(id);assertEquals(1,messages.list.size());
            ch.qos.logback.classic.spi.ILoggingEvent event=messages.list.get(0);String logged=event.getFormattedMessage();
            assertTrue(logged.contains("java.lang.ClassCastException"));assertTrue(logged.contains("ConfiguredPaidPowerService.advance:134"));
            assertFalse(logged.contains("SENSITIVE_FIXTURE"));assertNull(event.getThrowableProxy());
        } finally {logger.detachAppender(messages);messages.stop();}
    }
    @Test void officialBillingStartDoesNotPromoteFailedDynamicSshPreparationOrLeakItsException() throws Exception {
        String id=accepted();queued(id);
        AutoDlRuntimeSsh runtime=mock(AutoDlRuntimeSsh.class);when(runtime.dynamic(any())).thenReturn(true);
        doThrow(new java.io.IOException("TEST_ONLY_SSH_SECRET_NEVER_LOG")).when(runtime).prepare(eq(id),any());
        ReflectionTestUtils.setField(power,"runtimeSsh",runtime);
        ch.qos.logback.classic.Logger logger=(ch.qos.logback.classic.Logger)org.slf4j.LoggerFactory.getLogger(ConfiguredPaidPowerService.class);
        ch.qos.logback.core.read.ListAppender<ch.qos.logback.classic.spi.ILoggingEvent> messages=new ch.qos.logback.core.read.ListAppender<>();messages.start();logger.addAppender(messages);
        try {
            f.runs.tick(id);f.runs.tick(id);
            assertEquals("RUNNING",f.wallet.power);assertNotNull(jdbc.queryForObject("SELECT billing_start_at FROM vls_compute_usage",java.sql.Timestamp.class));
            assertEquals("STARTING",f.runs.get(id,f.payer).getState());assertEquals("SSH_PREPARATION_PENDING",f.runs.get(id,f.payer).getErrorCode());
            assertFalse(f.runs.trainingAvailable(node()));assertThrows(com.ruoyi.common.exception.ServiceException.class,()->f.runs.requireTraining(node()));
            assertEquals(2,messages.list.size());
            for(ch.qos.logback.classic.spi.ILoggingEvent event:messages.list) {
                String logged=event.getFormattedMessage();assertTrue(logged.contains("Official SSH preparation pending run="+id));
                assertTrue(logged.contains("diagnostic=UNKNOWN"));assertTrue(logged.contains("failureType=IO"));
                assertFalse(logged.contains("TEST_ONLY_SSH_SECRET"));assertNull(event.getThrowableProxy());
            }
            verify(f.supplier,times(1)).submit(any(),eq("start"),anyString());verify(f.supplier,never()).submit(any(),eq("stop"),anyString());
            assertEquals(0,f.wallet.capturePosts);assertEquals(0,f.wallet.releasePosts);
        } finally {logger.detachAppender(messages);messages.stop();}
    }
    @Test void onlySuccessfulDynamicSshPreparationPromotesTheOriginalOfficialStart() throws Exception {
        String id=accepted();queued(id);
        AutoDlRuntimeSsh runtime=mock(AutoDlRuntimeSsh.class);when(runtime.dynamic(any())).thenReturn(true);
        doThrow(new java.io.IOException("TEST_ONLY_SSH_PENDING")).when(runtime).prepare(eq(id),any());
        ReflectionTestUtils.setField(power,"runtimeSsh",runtime);f.runs.tick(id);
        java.sql.Timestamp billingStart=jdbc.queryForObject("SELECT billing_start_at FROM vls_compute_usage",java.sql.Timestamp.class);
        assertNotNull(billingStart);assertEquals("STARTING",f.runs.get(id,f.payer).getState());assertEquals("SSH_PREPARATION_PENDING",f.runs.get(id,f.payer).getErrorCode());
        doNothing().when(runtime).prepare(eq(id),any());f.runs.tick(id);
        assertEquals("RUNNING",f.runs.get(id,f.payer).getState());assertNull(f.runs.get(id,f.payer).getErrorCode());
        assertEquals(billingStart,jdbc.queryForObject("SELECT billing_start_at FROM vls_compute_usage",java.sql.Timestamp.class));
        assertEquals(0,jdbc.queryForObject("SELECT stop_requested FROM vls_compute_billing_session",Integer.class));
        verify(runtime,times(2)).prepare(eq(id),any());verify(f.supplier,times(1)).submit(any(),eq("start"),anyString());verify(f.supplier,never()).submit(any(),eq("stop"),anyString());
        assertEquals(0,f.wallet.capturePosts);assertEquals(0,f.wallet.releasePosts);
    }
    @Test void dynamicSshPreparationPastThirtySecondsQueuesOnlyTheOriginalPhysicalStop() throws Exception {
        String id=accepted();queued(id);
        AutoDlRuntimeSsh runtime=mock(AutoDlRuntimeSsh.class);when(runtime.dynamic(any())).thenReturn(true);
        doThrow(new java.io.IOException("TEST_ONLY_SSH_TIMEOUT")).when(runtime).prepare(eq(id),any());
        ReflectionTestUtils.setField(power,"runtimeSsh",runtime);f.runs.tick(id);
        assertEquals("STARTING",f.runs.get(id,f.payer).getState());
        jdbc.update("UPDATE vls_compute_usage SET billing_start_at=?",new java.sql.Timestamp(System.currentTimeMillis()-31000L));
        f.runs.tick(id);
        assertEquals("STOPPING",f.runs.get(id,f.payer).getState());
        assertEquals(1,jdbc.queryForObject("SELECT stop_requested FROM vls_compute_billing_session",Integer.class));
        assertEquals("SSH_PREPARATION_FAILED",jdbc.queryForObject("SELECT risk_code FROM vls_compute_billing_session",String.class));
        assertFalse(f.runs.trainingAvailable(node()));verify(f.supplier,never()).submit(any(),eq("stop"),anyString());
        for(int i=0;i<3;i++)f.runs.tick(id);
        assertEquals("STOPPED",f.wallet.power);assertNotNull(jdbc.queryForObject("SELECT billing_end_at FROM vls_compute_usage",java.sql.Timestamp.class));
        verify(f.supplier,times(1)).submit(any(),eq("start"),anyString());verify(f.supplier,times(1)).submit(any(),eq("stop"),anyString());
        assertEquals(0,f.wallet.capturePosts);
    }
    @Test void runningOfficialSshRecoveryClearsOnlyItsPendingDiagnostic() throws Exception {
        String id=accepted();running(id);
        AutoDlRuntimeSsh runtime=mock(AutoDlRuntimeSsh.class);when(runtime.dynamic(any())).thenReturn(true);
        doThrow(new java.io.IOException("TEST_ONLY_TRANSIENT_SSH_FAILURE")).when(runtime).prepare(eq(id),any());
        ReflectionTestUtils.setField(power,"runtimeSsh",runtime);f.runs.tick(id);
        assertEquals("RUNNING",f.runs.get(id,f.payer).getState());assertEquals("SSH_PREPARATION_PENDING",f.runs.get(id,f.payer).getErrorCode());
        doNothing().when(runtime).prepare(eq(id),any());f.runs.tick(id);
        assertEquals("RUNNING",f.runs.get(id,f.payer).getState());assertNull(f.runs.get(id,f.payer).getErrorCode());
        jdbc.update("UPDATE vls_compute_paid_run SET error_code='FUNDING_REQUIRES_REVIEW' WHERE run_id=?",id);f.runs.tick(id);
        assertEquals("RUNNING",f.runs.get(id,f.payer).getState());assertEquals("FUNDING_REQUIRES_REVIEW",f.runs.get(id,f.payer).getErrorCode());
        verify(runtime,times(3)).prepare(eq(id),any());verify(f.supplier,times(1)).submit(any(),eq("start"),anyString());verify(f.supplier,never()).submit(any(),eq("stop"),anyString());
        assertEquals(0,f.wallet.capturePosts);assertEquals(0,f.wallet.releasePosts);
    }

    @Test void sameMerchantNewLedgerCannotAcceptOldQuoteOrFreezeFunds() {
        String id=f.runs.quote(-6000L,f.payer,f.config).getRunId();
        f.properties.setBaseUrl("https://another-ledger.fixture.invalid");
        assertThrows(RuntimeException.class,()->f.runs.requireQuoteOrigin(id,f.payer));
        assertThrows(RuntimeException.class,()->f.runs.accept(id,f.payer));
        assertEquals(0,f.wallet.holdPosts);verify(f.supplier,never()).submit(any(),anyString(),anyString());
        assertEquals("QUOTED",f.runs.get(id,f.payer).getState());
    }
    @Test void changedLedgerStillStopsOriginalRunningInstanceWithoutAnyMoneyRequest() {
        String id=accepted();running(id);
        List<Map<String,Object>> original=jdbc.queryForList("SELECT * FROM vls_compute_funding_intent");
        int money=f.wallet.holdPosts+f.wallet.capturePosts+f.wallet.releasePosts;
        f.properties.setBaseUrl("https://another-ledger.fixture.invalid");
        f.runs.stop(id,f.payer);for(int i=0;i<3;i++)f.runs.tick(id);
        verify(f.supplier,times(1)).submit(any(),eq("stop"),anyString());assertEquals("STOPPED",f.wallet.power);
        assertEquals(money,f.wallet.holdPosts+f.wallet.capturePosts+f.wallet.releasePosts);
        assertEquals(original,jdbc.queryForList("SELECT * FROM vls_compute_funding_intent"));
        assertNotNull(jdbc.queryForObject("SELECT active_instance_key FROM vls_compute_paid_run",String.class));
    }
    @Test void originMismatchBeforePowerSubmissionDoesNotSendAnUnnecessaryStop() {
        String id=accepted();queued(id);
        f.properties.setBaseUrl("https://another-ledger.fixture.invalid");f.runs.tick(id);f.runs.tick(id);
        verify(f.supplier,never()).submit(any(),anyString(),anyString());
        assertEquals("CANCELLED",jdbc.queryForObject("SELECT power_start_state FROM vls_compute_paid_run",String.class));
        assertEquals(1,f.wallet.holdPosts);assertEquals(0,f.wallet.capturePosts);assertEquals(0,f.wallet.releasePosts);
        assertNotNull(jdbc.queryForObject("SELECT active_instance_key FROM vls_compute_paid_run",String.class));
    }

    @Test void officialQuoteAllowsNoSshEndpointBeforePowerOnWithoutFundingOrProviderWrites() {
        resource.setHost(null);resource.setHostKey(null);resource.setPrivateKeyFile(null);resource.setPublicKeyFingerprint(null);
        registry.initialize();installPower();
        assertNull(nodes.get(-6000L).getHost());
        assertEquals("QUOTED",f.runs.quote(-6000L,f.payer,f.config).getState());
        assertEquals(0,f.wallet.holdPosts);
        verify(f.supplier,never()).submit(any(),anyString(),anyString());
    }

    void displaySeed(boolean mapped) {
        for(String definition:new String[]{"username VARCHAR(64)","auth_mode VARCHAR(32)","password_cipher TEXT","host_key TEXT","python_path TEXT","work_dir TEXT","management_owner_subject VARCHAR(100)"})
            jdbc.execute("ALTER TABLE vls_compute_node ADD COLUMN "+definition);
        jdbc.update("INSERT INTO vls_compute_node(id,provider,provider_instance_id,resource_scope,provider_product,host,port,username,auth_mode,python_path,work_dir,management_owner_subject,enabled) VALUES(792,'autodl',?,'PLATFORM','AUTODL_PRO','expired.fixture.invalid',12345,'','UNCONFIGURED','','',?,0)",resource.getInstanceId(),"approved-company-"+resource.getInstanceId());
        resource.setHost(null);resource.setHostKey(null);resource.setPrivateKeyFile(null);resource.setPublicKeyFingerprint(null);
        if(mapped)resource.getLegacyNodeIds().add(792L);
        registry.initialize();installPower();
    }
    @Test void explicitAliasSupersedesOnlyUnusedDisabledCompanyDisplaySeedWithoutChangingIt() {
        displaySeed(true);
        assertEquals("QUOTED",f.runs.quote(-6000L,f.payer,f.config).getState());
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM vls_compute_node WHERE id=792 AND enabled=0 AND auth_mode='UNCONFIGURED'",Integer.class));
        assertEquals(0,f.wallet.holdPosts);verify(f.supplier,never()).submit(any(),anyString(),anyString());
    }
    @Test void disabledDisplaySeedStillRequiresExplicitAlias() {
        displaySeed(false);assertThrows(RuntimeException.class,()->nodes.get(-6000L));
    }
    @Test void mappedSeedWithAnyJobOrUserOwnerRemainsIsolated() {
        displaySeed(true);jdbc.update("INSERT INTO vls_cloud_training_job(id,node_id,job_state) VALUES('old-job',792,'COMPLETED')");
        assertThrows(RuntimeException.class,()->nodes.get(-6000L));
        jdbc.update("DELETE FROM vls_cloud_training_job WHERE id='old-job'");
        jdbc.update("UPDATE vls_compute_node SET management_owner_subject='real-user-owner' WHERE id=792");
        assertThrows(RuntimeException.class,()->nodes.get(-6000L));
    }

    @Test void yamlOnlyOfficialOrderCapturesAndReleasesWithoutRestoringAnyNodeRow() throws Exception {
        String id=accepted();assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM vls_compute_node",Integer.class));
        running(id);Thread.sleep(1100);settle(id);finish(id);
        assertEquals("COMPLETED",f.runs.get(id,f.payer).getState(),()->"order="+jdbc.queryForList("SELECT state,error_code,power_start_state,power_stop_state FROM vls_compute_paid_run")
            +" session="+jdbc.queryForList("SELECT safety_state,risk_code,metered_until_ms,last_running_ms,physical_stop_observed_ms,stop_requested FROM vls_compute_billing_session")
            +" usage="+jdbc.queryForList("SELECT state,billing_start_at,billing_end_at,start_evidence,stop_evidence FROM vls_compute_usage")
            +" slices="+jdbc.queryForList("SELECT state,error_code,interval_start_ms,interval_end_ms FROM vls_compute_billing_slice")
            +" hold="+f.wallet.remaining());assertTrue(f.wallet.captured>0);assertEquals(0,f.wallet.remaining());
        assertEquals(1,f.wallet.holdPosts);assertEquals(1,f.wallet.releasePosts);verify(f.supplier,times(1)).submit(any(),eq("start"),anyString());verify(f.supplier,times(1)).submit(any(),eq("stop"),anyString());
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM vls_compute_node",Integer.class));
        assertEquals("PROVIDER_EVENT",jdbc.queryForObject("SELECT start_evidence FROM vls_compute_usage",String.class));assertEquals("PROVIDER_EVENT",jdbc.queryForObject("SELECT stop_evidence FROM vls_compute_usage",String.class));
        assertTrue(f.wallet.capturePosts>=2);assertEquals(f.wallet.capturePosts,f.wallet.chargesByReference.size());
    }
    @Test void restartAfterAmbiguousStartQueriesOriginalWithoutResendOrEarlyRelease() {
        f.properties.setVerifiedProviderStopSeconds(null);
        doThrow(new ComputeProviderException(ComputeProviderException.Kind.UNKNOWN)).when(f.supplier).submit(any(),eq("start"),anyString());
        String id=accepted();queued(id);f.runs.tick(id);String operation=jdbc.queryForObject("SELECT start_operation_id FROM vls_compute_paid_run",String.class);
        registry.initialize();installPower();f.runs.tick(id);f.runs.tick(id);
        assertEquals("STARTING",f.runs.get(id,f.payer).getState());assertTrue(f.wallet.remaining()>0);assertEquals(0,f.wallet.releasePosts);
        verify(f.supplier,times(1)).submit(any(),eq("start"),eq(operation));assertEquals("UNKNOWN",jdbc.queryForObject("SELECT power_start_state FROM vls_compute_paid_run",String.class));
    }
    @Test void firstOrderWithoutPriorStopObservationStillRequiresTheOriginalHoldAndClosesNormally() {
        f.properties.setVerifiedProviderStopSeconds(null);
        String id=accepted();assertEquals(0,f.wallet.holdPosts);assertEquals(0,f.wallet.capturePosts);
        verify(f.supplier,never()).submit(any(),anyString(),anyString());
        String usage=f.runs.get(id,f.payer).getUsageId();
        assertThrows(IllegalStateException.class,()->f.settlements.requirePaidAdmission(usage));
        queued(id);assertEquals(1,f.wallet.holdPosts);
        assertDoesNotThrow(()->f.settlements.requirePaidAdmission(usage));
        f.runs.tick(id);f.runs.tick(id);assertEquals("RUNNING",f.runs.get(id,f.payer).getState());
        finish(id);finish(id);
        assertEquals("COMPLETED",f.runs.get(id,f.payer).getState());assertEquals(0,f.wallet.remaining());
        assertEquals(1,f.wallet.holdPosts);assertEquals(1,f.wallet.releasePosts);
        verify(f.supplier,times(1)).submit(any(),eq("start"),anyString());
        verify(f.supplier,times(1)).submit(any(),eq("stop"),anyString());
    }
    @ParameterizedTest @ValueSource(strings={"STOP_BUDGET","POLL_MARGIN","STOP_LEAD","MONEY_CAP","MISSING_POLICY"})
    void firstQuoteWithoutStopObservationsRejectsInvalidBudgetsOrMissingPolicy(String invalid) {
        f.properties.setVerifiedProviderStopSeconds(null);
        ComputeBillingPolicy policy=new ComputeBillingPolicy();
        if("STOP_BUDGET".equals(invalid))policy.setStopBudgetSeconds(0);
        if("POLL_MARGIN".equals(invalid))policy.setPollingSafetySeconds(0);
        if("STOP_LEAD".equals(invalid))f.properties.setHoldStopLeadSeconds(299);
        if("MONEY_CAP".equals(invalid))f.properties.setMaximumHoldQuota("1");
        ReflectionTestUtils.setField(f.runs,"policy","MISSING_POLICY".equals(invalid)?null:policy);
        assertThrows(RuntimeException.class,()->f.runs.quote(-6000L,f.payer,f.config));
        assertEquals(0,f.wallet.holdPosts);assertEquals(0,f.wallet.capturePosts);
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM vls_compute_paid_run",Integer.class));
        verify(f.supplier,never()).submit(any(),anyString(),anyString());
    }
    @Test void firstPowerSubmissionWithoutStopObservationsStillRejectsMissingAdmissionPolicy() {
        f.properties.setVerifiedProviderStopSeconds(null);String id=accepted();queued(id);
        ReflectionTestUtils.setField(f.settlements,"policy",null);
        assertThrows(IllegalStateException.class,()->f.settlements.requirePaidAdmission(f.runs.get(id,f.payer).getUsageId()));
        power.advance(jdbc.queryForMap("SELECT * FROM vls_compute_paid_run WHERE run_id=?",id),node());
        verify(f.supplier,never()).submit(any(),anyString(),anyString());
        assertEquals("PREPARED",jdbc.queryForObject("SELECT power_start_state FROM vls_compute_paid_run",String.class));
        assertEquals(1,jdbc.queryForObject("SELECT stop_requested FROM vls_compute_billing_session",Integer.class));
        for(int i=0;i<5;i++)f.runs.tick(id);
        assertEquals("CANCELLED",f.runs.get(id,f.payer).getState());assertEquals(1,f.wallet.releasePosts);
    }
    @Test void firstPowerSubmissionRechecksCurrentAdmissionWithoutLosingOriginalRelease() {
        String id=accepted();queued(id);
        f.properties.setMaximumRunSeconds(0);f.properties.setMaximumHoldQuota(null);f.properties.setVerifiedProviderStopSeconds(null);
        power.advance(jdbc.queryForMap("SELECT * FROM vls_compute_paid_run WHERE run_id=?",id),node());
        verify(f.supplier,never()).submit(any(),eq("start"),anyString());
        assertEquals("PREPARED",jdbc.queryForObject("SELECT power_start_state FROM vls_compute_paid_run",String.class));
        assertEquals(1,jdbc.queryForObject("SELECT stop_requested FROM vls_compute_billing_session",Integer.class));
        for(int i=0;i<5;i++)f.runs.tick(id);
        assertEquals("CANCELLED",f.runs.get(id,f.payer).getState());
        assertEquals(1,f.wallet.holdPosts);assertEquals(1,f.wallet.releasePosts);assertEquals(0,f.wallet.capturePosts);assertEquals(0,f.wallet.remaining());
        verify(f.supplier,never()).submit(any(),anyString(),anyString());
    }
    @Test void missingNewAdmissionBudgetStillStopsAndSettlesTheOriginalRunningOrder() {
        String id=accepted();running(id);
        f.properties.setMaximumRunSeconds(0);f.properties.setMaximumHoldQuota(null);f.properties.setVerifiedProviderStopSeconds(null);
        ReflectionTestUtils.setField(f.runs,"policy",null);ReflectionTestUtils.setField(f.settlements,"policy",null);
        finish(id);
        assertEquals("COMPLETED",f.runs.get(id,f.payer).getState());
        assertEquals(1,f.wallet.holdPosts);assertEquals(1,f.wallet.releasePosts);assertEquals(0,f.wallet.remaining());
        verify(f.supplier,times(1)).submit(any(),eq("start"),anyString());
        verify(f.supplier,times(1)).submit(any(),eq("stop"),anyString());
    }
    @Test void firstPowerSubmissionRejectsNewStopPolicyThatNoLongerCoversAcceptedLead() {
        String id=accepted();queued(id);
        ComputeBillingPolicy changed=new ComputeBillingPolicy();changed.setStopBudgetSeconds(400);
        ReflectionTestUtils.setField(f.settlements,"policy",changed);
        power.advance(jdbc.queryForMap("SELECT * FROM vls_compute_paid_run WHERE run_id=?",id),node());
        verify(f.supplier,never()).submit(any(),anyString(),anyString());
        assertEquals("PREPARED",jdbc.queryForObject("SELECT power_start_state FROM vls_compute_paid_run",String.class));
        assertEquals(1,jdbc.queryForObject("SELECT stop_requested FROM vls_compute_billing_session",Integer.class));
    }
    @Test void missingMerchantCannotPreventOriginalPhysicalStopOrSendAnyFurtherFunds() {
        String id=accepted();running(id);int moneyRequests=f.wallet.holdPosts+f.wallet.capturePosts+f.wallet.releasePosts;
        f.properties.setApiKey(null);f.runs.stop(id,f.payer);
        for(int i=0;i<3;i++)f.runs.tick(id);
        verify(f.supplier,times(1)).submit(any(),eq("stop"),anyString());
        assertEquals("STOPPED",f.wallet.power);
        assertEquals(moneyRequests,f.wallet.holdPosts+f.wallet.capturePosts+f.wallet.releasePosts);
        assertTrue(f.wallet.remaining()>0);assertNotNull(jdbc.queryForObject("SELECT active_instance_key FROM vls_compute_paid_run",String.class));
    }
    void rejectStart(String id,ComputeProviderException rejected) {
        doThrow(rejected).when(f.supplier).submit(any(),eq("start"),anyString());
        power.advance(jdbc.queryForMap("SELECT * FROM vls_compute_paid_run WHERE run_id=?",id),node());
    }
    void assertOriginalClaimsHeld(String id) {
        assertNotNull(jdbc.queryForObject("SELECT active_instance_key FROM vls_compute_paid_run WHERE run_id=?",String.class,id));
        assertNotNull(jdbc.queryForObject("SELECT active_server_key FROM vls_compute_usage WHERE id=?",String.class,f.runs.get(id,f.payer).getUsageId()));
        assertNull(jdbc.queryForObject("SELECT billing_start_at FROM vls_compute_usage",java.sql.Timestamp.class));
        assertEquals(0,f.wallet.capturePosts);
    }
    @Test void trustedNoStockCancellationReleasesOnlyTheOriginalHoldAndRetainsTheFailureAfterRestart() {
        String id=accepted();queued(id);
        String snapshot=jdbc.queryForObject("SELECT quote_snapshot FROM vls_compute_paid_run WHERE run_id=?",String.class,id);
        String usageSnapshot=jdbc.queryForObject("SELECT rate_snapshot FROM vls_compute_usage",String.class);
        String operation=jdbc.queryForObject("SELECT start_operation_id FROM vls_compute_paid_run WHERE run_id=?",String.class,id);
        rejectStart(id,new ComputeProviderException(ComputeProviderException.Kind.NO_STOCK));
        assertEquals("NO_STOCK",f.runs.get(id,f.payer).getErrorCode());
        assertEquals("NO_STOCK",f.runs.get(id,f.payer).getStartFailureCode());
        assertEquals("REJECTED_NO_STOCK",jdbc.queryForObject("SELECT power_start_state FROM vls_compute_paid_run",String.class));
        assertOriginalClaimsHeld(id);assertEquals(0,f.wallet.releasePosts);
        registry.initialize();installPower();
        for(int i=0;i<4;i++)f.runs.tick(id);
        ComputePaidRunService.View cancelled=f.runs.get(id,f.payer);
        assertEquals("CANCELLED",cancelled.getState());assertEquals("NO_STOCK",cancelled.getStartFailureCode());assertNull(cancelled.getErrorCode());
        assertEquals("START_FAILED",jdbc.queryForObject("SELECT state FROM vls_compute_usage",String.class));
        assertNull(jdbc.queryForObject("SELECT active_instance_key FROM vls_compute_paid_run",String.class));
        assertNull(jdbc.queryForObject("SELECT active_server_key FROM vls_compute_usage",String.class));
        assertEquals(1,f.wallet.holdPosts);assertEquals(1,f.wallet.releasePosts);assertEquals(1,f.wallet.releaseEffects);assertEquals(0,f.wallet.remaining());
        assertEquals(0,f.wallet.capturePosts);assertEquals(snapshot,jdbc.queryForObject("SELECT quote_snapshot FROM vls_compute_paid_run",String.class));
        assertEquals(usageSnapshot,jdbc.queryForObject("SELECT rate_snapshot FROM vls_compute_usage",String.class));
        f.runs.accept(id,f.payer);f.runs.stop(id,f.payer);registry.initialize();installPower();
        for(int i=0;i<3;i++)f.runs.tick(id);
        assertEquals("NO_STOCK",f.runs.get(id,f.payer).getStartFailureCode());assertEquals(1,f.wallet.releasePosts);
        verify(f.supplier,times(1)).submit(any(),eq("start"),eq(operation));verify(f.supplier,never()).submit(any(),eq("stop"),anyString());
    }
    @Test void concurrentStaleStartWorkersKeepOneOriginalNoStockSubmission() throws Exception {
        String id=accepted();queued(id);
        Map<String,Object> original=jdbc.queryForMap("SELECT * FROM vls_compute_paid_run WHERE run_id=?",id);
        String operation=String.valueOf(original.get("start_operation_id"));
        CountDownLatch submitted=new CountDownLatch(1),reply=new CountDownLatch(1);
        doAnswer(call->{submitted.countDown();assertTrue(reply.await(5,TimeUnit.SECONDS));throw new ComputeProviderException(ComputeProviderException.Kind.NO_STOCK);})
            .when(f.supplier).submit(any(),eq("start"),eq(operation));
        ExecutorService worker=Executors.newSingleThreadExecutor();
        try {
            Future<?> sending=worker.submit(()->power.advance(original,node()));
            assertTrue(submitted.await(5,TimeUnit.SECONDS));
            power.advance(original,node());
            reply.countDown();sending.get(5,TimeUnit.SECONDS);
        } finally {reply.countDown();worker.shutdownNow();}
        assertEquals("REJECTED_NO_STOCK",jdbc.queryForObject("SELECT power_start_state FROM vls_compute_paid_run",String.class));
        assertEquals("NO_STOCK",f.runs.get(id,f.payer).getStartFailureCode());assertOriginalClaimsHeld(id);assertEquals(0,f.wallet.releasePosts);
        verify(f.supplier,times(1)).submit(any(),eq("start"),eq(operation));verify(f.supplier,never()).submit(any(),eq("stop"),anyString());
    }
    @Test void stopDuringFirstStartPreflightCancelsTheOriginalBeforeAnyPowerSubmission() throws Exception {
        String id=accepted();queued(id);
        Map<String,Object> original=jdbc.queryForMap("SELECT * FROM vls_compute_paid_run WHERE run_id=?",id);
        ComputePowerProvider.Snapshot stoppedObservation=f.supplier.status(node());
        CountDownLatch preflight=new CountDownLatch(1),resume=new CountDownLatch(1);
        when(f.supplier.status(any())).thenAnswer(call->{preflight.countDown();assertTrue(resume.await(5,TimeUnit.SECONDS));return stoppedObservation;});
        ExecutorService worker=Executors.newSingleThreadExecutor();
        try {
            Future<?> sending=worker.submit(()->power.advance(original,node()));
            assertTrue(preflight.await(5,TimeUnit.SECONDS));
            assertEquals("CANCELLING",f.runs.stop(id,f.payer).getState());
            assertEquals("CANCELLED",jdbc.queryForObject("SELECT power_start_state FROM vls_compute_paid_run",String.class));
            assertEquals(1,jdbc.queryForObject("SELECT stop_requested FROM vls_compute_billing_session",Integer.class));
            assertOriginalClaimsHeld(id);assertTrue(f.wallet.remaining()>0);assertEquals(0,f.wallet.releasePosts);
            resume.countDown();sending.get(5,TimeUnit.SECONDS);
        } finally {resume.countDown();worker.shutdownNow();}
        verify(f.supplier,never()).submit(any(),anyString(),anyString());
        f.wallet.loseReleaseAfterCommit=true;f.wallet.lookupReleaseAvailable=false;
        for(int i=0;i<4;i++)f.runs.tick(id);
        assertEquals("RELEASING",f.runs.get(id,f.payer).getState());assertOriginalClaimsHeld(id);
        assertEquals(0,f.wallet.remaining());assertEquals(1,f.wallet.releasePosts);assertEquals(1,f.wallet.releaseEffects);
        f.wallet.lookupReleaseAvailable=true;
        for(int i=0;i<4;i++)f.runs.tick(id);
        assertEquals("CANCELLED",f.runs.get(id,f.payer).getState());assertEquals(1,f.wallet.releaseEffects);
        assertNull(jdbc.queryForObject("SELECT active_instance_key FROM vls_compute_paid_run",String.class));
        assertNull(jdbc.queryForObject("SELECT active_server_key FROM vls_compute_usage",String.class));
        verify(f.supplier,never()).submit(any(),anyString(),anyString());
    }
    @Test void firstStartClaimBeforeStopKeepsTheOriginalUnknownAndQueuesOneSafeStop() throws Exception {
        String id=accepted();queued(id);
        Map<String,Object> original=jdbc.queryForMap("SELECT * FROM vls_compute_paid_run WHERE run_id=?",id);
        String operation=String.valueOf(original.get("start_operation_id"));
        CountDownLatch submitted=new CountDownLatch(1),reply=new CountDownLatch(1);
        doAnswer(call->{submitted.countDown();assertTrue(reply.await(5,TimeUnit.SECONDS));throw new ComputeProviderException(ComputeProviderException.Kind.UNKNOWN);})
            .when(f.supplier).submit(any(),eq("start"),eq(operation));
        ExecutorService worker=Executors.newSingleThreadExecutor();
        try {
            Future<?> sending=worker.submit(()->power.advance(original,node()));
            assertTrue(submitted.await(5,TimeUnit.SECONDS));
            assertEquals("STARTING",f.runs.stop(id,f.payer).getState());
            assertEquals("SUBMITTED",jdbc.queryForObject("SELECT power_start_state FROM vls_compute_paid_run",String.class));
            assertOriginalClaimsHeld(id);assertEquals(0,f.wallet.releasePosts);
            reply.countDown();sending.get(5,TimeUnit.SECONDS);
        } finally {reply.countDown();worker.shutdownNow();}
        for(int i=0;i<8;i++)f.runs.tick(id);
        assertEquals("CANCELLED",f.runs.get(id,f.payer).getState());assertEquals("UNKNOWN",jdbc.queryForObject("SELECT power_start_state FROM vls_compute_paid_run",String.class));
        assertEquals(operation,jdbc.queryForObject("SELECT start_operation_id FROM vls_compute_paid_run",String.class));
        assertEquals("ACCEPTED",jdbc.queryForObject("SELECT power_stop_state FROM vls_compute_paid_run",String.class));
        assertEquals(1,f.wallet.releaseEffects);assertEquals(0,f.wallet.capturePosts);assertEquals(0,f.wallet.remaining());
        verify(f.supplier,times(1)).submit(any(),eq("start"),eq(operation));verify(f.supplier,times(1)).submit(any(),eq("stop"),anyString());
    }
    @Test void unverifiedControlKeepsTheStopRequestAndOriginalClaimsWithoutClaimingCancellation() {
        String id=accepted();queued(id);String usage=f.runs.get(id,f.payer).getUsageId();
        ComputeBillingLifecycleService unavailable=spy(f.lifecycle);
        doThrow(new IllegalStateException("Fixture control identity unavailable")).when(unavailable).controlledNode(usage);
        ReflectionTestUtils.setField(f.runs,"lifecycle",unavailable);
        assertEquals("STARTING",f.runs.stop(id,f.payer).getState());
        assertEquals(1,jdbc.queryForObject("SELECT stop_requested FROM vls_compute_billing_session",Integer.class));
        assertEquals("PREPARED",jdbc.queryForObject("SELECT power_start_state FROM vls_compute_paid_run",String.class));
        assertOriginalClaimsHeld(id);assertEquals(0,f.wallet.releasePosts);verify(f.supplier,never()).submit(any(),anyString(),anyString());
    }
    @Test void databaseFailureDuringFirstStartCancellationFailsTheStopWithoutPretendingSuccess() {
        String id=accepted();queued(id);String usage=f.runs.get(id,f.payer).getUsageId();
        ComputeBillingLifecycleService unavailable=spy(f.lifecycle);
        doThrow(new org.springframework.dao.DataAccessResourceFailureException("Fixture database unavailable")).when(unavailable).controlledNode(usage);
        ReflectionTestUtils.setField(f.runs,"lifecycle",unavailable);
        assertThrows(org.springframework.dao.DataAccessResourceFailureException.class,()->f.runs.stop(id,f.payer));
        assertEquals(0,jdbc.queryForObject("SELECT stop_requested FROM vls_compute_billing_session",Integer.class));
        assertEquals("PREPARED",jdbc.queryForObject("SELECT power_start_state FROM vls_compute_paid_run",String.class));
        assertOriginalClaimsHeld(id);assertEquals(0,f.wallet.releasePosts);verify(f.supplier,never()).submit(any(),anyString(),anyString());
    }
    @Test void noStockRetainsItsCauseAndClaimsWhileReleaseOrRecoveryIsUncertain() {
        String id=accepted();queued(id);rejectStart(id,new ComputeProviderException(ComputeProviderException.Kind.NO_STOCK));
        f.wallet.loseReleaseWithoutCommit=true;
        when(f.supplier.supports(any())).thenThrow(new IllegalStateException("Fixture provider unavailable")).thenReturn(true);
        f.runs.tick(id);
        assertEquals("RECOVERY_PENDING",f.runs.get(id,f.payer).getErrorCode());assertEquals("NO_STOCK",f.runs.get(id,f.payer).getStartFailureCode());
        assertOriginalClaimsHeld(id);assertEquals(0,f.wallet.releasePosts);
        registry.initialize();installPower();
        for(int i=0;i<4;i++)f.runs.tick(id);
        assertEquals("RELEASING",f.runs.get(id,f.payer).getState());assertEquals("RELEASE_RECEIPT_PENDING",f.runs.get(id,f.payer).getErrorCode());
        assertEquals("NO_STOCK",f.runs.get(id,f.payer).getStartFailureCode());assertOriginalClaimsHeld(id);
        assertTrue(f.wallet.remaining()>0);assertEquals(1,f.wallet.releasePosts);assertEquals(0,f.wallet.releaseEffects);
        assertEquals("UNKNOWN",jdbc.queryForObject("SELECT state FROM vls_compute_funding_intent WHERE operation_kind='RELEASE'",String.class));
        verify(f.supplier,times(1)).submit(any(),eq("start"),anyString());verify(f.supplier,never()).submit(any(),eq("stop"),anyString());
    }
    @Test void noStockCannotCancelAtZeroRemainingWithoutTheOriginalReleaseReceipt() {
        String id=accepted();queued(id);rejectStart(id,new ComputeProviderException(ComputeProviderException.Kind.NO_STOCK));
        f.wallet.loseReleaseAfterCommit=true;f.wallet.lookupReleaseAvailable=false;f.runs.tick(id);
        String release=jdbc.queryForObject("SELECT release_intent_id FROM vls_compute_paid_run WHERE run_id=?",String.class,id);
        Map<String,Object> original=jdbc.queryForMap("SELECT idempotency_key,request_json,request_hash FROM vls_compute_funding_intent WHERE intent_id=?",release);
        assertEquals(0,f.wallet.remaining());assertEquals(1,f.wallet.releaseEffects);
        registry.initialize();installPower();
        for(int i=0;i<4;i++)f.runs.tick(id);
        assertEquals("RELEASING",f.runs.get(id,f.payer).getState());assertEquals("RELEASE_RECEIPT_PENDING",f.runs.get(id,f.payer).getErrorCode());
        assertEquals("NO_STOCK",f.runs.get(id,f.payer).getStartFailureCode());assertOriginalClaimsHeld(id);assertEquals(1,f.wallet.releasePosts);
        f.wallet.lookupReleaseAvailable=true;
        for(int i=0;i<4;i++)f.runs.tick(id);
        assertEquals("CANCELLED",f.runs.get(id,f.payer).getState());assertEquals("NO_STOCK",f.runs.get(id,f.payer).getStartFailureCode());
        assertEquals(release,jdbc.queryForObject("SELECT release_intent_id FROM vls_compute_paid_run WHERE run_id=?",String.class,id));
        assertEquals(original,jdbc.queryForMap("SELECT idempotency_key,request_json,request_hash FROM vls_compute_funding_intent WHERE intent_id=?",release));
        assertEquals("OPERATION_CONFIRMED",jdbc.queryForObject("SELECT state FROM vls_compute_funding_intent WHERE intent_id=?",String.class,release));
        assertEquals(2,f.wallet.releasePosts);assertEquals(1,f.wallet.releaseEffects);assertEquals(0,f.wallet.capturePosts);
        verify(f.supplier,times(1)).submit(any(),eq("start"),anyString());verify(f.supplier,never()).submit(any(),eq("stop"),anyString());
    }
    @Test void journaledNoStockRejectionRecoversBeforeTheUsageFailureWasRecorded() {
        String id=accepted();queued(id);
        jdbc.update("UPDATE vls_compute_paid_run SET power_start_state='REJECTED_NO_STOCK',error_code='NO_STOCK' WHERE run_id=?",id);
        f.wallet.loseReleaseWithoutCommit=true;registry.initialize();installPower();f.runs.tick(id);
        assertEquals("START_FAILED",jdbc.queryForObject("SELECT state FROM vls_compute_usage",String.class));
        assertEquals("RELEASING",f.runs.get(id,f.payer).getState());assertEquals("NO_STOCK",f.runs.get(id,f.payer).getStartFailureCode());
        assertOriginalClaimsHeld(id);verify(f.supplier,never()).submit(any(),anyString(),anyString());
    }
    @ParameterizedTest
    @EnumSource(value=ComputeProviderException.Kind.class,names={"AUTHORIZATION","BALANCE","QUOTA","LOCKED","WRONG_STATE"})
    void otherKnownStartRejectionsDoNotBecomeNoStock(ComputeProviderException.Kind kind) {
        String id=accepted();queued(id);rejectStart(id,new ComputeProviderException(kind));
        assertEquals("REJECTED",jdbc.queryForObject("SELECT power_start_state FROM vls_compute_paid_run",String.class));
        assertEquals("START_REJECTED",f.runs.get(id,f.payer).getErrorCode());assertEquals("START_REJECTED",f.runs.get(id,f.payer).getStartFailureCode());
        assertOriginalClaimsHeld(id);assertEquals(0,f.wallet.releasePosts);
        for(int i=0;i<4;i++)f.runs.tick(id);
        assertEquals("CANCELLED",f.runs.get(id,f.payer).getState());assertEquals("START_REJECTED",f.runs.get(id,f.payer).getStartFailureCode());
        assertEquals(1,f.wallet.releaseEffects);assertEquals(0,f.wallet.capturePosts);
        verify(f.supplier,times(1)).submit(any(),eq("start"),anyString());verify(f.supplier,never()).submit(any(),eq("stop"),anyString());
    }
    @ParameterizedTest
    @ValueSource(strings={"BUSINESS_BAD_REQUEST","TIMEOUT","TRANSPORT"})
    void unknownStartDiagnosticsRemainUnknownWithoutCapacityOrRelease(String diagnostic) {
        String id=accepted();queued(id);rejectStart(id,new ComputeProviderException(ComputeProviderException.Kind.UNKNOWN,400,diagnostic));
        String operation=jdbc.queryForObject("SELECT start_operation_id FROM vls_compute_paid_run WHERE run_id=?",String.class,id);
        registry.initialize();installPower();
        for(int i=0;i<4;i++)f.runs.tick(id);
        assertEquals("STARTING",f.runs.get(id,f.payer).getState());assertEquals("START_OUTCOME_UNKNOWN",f.runs.get(id,f.payer).getErrorCode());
        assertNull(f.runs.get(id,f.payer).getStartFailureCode());assertEquals("UNKNOWN",jdbc.queryForObject("SELECT power_start_state FROM vls_compute_paid_run",String.class));
        assertOriginalClaimsHeld(id);assertTrue(f.wallet.remaining()>0);assertEquals(0,f.wallet.releasePosts);
        verify(f.supplier,times(1)).submit(any(),eq("start"),eq(operation));verify(f.supplier,never()).submit(any(),eq("stop"),anyString());
    }
    @Test void crashAfterSubmissionMarkerBeforeHttpIsStillAmbiguousAndCannotSendAgain() {
        String id=accepted();queued(id);jdbc.update("UPDATE vls_compute_paid_run SET power_start_state='SUBMITTED',power_start_attempt_ms=?",System.currentTimeMillis());
        registry.initialize();installPower();f.runs.tick(id);f.runs.tick(id);
        verify(f.supplier,never()).submit(any(),anyString(),anyString());assertTrue(f.wallet.remaining()>0);assertEquals(0,f.wallet.releasePosts);
    }
    @Test void originalUnknownStartCanQueueOneStopAndReleaseAfterAcknowledgedPhysicalShutdown() {
        doThrow(new ComputeProviderException(ComputeProviderException.Kind.UNKNOWN)).when(f.supplier).submit(any(),eq("start"),anyString());
        String id=accepted();queued(id);f.runs.tick(id);
        String original=jdbc.queryForObject("SELECT start_operation_id FROM vls_compute_paid_run",String.class);
        assertNotNull(node().getPowerOperationId());assertEquals(0,f.wallet.releasePosts);
        f.runs.stop(id,f.payer);for(int i=0;i<8;i++)f.runs.tick(id);
        assertEquals("CANCELLED",f.runs.get(id,f.payer).getState());assertEquals("UNKNOWN",jdbc.queryForObject("SELECT power_start_state FROM vls_compute_paid_run",String.class));
        assertEquals("ACCEPTED",jdbc.queryForObject("SELECT power_stop_state FROM vls_compute_paid_run",String.class));
        assertNull(jdbc.queryForObject("SELECT billing_start_at FROM vls_compute_usage",java.sql.Timestamp.class));
        assertEquals(0,f.wallet.capturePosts);assertEquals(1,f.wallet.releasePosts);assertEquals(0,f.wallet.remaining());
        verify(f.supplier,times(1)).submit(any(),eq("start"),eq(original));verify(f.supplier,times(1)).submit(any(),eq("stop"),anyString());
    }
    @Test void stoppedObservationCannotReleaseUnknownStartWhenItsStopIsAlsoUnknown() {
        doThrow(new ComputeProviderException(ComputeProviderException.Kind.UNKNOWN)).when(f.supplier).submit(any(),anyString(),anyString());
        String id=accepted();queued(id);f.runs.tick(id);f.runs.stop(id,f.payer);
        for(int i=0;i<6;i++)f.runs.tick(id);
        assertEquals("STOPPING",f.runs.get(id,f.payer).getState());assertEquals("UNKNOWN",jdbc.queryForObject("SELECT power_stop_state FROM vls_compute_paid_run",String.class));
        assertEquals(0,f.wallet.releasePosts);assertEquals(0,f.wallet.capturePosts);assertTrue(f.wallet.remaining()>0);
        verify(f.supplier,times(1)).submit(any(),eq("stop"),anyString());
    }
    @Test void fundingConflictStillStopsTheOriginalInstanceWithoutReleasingOrCapturing() {
        String id=accepted();running(id);
        jdbc.update("UPDATE vls_compute_funding_intent SET state='CONFLICT',error_code='HOLD_VERSION_CONFLICT' WHERE operation_kind='HOLD'");
        for(int i=0;i<5;i++)f.runs.tick(id);
        assertEquals("STOPPED",f.wallet.power);assertEquals("ACCEPTED",jdbc.queryForObject("SELECT power_stop_state FROM vls_compute_paid_run",String.class));
        assertEquals(0,f.wallet.releasePosts);assertEquals(0,f.wallet.capturePosts);assertTrue(f.wallet.remaining()>0);
        verify(f.supplier,times(1)).submit(any(),eq("stop"),anyString());
    }
    @Test void foreignPendingOperationCannotBeSupersededByOriginalUnknownStartStop() {
        doThrow(new ComputeProviderException(ComputeProviderException.Kind.UNKNOWN)).when(f.supplier).submit(any(),eq("start"),anyString());
        String id=accepted();queued(id);f.runs.tick(id);
        registry.pending(node(),"different-order-operation","start",true);
        f.runs.stop(id,f.payer);f.lifecycle.requestSafeStop(f.runs.get(id,f.payer).getUsageId());
        assertEquals("WAITING_OPERATION",jdbc.queryForObject("SELECT safety_state FROM vls_compute_billing_session",String.class));
        verify(f.supplier,never()).submit(any(),eq("stop"),anyString());assertEquals(0,f.wallet.releasePosts);
    }
    @Test void cancellingPreparedOfficialStartReleasesOnlyItsOriginalHold() {
        String id=accepted();queued(id);f.runs.stop(id,f.payer);f.runs.tick(id);f.runs.tick(id);
        assertEquals("CANCELLED",f.runs.get(id,f.payer).getState());assertEquals(0,f.wallet.remaining());verify(f.supplier,never()).submit(any(),anyString(),anyString());
        assertEquals("CANCELLED",jdbc.queryForObject("SELECT power_start_state FROM vls_compute_paid_run",String.class));
    }
    @Test void changingConfiguredPriceDoesNotRepriceTheActiveOrderOrInvalidateItsControlIdentity() {
        String id=accepted();running(id);resource.getFixedPrice().setPerInstanceHour(new BigDecimal("17.00"));registry.initialize();f.runs.tick(id);
        assertEquals("13.00",f.runs.get(id,f.payer).getHourlyPrice());assertEquals("17.00",node().getUserHourlyPrice());assertEquals("RUNNING",f.runs.get(id,f.payer).getState());
    }
    @Test void missingOfficialPriceDoesNotFallBackToGlobalLegacyOrSupplierRates() {
        resource.getFixedPrice().setPerInstanceHour(null);registry.initialize();assertThrows(RuntimeException.class,()->f.runs.quote(-6000L,f.payer,f.config));
        assertEquals(0,f.wallet.holdPosts);assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM vls_compute_public_instance",Integer.class));
    }
    @Test void configurationSecretsAreNotSerializedOrUsedAsDatabaseSupply() throws Exception {
        String publicValue=f.json.writeValueAsString(resource);assertFalse(publicValue.contains("SYNTHETIC_OFFICIAL_API"));assertFalse(publicValue.contains("official_ed25519"));
        assertEquals("13.00",node().getUserHourlyPrice());assertTrue(node().isConfigurationManaged());assertFalse(nodes.canManage(node()));
        assertThrows(RuntimeException.class,()->registry.requireMutable(-6000L));assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM vls_compute_node",Integer.class));
    }
    @Test void fixtureLookupAndReplayAreScopedToTheirOriginalBusinessReferenceAndKey() {
        String first="{\"merchant_charge_id\":\"fixture-first\",\"charge_quota\":\"2\"}",second="{\"merchant_charge_id\":\"fixture-tail\",\"charge_quota\":\"3\"}";
        assertEquals(ExternalBillingGateway.Status.SUCCEEDED,f.wallet.capture("fixture-key-1",first).status);
        assertEquals(ExternalBillingGateway.Status.NOT_FOUND,f.wallet.byReference("fixture-tail").status);
        assertEquals(ExternalBillingGateway.Status.SUCCEEDED,f.wallet.capture("fixture-key-2",second).status);
        assertEquals("fixture-first",f.wallet.byReference("fixture-first").charge.path("merchant_charge_id").asText());
        assertNotEquals(f.wallet.byKey("fixture-key-1").charge.path("ledger_entry_id"),f.wallet.byKey("fixture-key-2").charge.path("ledger_entry_id"));
        f.wallet.capture("fixture-key-1",first);assertEquals(5,f.wallet.captured);assertEquals(2,f.wallet.capturePosts);
        assertEquals(ExternalBillingGateway.Status.CONFLICT,f.wallet.capture("fixture-key-1",second).status);assertEquals(5,f.wallet.captured);
    }
    @Test void ambiguousStopSurvivesWorkerRestartWithoutResendingOrReleasingUntilConfirmed() {
        String id=accepted();running(id);
        doThrow(new ComputeProviderException(ComputeProviderException.Kind.UNKNOWN)).when(f.supplier).submit(any(),eq("stop"),anyString());
        f.runs.stop(id,f.payer);f.runs.tick(id);f.runs.tick(id);
        String operation=jdbc.queryForObject("SELECT stop_operation_id FROM vls_compute_billing_session",String.class);
        assertEquals("UNKNOWN",jdbc.queryForObject("SELECT power_stop_state FROM vls_compute_paid_run",String.class));
        registry.initialize();installPower();f.wallet.power="UNKNOWN";f.runs.tick(id);f.runs.tick(id);
        assertEquals("STOPPING",f.runs.get(id,f.payer).getState());assertTrue(f.wallet.remaining()>0);assertEquals(0,f.wallet.releasePosts);
        verify(f.supplier,times(1)).submit(any(),eq("stop"),eq(operation));
        stopped=Instant.now();f.wallet.power="STOPPED";f.runs.tick(id);settle(id);for(int i=0;i<5;i++)f.runs.tick(id);
        assertEquals("COMPLETED",f.runs.get(id,f.payer).getState(),()->"order="+jdbc.queryForList("SELECT state,error_code,power_stop_state FROM vls_compute_paid_run")+" session="+jdbc.queryForList("SELECT safety_state,risk_code,metered_until_ms,last_running_ms,physical_stop_observed_ms FROM vls_compute_billing_session")+" slices="+jdbc.queryForList("SELECT state,error_code,interval_start_ms,interval_end_ms FROM vls_compute_billing_slice"));assertEquals(0,f.wallet.remaining());
        verify(f.supplier,times(1)).submit(any(),eq("stop"),eq(operation));
    }
    @Test void lateHealthProofCannotMakeStoppedOrPendingOfficialResourceTrainable() {
        String id=accepted();running(id);ComputeNode snapshot=node();
        registry.requestedProbe(snapshot);assertEquals("CHECKING",node().getProbeState());
        registry.recordPower(snapshot,new ComputePowerProvider.Snapshot("STOPPED","UNKNOWN","FIXTURE_ONLY"));
        assertFalse(registry.recordProbe(snapshot,"READY","{\"contractVersion\":1,\"ready\":true}",snapshot.getHostKey()));
        assertEquals("STOPPED",node().getPowerState());assertFalse(ComputeAvailability.ready(node(),System.currentTimeMillis()));
        registry.recordPower(snapshot,new ComputePowerProvider.Snapshot("RUNNING","UNKNOWN","FIXTURE_ONLY"));registry.pending(snapshot,"original-stop","stop",true);
        assertFalse(registry.recordProbe(snapshot,"READY","{\"contractVersion\":1,\"ready\":true}",snapshot.getHostKey()));
    }
    @Test void officialConsumerHealthUsesAuthenticatedDynamicBindingWithoutStaticCatalogKey() throws Exception {
        try(DynamicHealth fixture=new DynamicHealth()) {
            assertTrue(fixture.health.refresh(-6000L).contains("通过"));
            assertEquals("READY",node().getProbeState());assertNull(node().getHostKey());assertNull(resource.getHostKey());
            assertTrue(fixture.health.refresh(-6000L).contains("五分钟"));
            verify(fixture.ssh,times(1)).open(any());verify(fixture.provider,times(1)).connectionSnapshot(any());
        }
    }
    @Test void dynamicProbeCannotRecordAKeyDifferentFromTheOriginalAuthenticatedBinding() throws Exception {
        try(DynamicHealth fixture=new DynamicHealth()) {
            when(fixture.connection.hostKey()).thenReturn("unverified-fixture-key");
            assertTrue(fixture.health.refresh(-6000L).contains("丢弃"));
            assertNotEquals("READY",node().getProbeState());assertNull(node().getHostKey());assertNull(resource.getHostKey());
        }
    }
    @Test void officialHealthWithoutAuthenticatedDynamicTrustStillRefusesSsh() throws Exception {
        try(DynamicHealth fixture=new DynamicHealth()) {
            ReflectionTestUtils.setField(fixture.runtime,"hostProof",null);
            assertThrows(RuntimeException.class,()->fixture.health.refresh(-6000L));
            verify(fixture.ssh,never()).open(any());assertNotEquals("READY",node().getProbeState());
            assertNull(node().getHostKey());assertNull(resource.getHostKey());
        }
    }
    class DynamicHealth implements AutoCloseable {
        final AutoDlRuntimeSsh runtime;
        final AutoDlProPowerProvider provider=mock(AutoDlProPowerProvider.class);
        final ComputeSsh ssh=mock(ComputeSsh.class);
        final ComputeSsh.Connection connection=mock(ComputeSsh.Connection.class);
        final ComputeHealthRefreshService health;
        DynamicHealth() throws Exception {
            String trustedKey=resource.getHostKey();
            resource.setHost(null);resource.setHostKey(null);resource.setPrivateKeyFile(null);resource.setPublicKeyFingerprint(null);
            registry.initialize();installPower();String id=accepted();running(id);
            jdbc.execute("CREATE ALIAS GET_LOCK FOR 'com.ruoyi.vlstream.test.vlstream.compute.ConfiguredComputeIntegrationTest.acquireLock'");
            jdbc.execute("CREATE ALIAS RELEASE_LOCK FOR 'com.ruoyi.vlstream.test.vlstream.compute.ConfiguredComputeIntegrationTest.releaseLock'");
            ObjectNode endpoint=f.json.createObjectNode().put("proxy_host","connect.fixture.seetacloud.com").put("ssh_port",23456).put("root_password","SYNTHETIC_HEALTH_PASSWORD");
            when(provider.connectionSnapshot(any())).thenAnswer(call->{assertFalse(org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive());return endpoint;});
            runtime=new AutoDlRuntimeSsh(registry,provider,jdbc);
            AutoDlJupyterHostProof proof=mock(AutoDlJupyterHostProof.class);when(proof.read(endpoint)).thenReturn(trustedKey);ReflectionTestUtils.setField(runtime,"hostProof",proof);
            doAnswer(call->{assertFalse(org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive());try(AutoDlRuntimeSsh.Binding binding=runtime.require(call.getArgument(0))){assertEquals(trustedKey,binding.key);}return null;}).when(ssh).requireDeploymentIdentity(any());
            when(ssh.open(any())).thenAnswer(call->{try(AutoDlRuntimeSsh.Binding binding=runtime.require(call.getArgument(0))){assertEquals(trustedKey,binding.key);}return connection;});
            when(connection.hostKey()).thenReturn(trustedKey);when(connection.execute(anyString(),eq(180))).thenReturn("VLS_PROBE={\"contractVersion\":1,\"ready\":true}");
            ReflectionTestUtils.setField(nodes,"ssh",ssh);ReflectionTestUtils.setField(nodes,"runtimeSsh",runtime);
            health=new ComputeHealthRefreshService(jdbc,nodes,new org.springframework.jdbc.datasource.DataSourceTransactionManager(jdbc.getDataSource()));
        }
        @Override public void close(){runtime.destroy();}
    }
    @Test void officialTrainingEnqueuesFrozenTargetAndStopWaitsForItsArchiveBeforePowerOff() throws Exception {
        String id=accepted();running(id);
        DefaultListableBeanFactory beans=new DefaultListableBeanFactory();beans.registerSingleton("paid",f.runs);ReflectionTestUtils.setField(nodes,"paidRuns",beans.getBeanProvider(ComputePaidRunService.class));
        ComputeNode snapshot=node();assertTrue(registry.recordProbe(snapshot,"READY","{\"contractVersion\":1,\"ready\":true}",snapshot.getHostKey()));
        for(String column:new String[]{"training_id BIGINT","container_record_id BIGINT","dataset_id BIGINT","version_id BIGINT","annotation_type VARCHAR(40)","snapshot_json TEXT","base_model TEXT","options_json TEXT","run_dir TEXT"})jdbc.execute("ALTER TABLE vls_cloud_training_job ADD COLUMN "+column);
        jdbc.execute("ALTER TABLE vls_cloud_training_job ALTER COLUMN job_state SET DEFAULT 'QUEUED'");
        jdbc.execute("CREATE TABLE vls_algorithm_training(id BIGINT PRIMARY KEY,tenant_id VARCHAR(64),dataset_id BIGINT,train_status VARCHAR(32),progress INT,epoch_total INT,epoch_current INT,config_params TEXT,log_path TEXT,error_message TEXT,onnx_conversion_status VARCHAR(32),om_conversion_status VARCHAR(32),update_time TIMESTAMP)");
        jdbc.update("INSERT INTO vls_algorithm_training(id,tenant_id,train_status) VALUES(1,'tenant-test','pending')");
        AlgorithmTraining task=new AlgorithmTraining();task.setId(1L);task.setTenantId("tenant-test");task.setCreateUser("actor-test");task.setAlgorithmId(2L);task.setTaskName("Official fixture");task.setTrainStatus(AlgorithmTrainingStatusEnum.pending);
        IVlsAlgorithmTrainingService trainings=mock(IVlsAlgorithmTrainingService.class);when(trainings.selectAlgorithmTrainingById(1L)).thenReturn(task);
        VlsAlgorithmMapper algorithms=mock(VlsAlgorithmMapper.class);Algorithm algorithm=new Algorithm();algorithm.setTenantId("tenant-test");algorithm.setCategory(AlgorithmCategoryEnum.detect);when(algorithms.selectById(2L)).thenReturn(algorithm);
        DataManagementService data=mock(DataManagementService.class);AlgorithmAnnotation project=new AlgorithmAnnotation();project.setAnnotationType("object_detection");when(data.project(3L)).thenReturn(project);
        DatasetSnapshot dataset=CloudComputeContractTest.snapshot();when(data.snapshot(3L)).thenReturn(dataset);DatasetVersion version=new DatasetVersion();version.setId(4L);version.setSnapshotJson(f.json.writeValueAsString(dataset));when(data.saveVersion(eq(3L),any())).thenReturn(version);
        IVlsContainerInstanceService containers=mock(IVlsContainerInstanceService.class);when(containers.saveTaskRecord(any())).thenAnswer(call->{ContainerInstance instance=call.getArgument(0);instance.setId(5L);return true;});
        CloudTrainingService training=new CloudTrainingService(jdbc,nodes,data,mock(TrainingPublicationService.class),trainings,containers,algorithms,f.json);
        ReflectionTestUtils.setField(training,"modelObjects",CloudComputeContractTest.archiveStorage());
        ComputeRequests.Start request=new ComputeRequests.Start();request.setNodeId(-6000L);request.setDatasetId(3L);request.setModelSource("preset");request.setEpochs(1);
        training.start(1L,request);
        CloudTrainingJob job=jdbc.queryForObject("SELECT * FROM vls_cloud_training_job",new BeanPropertyRowMapper<>(CloudTrainingJob.class));
        assertEquals(-6000L,job.getNodeId());assertEquals("@preset/detect",job.getBaseModel());assertEquals(node().getPublicInstanceKey(),job.getPublicInstanceKey());registry.verifyJob(job,node());
        assertFalse(job.getOptionsJson().contains("SYNTHETIC_OFFICIAL_API"));assertFalse(job.getOptionsJson().contains("official_ed25519"));
        f.runs.stop(id,f.payer);f.runs.tick(id);assertEquals(1,jdbc.queryForObject("SELECT cancel_requested FROM vls_cloud_training_job",Integer.class));verify(f.supplier,never()).submit(any(),eq("stop"),anyString());
        jdbc.update("UPDATE vls_cloud_training_job SET job_state='ARCHIVING'");f.runs.tick(id);verify(f.supplier,never()).submit(any(),eq("stop"),anyString());
        jdbc.update("UPDATE vls_cloud_training_job SET job_state='COMPLETED'");f.runs.tick(id);f.runs.tick(id);settle(id);for(int i=0;i<5;i++)f.runs.tick(id);
        assertEquals("COMPLETED",f.runs.get(id,f.payer).getState());assertEquals(0,f.wallet.remaining());verify(f.supplier,times(1)).submit(any(),eq("stop"),anyString());assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM vls_compute_node",Integer.class));
    }
}
