package com.ruoyi.vlstream.test.vlstream.compute;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.ruoyi.vlstream.test.vlstream.config.ModelHubProperties;
import com.ruoyi.vlstream.test.vlstream.service.ModelArtifactObjectStore;
import com.sun.net.httpserver.HttpServer;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionTemplate;
import static org.junit.jupiter.api.Assertions.*;

@Tag("dev")
public class UnifiedComputeCatalogTest {
    final ObjectMapper json = new ObjectMapper();
    final ComputeCredentialCipher cipher = new ComputeCredentialCipher("0123456789abcdef0123456789abcdef");
    JdbcTemplate jdbc;
    ComputeCatalogProperties properties;
    ConfiguredComputeRegistry registry;

    @BeforeEach void setup() {
        DriverManagerDataSource source = new DriverManagerDataSource("jdbc:h2:mem:catalog_" + UUID.randomUUID()
            + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1", "sa", "");
        jdbc = new JdbcTemplate(source);
        jdbc.execute("CREATE TABLE vls_compute_node(id BIGINT,host VARCHAR(253),port INT,gpu_index INT,provider VARCHAR(32),provider_instance_id VARCHAR(100))");
        jdbc.execute("CREATE TABLE vls_cloud_training_job(id VARCHAR(40),node_id BIGINT,options_json TEXT,run_dir TEXT,job_state VARCHAR(32))");
        jdbc.execute("CREATE TABLE vls_shared_training_workspace_cleanup(job_id VARCHAR(40) PRIMARY KEY)");
        jdbc.execute("CREATE TABLE vls_cloud_ai_run(node_id BIGINT,snapshot_json TEXT,state VARCHAR(32))");
        jdbc.execute("CREATE TABLE vls_cloud_device_run(node_id BIGINT,snapshot_json TEXT,state VARCHAR(32))");
        jdbc.execute("CREATE TABLE vls_compute_paid_run(node_id BIGINT,quote_snapshot TEXT,active_instance_key VARCHAR(100),usage_id VARCHAR(40))");
        jdbc.execute("CREATE TABLE vls_compute_billing_session(usage_id VARCHAR(40),control_snapshot TEXT)");
        jdbc.execute("CREATE TABLE vls_compute_public_instance(provider VARCHAR(32),provider_instance_id VARCHAR(100),instance_key VARCHAR(100))");
        jdbc.execute("CREATE ALIAS GET_LOCK FOR 'com.ruoyi.vlstream.test.vlstream.compute.UnifiedComputeCatalogTest.acquireLock'");
        jdbc.execute("CREATE ALIAS RELEASE_LOCK FOR 'com.ruoyi.vlstream.test.vlstream.compute.UnifiedComputeCatalogTest.releaseLock'");
        ModelHubProperties deployment = new ModelHubProperties();
        deployment.setBaseUrl("http://127.0.0.1:1");
        deployment.setAppId("catalog-app"); deployment.setSecretKey("catalog-app-secret");
        properties = new ComputeCatalogProperties(deployment);
        registry = registry();
    }

    public static int acquireLock(String name, int seconds) { return 1; }
    public static int releaseLock(String name) { return 1; }

    ConfiguredComputeRegistry registry() {
        ConfiguredComputeRegistry value = new ConfiguredComputeRegistry(new ConfiguredComputeProperties(), new ComputeTrustedSelfAssetsProperties(), json, jdbc);
        ReflectionTestUtils.setField(value, "catalogProperties", properties);
        value.initialize(); return value;
    }

    ConfiguredComputeProperties.Resource resource(long revision) throws Exception {
        ConfiguredComputeProperties.Resource value = new ConfiguredComputeProperties.Resource();
        value.setExecutionRevision(revision); value.setNodeId(-300L); value.setCode("company-new-gpu"); value.setAssetId("asset-new-gpu");
        value.setLegacyNodeIds(Collections.singletonList(300L)); value.setName("New company GPU"); value.setGpuModel("A100");
        value.setTenantId("company"); value.setHost("192.168.55.10"); value.setUsername("trainer"); value.setHostKey(hostKey());
        value.setPythonPath("/opt/vls/bin/python"); value.setWorkDir("/work/vls/localhost"); value.setAuthMode("PASSWORD"); value.setPassword("fixture-password");
        value.setQueueRoot("/var/lib/vls-shared");
        ConfiguredComputeProperties.EnvironmentRuntime runtime = new ConfiguredComputeProperties.EnvironmentRuntime();
        runtime.setEnvironmentId("localhost"); runtime.setPythonPath(value.getPythonPath()); runtime.setWorkDir(value.getWorkDir());
        value.setEnvironmentRuntimes(Collections.singletonList(runtime)); return value;
    }

    String hostKey() throws Exception {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream(); DataOutputStream wire = new DataOutputStream(bytes);
        byte[] type = "ssh-ed25519".getBytes(StandardCharsets.US_ASCII); wire.writeInt(type.length); wire.write(type);
        wire.writeInt(32); wire.write(new byte[32]); return Base64.getEncoder().encodeToString(bytes.toByteArray());
    }

    ConfiguredComputeProperties.Resource official(long revision) throws Exception {
        ConfiguredComputeProperties.Resource value = resource(revision); value.setProvider("autodl"); value.setNodeId(-6000L);
        value.setCode("official-autodl"); value.setUsername("root"); value.setInstanceId("pro-123456abcdef");
        value.setAccountScope("official-account"); value.setAuthMode("DEPLOYMENT_KEY"); value.setPassword(null);
        value.setHost(null); value.setHostKey(null); value.setProviderApiToken("fixture-provider-token");
        value.setLegacyNodeIds(Collections.emptyList());
        ConfiguredComputeProperties.FixedPrice price = new ConfiguredComputeProperties.FixedPrice();
        price.setPerInstanceHour(new java.math.BigDecimal("13.00")); value.setFixedPrice(price); return value;
    }

    void install(ConfiguredComputeProperties.Resource current, ConfiguredComputeProperties.Resource... history) {
        registry.installCatalog(Collections.singletonList(current), Arrays.asList(history), true);
    }

    void active(ComputeNode node) throws Exception {
        String options = json.createObjectNode().set("configuredResource", json.valueToTree(registry.snapshot(node))).toString();
        jdbc.update("INSERT INTO vls_cloud_training_job VALUES('active',?,?,?,'RUNNING')", node.getId(), options, node.getWorkDir() + "/active");
    }

    @Test void publicDirectoryProjectsOnlyDisplayFieldsAndNeverGrantsExecution() throws Exception {
        WorkUpPublicMarket directory = new WorkUpPublicMarket(properties, registry, json);
        ObjectNode row = json.createObjectNode().put("name","Shared").put("billingType","FREE")
            .put("id","-99").put("canManage",true).put("schedulable",true).put("canClaim",true);
        row.putObject("specifications").put("gpuLabel","P100").put("password","private");
        ComputeMarketService.Resource result = directory.project(row, 0);
        assertEquals("public-0", result.getId());
        assertFalse(result.isWorkUpStatusProvided());
        for (String remote : Arrays.asList("FREE", "OCCUPIED", "OWNED", "invalid")) {
            ComputeMarketService.Resource card = directory.project(row.put("executionOccupancy", remote), 1);
            assertTrue(card.isWorkUpStatusProvided());
            assertEquals("FREE".equals(remote) || "OCCUPIED".equals(remote) ? remote : "UNKNOWN", card.getExecutionOccupancy());
            assertFalse(card.isCanClaim() || card.isCanOperate() || card.isSchedulable() || card.isPaidAdmissionEnabled());
        }
        assertEquals("UNKNOWN",result.getExecutionOccupancy());
        assertFalse(result.isCanManage() || result.isCanClaim() || result.isSchedulable() || result.isCanOperate());
        assertEquals(Collections.singletonMap("gpuLabel","P100"),result.getSpecifications());
        assertTrue(registry.allIds().isEmpty());
    }

    @Test void legacyPlatformRowNeedsBothExplicitAliasAndVerifiedExecutionTarget() throws Exception {
        ConfiguredComputeProperties.Resource value = resource(1);
        install(value, value);
        ComputeNode old = new ComputeNode();
        org.springframework.beans.BeanUtils.copyProperties(registry.resolve(-300L), old);
        old.setId(300L); old.setConfigurationManaged(false); old.setTenantId("000000");
        old.setAuthMode(ComputeDeploymentSshIdentity.KEY); old.setConfigurationPassword(null);
        assertTrue(registry.replaces(old));
        assertEquals("000000", old.getTenantId());
        old.setTenantId("another-tenant"); assertFalse(registry.replaces(old));
        old.setTenantId("000000"); old.setResourceScope("PRIVATE"); assertFalse(registry.replaces(old));
        old.setResourceScope("PLATFORM"); old.setHostKey(null); assertFalse(registry.replaces(old));
        old.setHostKey("different"); assertFalse(registry.replaces(old));
        old.setHostKey(value.getHostKey()); old.setPasswordCipher("other"); assertFalse(registry.replaces(old));
        old.setPasswordCipher(null); old.setId(301L); assertFalse(registry.replaces(old));
        old.setId(300L); old.setWorkDir("/other"); assertFalse(registry.replaces(old));
        old.setWorkDir(value.getWorkDir()); old.setGpuIndex(1); assertFalse(registry.replaces(old));
    }

    @Test void additionalPrivateNetworkMachineUsesApprovedCatalogIdentityAndPasswordWithoutHardcodedHosts() throws Exception {
        ConfiguredComputeProperties.Resource value = resource(1);
        value.setSpecifications(new LinkedHashMap<>()); value.getSpecifications().put("cpuCount", 32); value.getSpecifications().put("password", "never-public");
        install(value, value); ComputeNode node = registry.resolve(-300L);
        assertEquals(-300L, registry.resolve(300L).getId()); assertEquals("fixture-password", node.getConfigurationPassword());
        ComputeTrustedSelfPolicy policy = new ComputeTrustedSelfPolicy(new ComputeTrustedSelfAssetsProperties());
        assertEquals("asset-new-gpu", policy.requireAsset(node).getAssetId());
        ComputeSharedQueueProperties queue = new ComputeSharedQueueProperties(); queue.setEnvironmentId("localhost");
        assertDoesNotThrow(() -> new ComputeSharedQueueService(queue, policy, jdbc, json).requireTarget(node));
        registry.requireAdmission(node);
        String visible = json.writeValueAsString(node);
        assertFalse(visible.contains("fixture-password")); assertFalse(visible.contains("never-public")); assertFalse(visible.contains("catalogDefinition"));
        assertEquals(32, node.getSpecifications().get("cpuCount"));
    }

    @Test void metadataRefreshRetainsHealthButChangedTargetResetsIt() throws Exception {
        ConfiguredComputeProperties.Resource first = resource(1); install(first, first);
        ComputeNode node = registry.resolve(-300L); assertTrue(registry.recordProbe(node, "READY", "{\"ready\":true}", node.getHostKey()));
        ConfiguredComputeProperties.Resource second = resource(2); second.setName("Renamed"); install(second, first, second);
        assertEquals("READY", registry.resolve(-300L).getProbeState()); assertEquals("Renamed", registry.resolve(-300L).getName());
        ConfiguredComputeProperties.Resource third = resource(3); third.setHost("192.168.55.11"); install(third, first, second, third);
        assertEquals("UNTESTED", registry.resolve(-300L).getProbeState());
    }

    @Test void targetChangeWaitsForCommittedTaskAndRestartRecoversOriginalRevision() throws Exception {
        ConfiguredComputeProperties.Resource first = resource(1); install(first, first); ComputeNode old = registry.resolve(-300L); active(old);
        ConfiguredComputeProperties.Resource second = resource(2); second.setHost("192.168.55.11"); install(second, first, second);
        assertEquals(old.getHost(), registry.resolve(-300L).getHost()); assertThrows(RuntimeException.class, () -> registry.requireAdmission(old));
        registry = registry(); install(second, first, second);
        assertEquals(1, registry.resolve(-300L).getConfigurationRevision()); assertEquals(old.getHost(), registry.resolve(-300L).getHost());
        jdbc.update("UPDATE vls_cloud_training_job SET job_state='COMPLETED'"); install(second, first, second);
        assertEquals("192.168.55.11", registry.resolve(-300L).getHost()); registry.requireAdmission(registry.resolve(-300L));
    }

    @Test void terminalJobPinsItsOriginalTargetUntilWorkspaceCleanupCompletes() throws Exception {
        ConfiguredComputeProperties.Resource first = resource(1);
        install(first, first);
        ComputeNode original = registry.resolve(-300L);
        active(original);
        jdbc.update("UPDATE vls_cloud_training_job SET job_state='COMPLETED' WHERE id='active'");
        jdbc.update("INSERT INTO vls_shared_training_workspace_cleanup(job_id) VALUES ('active')");

        ConfiguredComputeProperties.Resource second = resource(2);
        second.setHost("192.168.55.11");
        install(second, first, second);
        assertEquals(original.getHost(), registry.resolve(-300L).getHost());
        assertThrows(RuntimeException.class, () -> registry.requireAdmission(original));

        registry = registry();
        install(second, first, second);
        assertEquals(1, registry.resolve(-300L).getConfigurationRevision());
        assertEquals(original.getHost(), registry.resolve(-300L).getHost());

        jdbc.update("DELETE FROM vls_shared_training_workspace_cleanup WHERE job_id='active'");
        install(second, first, second);
        ComputeNode replacement = registry.resolve(-300L);
        assertEquals(2, replacement.getConfigurationRevision());
        assertEquals("192.168.55.11", replacement.getHost());
        assertDoesNotThrow(() -> registry.requireAdmission(replacement));
    }

    @Test void deletionAndDisableBlockAdmissionWhileOriginalTargetRemainsAvailable() throws Exception {
        ConfiguredComputeProperties.Resource first = resource(1); install(first, first); ComputeNode old = registry.resolve(-300L); active(old);
        ConfiguredComputeProperties.Resource deleted = resource(2); deleted.setDeleted(true); deleted.setEnabled(false); deleted.setPublished(false);
        install(deleted, first, deleted);
        assertEquals(old.getHost(), registry.resolve(-300L).getHost()); assertThrows(RuntimeException.class, () -> registry.requireAdmission(old));
        registry = registry(); install(deleted, first, deleted); assertEquals(old.getHost(), registry.resolve(-300L).getHost());
        jdbc.update("UPDATE vls_cloud_training_job SET job_state='COMPLETED'"); install(deleted, first, deleted);
        assertTrue(registry.published().isEmpty());
    }

    @Test void catalogFailurePreservesRecoveryAndStopsNewAdmission() throws Exception {
        ConfiguredComputeProperties.Resource value = resource(1); install(value, value); ComputeNode old = registry.resolve(-300L);
        registry.catalogUnavailable(); assertEquals(old.getHost(), registry.resolve(-300L).getHost());
        assertFalse(registry.resolve(-300L).isCatalogAdmissionAllowed()); assertThrows(RuntimeException.class, () -> registry.requireAdmission(old));
        install(value, value); registry.requireAdmission(registry.resolve(-300L));
    }

    @Test void startupWithoutCatalogKeepsReservedIdentitiesUnavailableWithoutDatabaseFallback() {
        assertTrue(registry.contains(-300L));
        com.ruoyi.common.exception.ServiceException unavailable = assertThrows(com.ruoyi.common.exception.ServiceException.class, () -> registry.resolve(-300L));
        assertEquals(ConfiguredComputeRegistry.UNAVAILABLE, unavailable.getCode());
    }

    @Test void failedPersistenceAndMissingActiveRevisionDoNotReplaceTrustedState() throws Exception {
        ConfiguredComputeProperties.Resource first = resource(1); install(first, first); ComputeNode old = registry.resolve(-300L); active(old);
        ConfiguredComputeProperties.Resource second = resource(2); second.setHost("192.168.55.11");
        AtomicBoolean persisted = new AtomicBoolean();
        assertThrows(RuntimeException.class, () -> registry.installCatalog(Collections.singletonList(second), Collections.singletonList(second), true, () -> persisted.set(true)));
        assertFalse(persisted.get()); assertEquals(old.getHost(), registry.resolve(-300L).getHost());
        jdbc.update("UPDATE vls_cloud_training_job SET job_state='COMPLETED'");
        assertThrows(RuntimeException.class, () -> registry.installCatalog(Collections.singletonList(second), Arrays.asList(first, second), true, () -> { throw new IllegalStateException("fixture-disk-full"); }));
        assertEquals(old.getHost(), registry.resolve(-300L).getHost());
    }

    @Test void otherExecutionEnvironmentPinsSharedPhysicalTargetUsingItsOwnRuntimeProfile() throws Exception {
        ConfiguredComputeProperties.Resource first = resource(1);
        ConfiguredComputeProperties.EnvironmentRuntime vm = new ConfiguredComputeProperties.EnvironmentRuntime();
        vm.setEnvironmentId("vm"); vm.setPythonPath(first.getPythonPath()); vm.setWorkDir("/work/vls/vm");
        first.setEnvironmentRuntimes(Arrays.asList(first.getEnvironmentRuntimes().get(0), vm)); install(first, first);
        ComputeNode foreign = registry.resolve(-300L); foreign.setWorkDir(vm.getWorkDir());
        ObjectNode resource = json.valueToTree(registry.snapshot(foreign)); resource.put("executionEnvironment", "vm");
        jdbc.update("INSERT INTO vls_cloud_training_job VALUES('vm-active',-300,?,'/vm/active','RUNNING')",
            json.createObjectNode().set("configuredResource", resource).toString());
        ConfiguredComputeProperties.Resource second = resource(2); second.setHost("192.168.55.11"); install(second, first, second);
        assertEquals("192.168.55.10", registry.resolve(-300L).getHost());
        assertThrows(RuntimeException.class, () -> registry.requireAdmission(registry.resolve(-300L)));
    }

    @Test void coordinatedCatalogLoadsWhileAnotherEnvironmentRunsCloudDetection() throws Exception {
        ObjectNode response = document(resource(3));
        ObjectNode data = (ObjectNode) response.path("data");
        data.put("leaseCoordination", "deployment-v1");
        ObjectNode other = executionJson(official(2));
        ((ArrayNode) data.path("resources")).add(other);
        ((ArrayNode) data.path("versions")).add(other);
        jdbc.update("INSERT INTO vls_cloud_device_run VALUES(-300,?,'RUNNING')",
            "{\"executionScope\":\"vm:multi\",\"resource\":{\"executionEnvironment\":\"vm\","
                + "\"executionRevision\":3,\"targetFingerprint\":\"vm-target\"}}");

        AtomicReference<ObjectNode> directory = new AtomicReference<>(response);
        HttpServer server = serveCatalog(directory);
        try {
            UnifiedComputeCatalog client = new UnifiedComputeCatalog(properties, registry, cipher, json);
            client.start();
            ComputeSharedQueueProperties queue = new ComputeSharedQueueProperties();
            queue.setCatalog(properties);
            assertEquals("localhost", queue.getEnvironmentId());
            assertFalse(registry.resolve(-300L).isCatalogAdmissionAllowed());
            assertThrows(com.ruoyi.common.exception.ServiceException.class, () -> registry.requireAdmission(registry.resolve(-300L)));
            registry.requireAdmission(registry.resolve(-6000L));

            directory.set(null);
            properties.assignEnvironment(null);
            registry = registry();
            client = new UnifiedComputeCatalog(properties, registry, cipher, json);
            client.start();
            assertEquals("localhost", queue.getEnvironmentId());
            assertFalse(registry.resolve(-6000L).isCatalogAdmissionAllowed());

            directory.set(response);
            jdbc.update("UPDATE vls_cloud_device_run SET state='COMPLETED'");
            client.refresh();
            registry.requireAdmission(registry.resolve(-300L));
        } finally { server.stop(0); }
    }

    @Test void foreignRunBlocksStaleAdmissionWithoutReplacingLocalFrozenTarget() throws Exception {
        properties.assignEnvironment("localhost");
        properties.enableDeploymentLeases();
        ConfiguredComputeProperties.Resource first = resource(1);
        install(first, first);
        ComputeNode original = registry.resolve(-300L);
        active(original);
        jdbc.update("INSERT INTO vls_cloud_ai_run VALUES(-300,?,'RUNNING')",
            "{\"executionScope\":\"vm:single\",\"resource\":{\"executionRevision\":2,\"targetFingerprint\":\"vm-target\"}}");
        assertThrows(com.ruoyi.common.exception.ServiceException.class, () -> registry.requireAdmission(original));
        ConfiguredComputeProperties.Resource second = resource(2);
        second.setHost("192.168.55.11");
        install(second, first, second);
        assertEquals(original.getHost(), registry.resolve(-300L).getHost());
        assertFalse(registry.resolve(-300L).isCatalogAdmissionAllowed());
        assertThrows(com.ruoyi.common.exception.ServiceException.class, () -> install(second, second));
    }

    @Test void newCloudRunsRejectDisabledAndChangedExecutionTargets() throws Exception {
        ConfiguredComputeProperties.Resource first = resource(1); install(first, first);
        ObjectNode frozen = json.valueToTree(registry.snapshot(registry.resolve(-300L)));
        registry.requireRunAdmission(-300L, frozen);
        ConfiguredComputeProperties.Resource changed = resource(2); changed.setHost("192.168.55.11"); install(changed, first, changed);
        assertThrows(RuntimeException.class, () -> registry.requireRunAdmission(-300L, frozen));
        changed.setEnabled(false); install(changed, first, changed);
        assertThrows(RuntimeException.class, () -> registry.requireRunAdmission(-300L, json.valueToTree(registry.snapshot(registry.resolve(-300L)))));
    }

    @Test void staleInstanceCannotAdmitAnotherTargetBesideTheCommittedActiveRevision() throws Exception {
        ConfiguredComputeProperties.Resource first = resource(1); install(first, first);
        ConfiguredComputeRegistry stale = registry(); stale.installCatalog(Collections.singletonList(first), Collections.singletonList(first), true);
        ConfiguredComputeProperties.Resource second = resource(2); second.setHost("192.168.55.11"); install(second, first, second);
        ComputeNode old = stale.resolve(-300L); stale.requireAdmission(old); active(old);
        assertThrows(RuntimeException.class, () -> registry.requireAdmission(registry.resolve(-300L)));
    }

    @Test void credentialRefreshRejectsAPreviouslyReadAdmissionSnapshot() throws Exception {
        ConfiguredComputeProperties.Resource first = resource(1); install(first, first); ComputeNode stale = registry.resolve(-300L);
        ConfiguredComputeProperties.Resource second = resource(2); second.setPassword("rotated-fixture-password"); install(second, first, second);
        assertThrows(RuntimeException.class, () -> registry.requireAdmission(stale)); registry.requireAdmission(registry.resolve(-300L));
    }

    @Test void admissionUsesFreshRowsBeyondTheCallersRepeatableReadSnapshot() throws Exception {
        ConfiguredComputeProperties.Resource first = resource(1); install(first, first);
        ConfiguredComputeRegistry stale = registry(); stale.installCatalog(Collections.singletonList(first), Collections.singletonList(first), true);
        ConfiguredComputeProperties.Resource second = resource(2); second.setHost("192.168.55.11"); install(second, first, second);
        TransactionTemplate transaction = new TransactionTemplate(new DataSourceTransactionManager(jdbc.getDataSource()));
        transaction.setIsolationLevel(org.springframework.transaction.TransactionDefinition.ISOLATION_REPEATABLE_READ);
        transaction.execute(status -> {
            assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM vls_cloud_training_job", Integer.class));
            CompletableFuture.runAsync(() -> new TransactionTemplate(new DataSourceTransactionManager(jdbc.getDataSource())).execute(other -> {
                ComputeNode node = stale.resolve(-300L); stale.requireAdmission(node);
                try { active(node); } catch (Exception failure) { throw new RuntimeException(failure); }
                return null;
            })).join();
            assertThrows(RuntimeException.class, () -> registry.requireAdmission(registry.resolve(-300L)));
            return null;
        });
    }

    @Test void failedLockReleaseDestroysConnectionBeforeReturningItToPool() throws Exception {
        javax.sql.DataSource source = org.mockito.Mockito.mock(javax.sql.DataSource.class);
        java.sql.Connection connection = org.mockito.Mockito.mock(java.sql.Connection.class);
        java.sql.PreparedStatement acquire = org.mockito.Mockito.mock(java.sql.PreparedStatement.class);
        java.sql.ResultSet acquired = org.mockito.Mockito.mock(java.sql.ResultSet.class);
        org.mockito.Mockito.when(source.getConnection()).thenReturn(connection);
        org.mockito.Mockito.when(connection.prepareStatement("SELECT GET_LOCK(?,15)")).thenReturn(acquire);
        org.mockito.Mockito.when(acquire.executeQuery()).thenReturn(acquired);
        org.mockito.Mockito.when(acquired.next()).thenReturn(true); org.mockito.Mockito.when(acquired.getInt(1)).thenReturn(1);
        org.mockito.Mockito.when(connection.prepareStatement("SELECT RELEASE_LOCK(?)")).thenThrow(new java.sql.SQLException("fixture-timeout"));
        ComputeCatalogLease.acquire(source).close();
        org.mockito.InOrder order = org.mockito.Mockito.inOrder(connection);
        order.verify(connection).abort(org.mockito.ArgumentMatchers.any()); order.verify(connection).close();
    }

    @Test void legacyAliasesRemainAvailableAfterTheyAreRemovedFromCurrentMetadata() throws Exception {
        ConfiguredComputeProperties.Resource first = resource(1); install(first, first);
        ConfiguredComputeProperties.Resource second = resource(2); second.setLegacyNodeIds(Collections.emptyList()); install(second, first, second);
        assertEquals(-300L, registry.resolve(300L).getId());
    }

    @Test void centralCompanyPublicationBindingsKeepHistoricalIdentityAfterRetirementAndRestart() throws Exception {
        ConfiguredComputeProperties.Resource first = official(1); first.setLegacyNodeIds(Collections.singletonList(792022144331380001L)); install(first, first);
        ConfiguredComputeProperties.Resource second = official(2); second.setInstanceId("pro-abcdef123456"); second.setDeleted(true);
        install(second, first, second);
        assertEquals(Collections.singleton("pro-123456abcdef"), registry.centralizedCompanyOfferBindings().get(792022144331380001L));
        registry.catalogUnavailable();
        assertEquals(Collections.singleton("pro-123456abcdef"), registry.centralizedCompanyOfferBindings().get(792022144331380001L));
        registry = registry(); install(second, first, second);
        assertEquals(Collections.singleton("pro-123456abcdef"), registry.centralizedCompanyOfferBindings().get(792022144331380001L));
    }

    @Test void paidOrderRetainsOriginalInstanceTokenAndPriceDuringChangesAndRestart() throws Exception {
        ConfiguredComputeProperties.Resource first = official(1); install(first, first); ComputeNode old = registry.resolve(-6000L);
        ObjectNode quote = json.createObjectNode().set("configuredResource", json.valueToTree(registry.snapshot(old)));
        jdbc.update("INSERT INTO vls_compute_paid_run VALUES(-6000,?,'original-instance','usage-1')", quote.toString());
        ConfiguredComputeProperties.Resource second = official(2); second.setInstanceId("pro-abcdef123456"); second.setProviderApiToken("new-provider-token");
        second.getFixedPrice().setPerInstanceHour(new java.math.BigDecimal("20.00")); install(second, first, second);
        assertEquals("pro-123456abcdef", registry.resolve(-6000L).getProviderInstanceId());
        assertEquals("fixture-provider-token", registry.providerToken(registry.resolve(-6000L))); assertEquals("13.00", registry.resolve(-6000L).getUserHourlyPrice());
        registry = registry(); install(second, first, second);
        assertEquals("fixture-provider-token", registry.providerToken(registry.resolve(-6000L)));
        assertThrows(RuntimeException.class, () -> registry.requireAdmission(registry.resolve(-6000L)));
    }

    @Test void legacyYamlNullAndCatalogEmptyOptionalFieldsKeepFrozenFingerprint() throws Exception {
        ConfiguredComputeProperties.Resource old = official(1); old.setExecutionRevision(0);
        ConfiguredComputeProperties legacy = new ConfiguredComputeProperties(); legacy.setResources(Collections.singletonList(old));
        ConfiguredComputeRegistry yaml = new ConfiguredComputeRegistry(legacy, new ComputeTrustedSelfAssetsProperties(), json, jdbc); yaml.initialize();
        String frozen = String.valueOf(yaml.snapshot(yaml.resolve(-6000L)).get("targetFingerprint"));
        jdbc.update("INSERT INTO vls_compute_paid_run VALUES(-6000,?,'original-instance','usage-1')",
            "{\"configuredResource\":{\"targetFingerprint\":\"" + frozen + "\"}}");
        ConfiguredComputeProperties.Resource platform = official(1); platform.setPrivateKeyFile(""); platform.setPublicKeyFingerprint(""); platform.setHostKey("");
        install(platform, platform);
        assertEquals(frozen, registry.snapshot(registry.resolve(-6000L)).get("targetFingerprint"));
    }

    @Test void directoryCannotAssignOneMachineToTwoEnvironments() throws Exception {
        ConfiguredComputeProperties.Resource platform = official(1);
        ConfiguredComputeProperties.EnvironmentRuntime vm = new ConfiguredComputeProperties.EnvironmentRuntime();
        vm.setEnvironmentId("vm"); vm.setPythonPath("/root/vm/bin/python"); vm.setWorkDir("/root/vm/work");
        platform.setEnvironmentRuntimes(Arrays.asList(platform.getEnvironmentRuntimes().get(0), vm));
        UnifiedComputeCatalog client = new UnifiedComputeCatalog(properties, registry, cipher, json);
        assertThrows(IllegalArgumentException.class,
            () -> ReflectionTestUtils.invokeMethod(client, "apply", document(platform), false));
    }

    @Test void refreshWaitsForAdmissionTransactionThenRetainsItsCommittedSnapshot() throws Exception {
        ConfiguredComputeProperties.Resource first = resource(1); install(first, first);
        ConfiguredComputeProperties.Resource second = resource(2); second.setHost("192.168.55.11");
        CountDownLatch admitted = new CountDownLatch(1), commit = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<?> submit = pool.submit(() -> new TransactionTemplate(new DataSourceTransactionManager(jdbc.getDataSource())).execute(status -> {
                ComputeNode node = registry.resolve(-300L); registry.requireAdmission(node); admitted.countDown();
                try { assertTrue(commit.await(5, TimeUnit.SECONDS)); active(node); } catch (Exception failure) { throw new RuntimeException(failure); }
                return null;
            }));
            assertTrue(admitted.await(5, TimeUnit.SECONDS));
            Future<?> refresh = pool.submit(() -> install(second, first, second));
            assertThrows(TimeoutException.class, () -> refresh.get(100, TimeUnit.MILLISECONDS));
            commit.countDown(); submit.get(5, TimeUnit.SECONDS); refresh.get(5, TimeUnit.SECONDS);
            assertEquals("192.168.55.10", registry.resolve(-300L).getHost());
        } finally { commit.countDown(); pool.shutdownNow(); }
    }

    @Test void separateIdentityRequiresBothValuesAndCoordinatedAssignment() throws Exception {
        properties.setExecutionAppId("vm-app");
        UnifiedComputeCatalog catalog = new UnifiedComputeCatalog(properties, registry, cipher, json);
        assertThrows(IllegalStateException.class, () -> catalog.request("executionCatalog", new byte[0]));
        String secret = "fixture-execution-secret-000000000001";
        properties.setExecutionSecret(secret);
        properties.setSnapshotFile(testDirectory().resolve("vm.snapshot").toString());
        ObjectNode response = document(resource(1));
        ObjectNode data = (ObjectNode) response.path("data");
        Set<String> calls = ConcurrentHashMap.newKeySet();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/compute/v1/", exchange -> {
            com.sun.net.httpserver.Headers h = exchange.getRequestHeaders();
            boolean ok = "catalog-app".equals(h.getFirst("appid")) && "catalog-app-secret".equals(h.getFirst("secretkey"))
                && "vm-app".equals(h.getFirst("X-Vls-Execution-Id")) && secret.equals(h.getFirst("X-Vls-Execution-Key"));
            if (ok) calls.add(exchange.getRequestURI().getPath());
            byte[] body = response.toString().getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(ok ? 200 : 403, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
        properties.getDeployment().setBaseUrl("http://127.0.0.1:" + server.getAddress().getPort());
        try {
            data.put("executionAppId", "vm-app");
            catalog.refresh();
            assertNull(properties.getEnvironmentId());
            data.put("leaseCoordination", "deployment-v1").put("executionAppId", "catalog-app");
            catalog.refresh();
            assertNull(properties.getEnvironmentId());
            data.put("executionAppId", "vm-app");
            catalog.refresh();
            assertTrue(properties.usesDeploymentLeases());
            registry.requireAdmission(registry.resolve(-300L));
            for (String action : Arrays.asList("executionAcquire", "executionOccupancy", "executionRelease"))
                catalog.request(action, "{}".getBytes(StandardCharsets.UTF_8));
            assertEquals(4, calls.size());
        } finally { server.stop(0); }
    }

    @Test void authenticatedHttpCatalogCachesOnlyEncryptedContentAndRecoversDuringOutage() throws Exception {
        ConfiguredComputeProperties.Resource value = resource(1); ObjectNode document = document(value);
        AtomicBoolean failure = new AtomicBoolean(); AtomicBoolean authenticated = new AtomicBoolean();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/bus/apaas-deployment-service/compute/v1/executionCatalog", exchange -> {
            authenticated.set("POST".equals(exchange.getRequestMethod())
                && "app".equals(exchange.getRequestHeaders().getFirst("requesttype"))
                && "catalog-gateway-token".equals(exchange.getRequestHeaders().getFirst("accesstoken"))
                && "catalog-app".equals(exchange.getRequestHeaders().getFirst("appid"))
                && "catalog-app-secret".equals(exchange.getRequestHeaders().getFirst("secretkey")));
            byte[] body = document.toString().getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(!authenticated.get() ? 400 : failure.get() ? 503 : 200, body.length); exchange.getResponseBody().write(body); exchange.close();
        }); server.start();
        Path directory = testDirectory(); properties.setSnapshotFile(directory.resolve("catalog.snapshot").toString());
        properties.getDeployment().setGuestToken("catalog-gateway-token");
        properties.getDeployment().setBaseUrl("http://127.0.0.1:" + server.getAddress().getPort() + "/bus/apaas-deployment-service/");
        try {
            UnifiedComputeCatalog catalog = new UnifiedComputeCatalog(properties, registry, cipher, json); catalog.refresh();
            assertTrue(authenticated.get()); registry.requireAdmission(registry.resolve(-300L));
            String saved = new String(Files.readAllBytes(directory.resolve("catalog.snapshot")), StandardCharsets.UTF_8);
            assertTrue(saved.startsWith("v1:")); assertFalse(saved.contains("fixture-password"));
            failure.set(true); catalog.refresh(); assertFalse(registry.resolve(-300L).isCatalogAdmissionAllowed());
            registry = registry(); new UnifiedComputeCatalog(properties, registry, cipher, json).start();
            assertEquals("192.168.55.10", registry.resolve(-300L).getHost()); assertFalse(registry.resolve(-300L).isCatalogAdmissionAllowed());
            properties.getDeployment().setSecretKey("different-caller-secret");
            properties.assignEnvironment(null);
            registry = registry(); new UnifiedComputeCatalog(properties, registry, cipher, json).start();
            assertTrue(registry.published().isEmpty()); assertNull(properties.getEnvironmentId());
        } finally { server.stop(0); }
    }

    @Test void gatewayTokenDoesNotBypassDeploymentApplicationAuthorization() throws Exception {
        ConfiguredComputeProperties.Resource value = resource(1); install(value, value);
        ObjectNode denied = document(value); denied.put("code", 4001);
        denied.put("msg", "算力执行目录尚未配置服务应用授权");
        AtomicBoolean gatewayAccepted = new AtomicBoolean();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/compute/v1/executionCatalog", exchange -> {
            gatewayAccepted.set("catalog-gateway-token".equals(exchange.getRequestHeaders().getFirst("accesstoken")));
            byte[] body = denied.toString().getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, body.length); exchange.getResponseBody().write(body); exchange.close();
        }); server.start();
        Path snapshot = testDirectory().resolve("denied.snapshot");
        properties.setSnapshotFile(snapshot.toString());
        properties.getDeployment().setGuestToken("catalog-gateway-token");
        properties.getDeployment().setBaseUrl("http://127.0.0.1:" + server.getAddress().getPort());
        try {
            new UnifiedComputeCatalog(properties, registry, cipher, json).refresh();
            assertTrue(gatewayAccepted.get()); assertTrue(Files.exists(snapshot));
            assertNull(properties.getEnvironmentId());
            assertEquals(4001, json.readTree(cipher.decrypt(new String(Files.readAllBytes(snapshot), StandardCharsets.UTF_8)))
                .path("catalog").path("code").asInt());
            assertEquals(value.getHost(), registry.resolve(-300L).getHost());
            assertFalse(registry.resolve(-300L).isCatalogAdmissionAllowed());
        } finally { server.stop(0); }
    }

    @Test void directDeploymentWithoutGatewayTokenRetainsServiceApplicationAuthentication() throws Exception {
        AtomicBoolean authenticated = new AtomicBoolean();
        ObjectNode document = document(resource(1));
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/compute/v1/executionCatalog", exchange -> {
            authenticated.set(exchange.getRequestHeaders().getFirst("accesstoken") == null
                && "catalog-app".equals(exchange.getRequestHeaders().getFirst("appid"))
                && "catalog-app-secret".equals(exchange.getRequestHeaders().getFirst("secretkey")));
            byte[] body = document.toString().getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(authenticated.get() ? 200 : 403, body.length);
            exchange.getResponseBody().write(body); exchange.close();
        }); server.start();
        properties.setSnapshotFile(testDirectory().resolve("direct.snapshot").toString());
        properties.getDeployment().setBaseUrl("http://127.0.0.1:" + server.getAddress().getPort());
        try {
            new UnifiedComputeCatalog(properties, registry, cipher, json).refresh();
            assertTrue(authenticated.get()); registry.requireAdmission(registry.resolve(-300L));
        } finally { server.stop(0); }
    }

    @Test void invalidDirectoryCannotGrantAccessToAnotherEnvironmentsMachine() throws Exception {
        ConfiguredComputeProperties.Resource first = resource(1), vmOnly = resource(1);
        vmOnly.setCode("vm-only-gpu"); vmOnly.setNodeId(-301L); vmOnly.setAssetId("vm-only-asset"); vmOnly.setHost("192.168.55.11");
        vmOnly.setLegacyNodeIds(Collections.emptyList()); vmOnly.getEnvironmentRuntimes().get(0).setEnvironmentId("vm");
        ObjectNode document = document(first); ((com.fasterxml.jackson.databind.node.ArrayNode) document.path("data").path("resources")).add(executionJson(vmOnly));
        ((com.fasterxml.jackson.databind.node.ArrayNode) document.path("data").path("versions")).add(executionJson(vmOnly));
        UnifiedComputeCatalog client = new UnifiedComputeCatalog(properties, registry, cipher, json);
        assertThrows(IllegalArgumentException.class, () -> ReflectionTestUtils.invokeMethod(client, "apply", document, false));
        assertTrue(registry.published().isEmpty());
        assertNull(properties.getEnvironmentId());
    }

    @Test void workUpLegacyCatalogPublishesTwoFreeNodesAndTheExistingPaidNode() throws Exception {
        ConfiguredComputeProperties.Resource first = resource(3), second = resource(2), paid = official(2);
        first.setCode("company-first-gpu"); first.setNodeId(-173L);
        second.setCode("company-second-gpu"); second.setNodeId(-99L); second.setHost("192.168.55.11");
        second.setAssetId("asset-second-gpu"); second.setLegacyNodeIds(Collections.singletonList(301L));
        ObjectNode legacy = legacyDocument(first, second, paid);
        ArrayNode versions = (ArrayNode) legacy.path("data").path("versions");
        versions.add(executionJson(first).put("executionRevision", 1));
        versions.add(executionJson(first).put("executionRevision", 2));
        versions.add(executionJson(second).put("executionRevision", 1));
        versions.add(executionJson(paid).put("executionRevision", 1));
        HttpServer server = serveCatalog(new AtomicReference<>(legacy));
        try {
            new UnifiedComputeCatalog(properties, registry, cipher, json).refresh();
            assertEquals("localhost", properties.getEnvironmentId());
            registry.requireAdmission(registry.resolve(-173L));
            registry.requireAdmission(registry.resolve(-99L));
            assertEquals(0, new java.math.BigDecimal("13").compareTo(new java.math.BigDecimal(registry.resolve(-6000L).getUserHourlyPrice())));
            assertEquals(3, registry.published().size());
        } finally { server.stop(0); }
    }

    @Test void authenticatedLegacyCatalogKeepsOnlyTheCommonProfileAndRecoversDuringOutage() throws Exception {
        ConfiguredComputeProperties.Resource first = resource(2), second = resource(1), paid = official(1);
        second.setCode("company-second-gpu"); second.setNodeId(-301L); second.setHost("192.168.55.11");
        second.setAssetId("asset-second-gpu"); second.setLegacyNodeIds(Collections.singletonList(301L));
        paid.setEnvironmentRuntimes(Arrays.asList(vmRuntime(), paid.getEnvironmentRuntimes().get(0)));
        ConfiguredComputeProperties.Resource unpublished = resource(1);
        unpublished.setCode("unpublished-vm-gpu"); unpublished.setNodeId(-302L); unpublished.setHost("192.168.55.12");
        unpublished.setAssetId("unpublished-vm-asset"); unpublished.setLegacyNodeIds(Collections.singletonList(302L));
        unpublished.setPublished(false); unpublished.setEnvironmentRuntimes(Collections.singletonList(vmRuntime()));
        ConfiguredComputeProperties.Resource foreignHistory = resource(1);
        foreignHistory.setLegacyNodeIds(Collections.singletonList(880L));
        foreignHistory.setEnvironmentRuntimes(Collections.singletonList(vmRuntime()));
        ObjectNode legacy = legacyDocument(first, second, paid, unpublished);
        ((ArrayNode) legacy.path("data").path("versions")).add(executionJson(foreignHistory));
        AtomicReference<ObjectNode> response = new AtomicReference<>(legacy);
        HttpServer server = serveCatalog(response);
        try {
            new UnifiedComputeCatalog(properties, registry, cipher, json).refresh();
            assertEquals("localhost", properties.getEnvironmentId());
            registry.requireAdmission(registry.resolve(-300L)); registry.requireAdmission(registry.resolve(301L));
            assertEquals("/work/vls/localhost", registry.resolve(-6000L).getWorkDir());
            assertEquals(3, registry.published().size());
            assertThrows(RuntimeException.class, () -> registry.resolve(-302L));
            assertThrows(RuntimeException.class, () -> registry.resolve(880L));

            response.set(null);
            registry = registry();
            properties.assignEnvironment(null);
            new UnifiedComputeCatalog(properties, registry, cipher, json).start();
            assertEquals("localhost", properties.getEnvironmentId());
            assertFalse(registry.resolve(-300L).isCatalogAdmissionAllowed());
            assertEquals("192.168.55.11", registry.resolve(-301L).getHost());
        } finally { server.stop(0); }
    }

    @Test void ambiguousOrPartiallyUpgradedCatalogDoesNotEnableLegacyAdmission() throws Exception {
        ConfiguredComputeProperties.Resource first = resource(1);
        first.setEnvironmentRuntimes(Arrays.asList(first.getEnvironmentRuntimes().get(0), vmRuntime()));
        UnifiedComputeCatalog client = new UnifiedComputeCatalog(properties, registry, cipher, json);
        assertThrows(IllegalArgumentException.class,
            () -> ReflectionTestUtils.invokeMethod(client, "apply", legacyDocument(first), false));
        ObjectNode partial = document(resource(1));
        ((ObjectNode) partial.path("data")).remove("executionAppId");
        assertThrows(IllegalArgumentException.class, () -> ReflectionTestUtils.invokeMethod(client, "apply", partial, false));
        assertTrue(registry.published().isEmpty());
        assertNull(properties.getEnvironmentId());
    }

    @Test void modernAssignmentCannotDowngradeAcrossRefreshRevocationOrRestart() throws Exception {
        ConfiguredComputeProperties.Resource first = resource(1);
        ObjectNode modern = document(first);
        ObjectNode legacy = legacyDocument(first);
        AtomicReference<ObjectNode> response = new AtomicReference<>(modern);
        HttpServer server = serveCatalog(response);
        try {
            UnifiedComputeCatalog client = new UnifiedComputeCatalog(properties, registry, cipher, json);
            client.refresh();
            registry.requireAdmission(registry.resolve(-300L));
            response.set(legacy);
            client.refresh();
            assertFalse(registry.resolve(-300L).isCatalogAdmissionAllowed());

            registry = registry();
            properties.assignEnvironment(null);
            client = new UnifiedComputeCatalog(properties, registry, cipher, json);
            client.start();
            assertFalse(registry.resolve(-300L).isCatalogAdmissionAllowed());
            response.set(json.createObjectNode().put("code", 4001));
            client.refresh();
            assertNull(properties.getEnvironmentId());

            response.set(legacy);
            registry = registry();
            new UnifiedComputeCatalog(properties, registry, cipher, json).start();
            assertTrue(registry.published().isEmpty());
        } finally { server.stop(0); }
    }

    @Test void coordinationRemainsRequiredOnRestartAndRejectsAnUncoordinatedDirectory() throws Exception {
        ConfiguredComputeProperties.Resource resource = resource(8);
        ObjectNode coordinated = document(resource);
        ((ObjectNode) coordinated.path("data")).put("leaseCoordination", "deployment-v1");
        AtomicReference<ObjectNode> response = new AtomicReference<>(coordinated);
        HttpServer server = serveCatalog(response);
        try {
            UnifiedComputeCatalog client = new UnifiedComputeCatalog(properties, registry, cipher, json);
            client.refresh();
            assertTrue(properties.usesDeploymentLeases());
            registry.requireAdmission(registry.resolve(-300L));
            response.set(document(resource));
            client.refresh();
            assertFalse(registry.resolve(-300L).isCatalogAdmissionAllowed());

            registry = registry();
            properties.assignEnvironment(null);
            ReflectionTestUtils.setField(properties, "leaseCoordination", false);
            new UnifiedComputeCatalog(properties, registry, cipher, json).start();
            assertTrue(properties.usesDeploymentLeases());
            assertFalse(registry.resolve(-300L).isCatalogAdmissionAllowed());
        } finally { server.stop(0); }
    }

    @Test void unauthorizedStandaloneInstallFallsBackToLocalScopeWithoutGrantingCompanyCatalog() throws Exception {
        java.util.concurrent.atomic.AtomicInteger status = new java.util.concurrent.atomic.AtomicInteger(403);
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/compute/v1/executionCatalog", exchange -> respond(exchange, status.get()));
        server.start();
        Path snapshot = testDirectory().resolve("standalone-denied.snapshot");
        properties.setSnapshotFile(snapshot.toString());
        properties.getDeployment().setBaseUrl("http://127.0.0.1:" + server.getAddress().getPort());
        try {
            new UnifiedComputeCatalog(properties, registry, cipher, json).refresh();
            assertNull(properties.getEnvironmentId());
            assertTrue(registry.published().isEmpty());
            assertTrue(properties.isStandaloneFallback());

            ComputeSharedQueueProperties shared = new ComputeSharedQueueProperties();
            shared.setCatalog(properties);
            assertEquals("local", shared.getEnvironmentId());
            shared.setEnvironmentId("  ");
            assertEquals("local", shared.getEnvironmentId());
            shared.setEnvironmentId("localhost");
            assertEquals("localhost", shared.getEnvironmentId());

            status.set(503);
            ComputeCatalogProperties restarted = new ComputeCatalogProperties(properties.getDeployment());
            restarted.setSnapshotFile(snapshot.toString());
            registry = registry();
            ReflectionTestUtils.setField(registry, "catalogProperties", restarted);
            new UnifiedComputeCatalog(restarted, registry, cipher, json).start();
            assertTrue(restarted.isStandaloneFallback());
            assertNull(restarted.getEnvironmentId());
            assertTrue(registry.published().isEmpty());
        } finally { server.stop(0); }
    }

    @Test void separateExecutionIdentityNeverFallsBackToLocalScopeOnDenial() throws Exception {
        properties.setExecutionAppId("vm-app");
        properties.setExecutionSecret("fixture-execution-secret-000000000001");
        properties.setSnapshotFile(testDirectory().resolve("separate-denied.snapshot").toString());
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/compute/v1/executionCatalog", exchange -> respond(exchange, 403));
        server.start();
        properties.getDeployment().setBaseUrl("http://127.0.0.1:" + server.getAddress().getPort());
        try {
            new UnifiedComputeCatalog(properties, registry, cipher, json).refresh();
            assertFalse(properties.isStandaloneFallback());
            assertNull(properties.getEnvironmentId());
            ComputeSharedQueueProperties shared = new ComputeSharedQueueProperties();
            shared.setCatalog(properties);
            shared.setEnvironmentId("localhost");
            assertNull(shared.getEnvironmentId());
        } finally { server.stop(0); }
    }

    @Test void transientOutageBeforeAuthorizationDoesNotFallBackToLocalScope() throws Exception {
        properties.setSnapshotFile(testDirectory().resolve("outage.snapshot").toString());
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/compute/v1/executionCatalog", exchange -> respond(exchange, 503));
        server.start();
        properties.getDeployment().setBaseUrl("http://127.0.0.1:" + server.getAddress().getPort());
        try {
            new UnifiedComputeCatalog(properties, registry, cipher, json).refresh();
            assertFalse(properties.isStandaloneFallback());
            assertNull(properties.getEnvironmentId());
            ComputeSharedQueueProperties shared = new ComputeSharedQueueProperties();
            shared.setCatalog(properties);
            shared.setEnvironmentId("localhost");
            assertNull(shared.getEnvironmentId());
        } finally { server.stop(0); }
    }

    @Test void revokedAuthoritativeSnapshotWithoutSeparateIdentityFallsBackToLocalScopeAndStillBlocksLegacyDowngrade() throws Exception {
        ConfiguredComputeProperties.Resource first = resource(1);
        ObjectNode modern = document(first);
        ObjectNode legacy = legacyDocument(first);
        AtomicReference<ObjectNode> payload = new AtomicReference<>(modern);
        java.util.concurrent.atomic.AtomicInteger status = new java.util.concurrent.atomic.AtomicInteger(200);
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/compute/v1/executionCatalog", exchange -> {
            try (java.io.InputStream in = exchange.getRequestBody()) {
                byte[] drain = new byte[256];
                while (in.read(drain) != -1) { }
            }
            ObjectNode document = payload.get();
            byte[] body = document == null ? "{}".getBytes(StandardCharsets.UTF_8)
                : document.toString().getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(status.get(), body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
        Path snapshot = testDirectory().resolve("revoked-authoritative.snapshot");
        properties.setSnapshotFile(snapshot.toString());
        properties.getDeployment().setBaseUrl("http://127.0.0.1:" + server.getAddress().getPort());
        try {
            UnifiedComputeCatalog initial = new UnifiedComputeCatalog(properties, registry, cipher, json);
            initial.refresh();
            assertEquals("localhost", properties.getEnvironmentId());

            status.set(403);
            payload.set(null);
            initial.refresh();
            assertNull(properties.getEnvironmentId());

            ComputeCatalogProperties restarted = new ComputeCatalogProperties(properties.getDeployment());
            restarted.setSnapshotFile(snapshot.toString());
            registry = registry();
            ReflectionTestUtils.setField(registry, "catalogProperties", restarted);
            UnifiedComputeCatalog client = new UnifiedComputeCatalog(restarted, registry, cipher, json);
            client.start();
            assertNull(restarted.getEnvironmentId());
            assertTrue(registry.published().isEmpty());
            assertTrue(restarted.isStandaloneFallback());

            ComputeSharedQueueProperties shared = new ComputeSharedQueueProperties();
            shared.setCatalog(restarted);
            assertEquals("local", shared.getEnvironmentId());
            shared.setEnvironmentId("localhost");
            assertEquals("localhost", shared.getEnvironmentId());

            status.set(200);
            payload.set(legacy);
            client.refresh();
            assertTrue(registry.published().isEmpty());
        } finally { server.stop(0); }
    }

    private static void respond(com.sun.net.httpserver.HttpExchange exchange, int status) throws java.io.IOException {
        try (java.io.InputStream in = exchange.getRequestBody()) {
            byte[] drain = new byte[256];
            while (in.read(drain) != -1) { }
        }
        byte[] body = "{}".getBytes(StandardCharsets.UTF_8);
        exchange.sendResponseHeaders(status, body.length);
        exchange.getResponseBody().write(body);
        exchange.close();
    }

    private ConfiguredComputeProperties.EnvironmentRuntime vmRuntime() {
        ConfiguredComputeProperties.EnvironmentRuntime vm = new ConfiguredComputeProperties.EnvironmentRuntime();
        vm.setEnvironmentId("vm"); vm.setPythonPath("/root/vm/bin/python"); vm.setWorkDir("/root/vm/work");
        return vm;
    }

    private HttpServer serveCatalog(AtomicReference<ObjectNode> response) throws Exception {
        Path snapshot = testDirectory().resolve("legacy.snapshot");
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/compute/v1/executionCatalog", exchange -> {
            boolean authenticated = "POST".equals(exchange.getRequestMethod())
                && "app".equals(exchange.getRequestHeaders().getFirst("requesttype"))
                && "catalog-app".equals(exchange.getRequestHeaders().getFirst("appid"))
                && "catalog-app-secret".equals(exchange.getRequestHeaders().getFirst("secretkey"));
            ObjectNode document = response.get();
            byte[] body = document == null ? new byte[0] : document.toString().getBytes(StandardCharsets.UTF_8);
            int status = document == null ? 503 : 200;
            exchange.sendResponseHeaders(authenticated ? status : 403, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        }); server.start();
        properties.setSnapshotFile(snapshot.toString());
        properties.getDeployment().setBaseUrl("http://127.0.0.1:" + server.getAddress().getPort());
        return server;
    }

    private ObjectNode legacyDocument(ConfiguredComputeProperties.Resource... resources) {
        ObjectNode document = json.createObjectNode().put("code", 200);
        ObjectNode data = document.putObject("data");
        ArrayNode current = data.putArray("resources"), versions = data.putArray("versions");
        for (ConfiguredComputeProperties.Resource resource : resources) {
            current.add(executionJson(resource));
            versions.add(executionJson(resource));
        }
        return document;
    }

    ObjectNode document(ConfiguredComputeProperties.Resource resource) {
        ObjectNode document = json.createObjectNode(); document.put("code", 200); ObjectNode data = document.putObject("data");
        data.put("executionAppId", "catalog-app");
        data.put("executionEnvironment", resource.getEnvironmentRuntimes().get(0).getEnvironmentId());
        data.putArray("resources").add(executionJson(resource)); data.putArray("versions").add(executionJson(resource)); return document;
    }
    ObjectNode executionJson(ConfiguredComputeProperties.Resource resource) {
        ObjectNode value = json.valueToTree(resource); value.put("password", resource.getPassword()); value.put("providerApiToken", resource.getProviderApiToken()); return value;
    }
    Path testDirectory() throws Exception {
        Path root = Paths.get(System.getProperty("user.dir")).toAbsolutePath();
        while (root != null && !Files.exists(root.resolve("AGENTS.md"))) root = root.getParent();
        assertNotNull(root); Path directory = root.resolve("codex/compute-platform-catalog-20261113/test-cache/" + UUID.randomUUID());
        Files.createDirectories(directory); return directory;
    }
}
