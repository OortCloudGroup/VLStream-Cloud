package com.ruoyi.vlstream.test.vlstream.service;

import com.amazonaws.services.s3.model.ObjectMetadata;
import com.ruoyi.common.helper.TenantContextHolder;
import com.ruoyi.oss.core.OssClient;
import com.ruoyi.oss.factory.OssFactory.StorageTarget;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.mock.web.MockHttpServletResponse;
import com.ruoyi.vlstream.test.vlstream.pojo.entity.AlgorithmTraining;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.HashMap;
import java.util.Map;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@Tag("dev")
class ModelArtifactObjectStoreTest {
    private JdbcTemplate jdbc;
    private OssClient client;
    private ModelArtifactObjectStore store;
    private Path temp;

    @BeforeEach void setup() throws Exception {
        jdbc = mock(JdbcTemplate.class);
        client = mock(OssClient.class);
        store = spy(new ModelArtifactObjectStore(jdbc));
        doReturn(client).when(store).client(any());
        doReturn(null).when(store).find(anyString(), anyString());
        when(jdbc.update(anyString(), org.mockito.ArgumentMatchers.<Object>any())).thenReturn(1);
        temp = Paths.get(System.getProperty("model.test.dir", "../../codex/model-minio"));
        Files.createDirectories(temp);
        ReflectionTestUtils.setField(store, "tempDir", temp.toAbsolutePath().toString());
        TenantContextHolder.setTenantId("tenant-a");
        when(client.getConfigKey()).thenReturn("minio");
    }
    @AfterEach void cleanup() { TenantContextHolder.clear(); }

    @Test void publishesOnlyAfterReadbackHashAndSizeMatch() throws Exception {
        byte[] bytes = {1, 2, 3};
        ObjectMetadata metadata = new ObjectMetadata(); metadata.setContentLength(3);
        when(client.getObjectMetadata(anyString())).thenReturn(metadata);
        when(client.getObjectContent(anyString())).thenReturn(new ByteArrayInputStream(bytes));
        assertTrue(store.archive("/run/best.pt", "best.pt", local -> Files.write(local, bytes)));
        verify(jdbc).update(contains("storage_state='READY'"), eq("minio"), contains("models/"), eq("best.pt"), eq(3L), eq(ModelArtifactObjectStore.digest(new ByteArrayInputStream(bytes))), eq("tenant-a"), anyString(), anyString());
        try (java.util.stream.Stream<Path> files = Files.list(temp)) { assertFalse(files.anyMatch(p -> p.toString().endsWith(".part"))); }
    }

    @Test void checksumMismatchRemainsRetryableAndDoesNotPublish() throws Exception {
        ObjectMetadata metadata = new ObjectMetadata(); metadata.setContentLength(3);
        when(client.getObjectMetadata(anyString())).thenReturn(metadata);
        when(client.getObjectContent(anyString())).thenReturn(new ByteArrayInputStream(new byte[]{3, 2, 1}));
        assertThrows(IOException.class, () -> store.archive("/run/best.pt", "best.pt", local -> Files.write(local, new byte[]{1, 2, 3})));
        verify(jdbc).update(contains("storage_state='FAILED'"), anyString(), eq("tenant-a"), anyString(), anyString());
        verify(jdbc, never()).update(contains("storage_state='READY'"), any(), any(), any(), any(), any(), any(), any(), any());
    }

    @Test void readyArtifactNeverReadsRemoteAgain() throws Exception {
        doReturn(new ModelArtifactObjectStore.StoredArtifact("minio", "key", "best.pt", 3, "hash")).when(store).find("tenant-a", "/run/best.pt");
        assertTrue(store.archive("/run/best.pt", "best.pt", local -> { throw new IOException("SSH offline"); }));
        verifyNoInteractions(client, jdbc);
    }

    @Test void preflightChecksOnlyTheRegisteredObjectBeforeReservingCompute() throws Exception {
        String source = "/run/best.pt";
        String sha = ModelArtifactObjectStore.hash("abc");
        String key = "models/" + ModelArtifactObjectStore.hash("tenant-a") + "/"
            + ModelArtifactObjectStore.hash(source) + "/" + sha + "/best.pt";
        doReturn(new ModelArtifactObjectStore.StoredArtifact("fixed", key, "best.pt", 3, sha))
            .when(store).find("tenant-a", source);
        assertFalse(store.readable(source, sha, 4));
        assertFalse(store.readable(source, "changed", 3));
        assertFalse(store.readable("other", sha, 3));
        verifyNoInteractions(client);
        ObjectMetadata metadata = new ObjectMetadata();
        metadata.setContentLength(3);
        when(client.getObjectMetadata(key)).thenReturn(metadata);
        assertTrue(store.readable(source, sha, 3));
        metadata.setContentLength(2);
        assertFalse(store.readable(source, sha, 3));
        when(client.getObjectMetadata(key)).thenThrow(new IllegalStateException("offline"));
        assertThrows(ModelArtifactObjectStore.ArchiveReadException.class, () -> store.readable(source, sha, 3));
        verify(client, never()).getObjectContent(anyString());
        verify(store, times(3)).client("fixed");
    }

    @Test void inferenceResolvesTheOriginalStorageAgainAfterQueueing() throws Exception {
        String path = "cloud-training/7/job/weights/best.pt";
        byte[] bytes = {4, 8, 15, 16};
        String sha = ModelArtifactObjectStore.digest(new ByteArrayInputStream(bytes));
        String key = "models/" + ModelArtifactObjectStore.hash("tenant-a") + "/"
            + ModelArtifactObjectStore.hash(path) + "/" + sha + "/best.pt";
        OssClient cluster = mock(OssClient.class);
        doReturn(cluster).when(store).client("training-store");
        doReturn(new ModelArtifactObjectStore.StoredArtifact("training-store", key, "best.pt", bytes.length, sha))
            .when(store).find("tenant-a", path);
        ObjectMetadata metadata = new ObjectMetadata();
        metadata.setContentLength(bytes.length);
        when(cluster.getObjectMetadata(key)).thenReturn(metadata);
        when(cluster.getObjectContent(key)).thenReturn(new ByteArrayInputStream(bytes));
        assertTrue(store.readable(path, sha, bytes.length));
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        store.stream(store.inferenceArtifact(path, sha, bytes.length), output);
        assertArrayEquals(bytes, output.toByteArray());
        verify(cluster).getObjectMetadata(key);
        verify(cluster).getObjectContent(key);
        verifyNoInteractions(client);
    }

    @Test void queuedInferenceRefusesAChangedStorageKeyEvenWhenSizeAndDigestMatch() {
        String path = "cloud-training/7/job/weights/best.pt";
        String sha = ModelArtifactObjectStore.hash("same");
        String key = "models/" + ModelArtifactObjectStore.hash("tenant-b") + "/"
            + ModelArtifactObjectStore.hash(path) + "/" + sha + "/best.pt";
        doReturn(new ModelArtifactObjectStore.StoredArtifact("training-store", key, "best.pt", 4, sha))
            .when(store).find("tenant-a", path);
        assertNull(store.inferenceArtifact(path, sha, 4));
        verifyNoInteractions(client);
    }

    @Test void unavailableRegisteredArchiveDoesNotWriteSubstituteBytes() {
        ModelArtifactObjectStore.StoredArtifact original = new ModelArtifactObjectStore.StoredArtifact("fixed","original/key","best.pt",3,"hash");
        when(client.getObjectContent("original/key")).thenThrow(new IllegalStateException("unavailable private endpoint"));
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        assertThrows(ModelArtifactObjectStore.ArchiveReadException.class, () -> store.stream(original,output));
        assertEquals(0,output.size());
        verify(store).client("fixed");
        verify(client).getObjectContent("original/key");
        verifyNoMoreInteractions(client);
    }

    @Test void pinnedWritesAndReusesVerifiedBytesOnlyInTheOriginalStore() throws Exception {
        String location = "endpoint-a|Y|models";
        StorageTarget target = new StorageTarget("submitter", "models", ModelArtifactObjectStore.hash(location));
        OssClient pinned = mock(OssClient.class);
        doReturn(pinned).when(store).archiveClient(target);
        when(pinned.getConfigKey()).thenReturn("submitter");
        byte[] bytes = {1, 2, 3};
        String sha = ModelArtifactObjectStore.digest(new ByteArrayInputStream(bytes));
        String source = "/run/best.pt";
        String key = "models/" + ModelArtifactObjectStore.hash("tenant-a") + "/" + ModelArtifactObjectStore.hash(source) + "/" + sha + "/best.pt";
        ObjectMetadata metadata = new ObjectMetadata();
        metadata.setContentLength(bytes.length);
        when(pinned.getObjectMetadata(key)).thenReturn(metadata);
        when(pinned.getObjectContent(key)).thenAnswer(call -> new ByteArrayInputStream(bytes));
        assertTrue(store.archive(source, "best.pt", target, file -> Files.write(file, bytes)));
        verify(pinned).uploadFile(any(), eq(key), eq("application/octet-stream"));
        doReturn(new ModelArtifactObjectStore.StoredArtifact("submitter", key, "best.pt", 3, sha))
            .when(store).find("tenant-a", source);
        assertTrue(store.archive(source, "best.pt", target, file -> fail("READY should reuse original storage bytes")));
        when(pinned.getObjectContent(key)).thenReturn(new ByteArrayInputStream(new byte[]{3, 2, 1}));
        assertThrows(IOException.class, () -> store.archive(source, "best.pt", target, file -> fail("unexpected overwrite")));
        verify(pinned, times(1)).uploadFile(any(), eq(key), anyString());
        verifyNoInteractions(client);
        assertThrows(RuntimeException.class, () -> target.require("models", "another-endpoint|Y|models"));
        assertThrows(RuntimeException.class, () -> target.require("another-bucket", location));
    }

    @Test void pinnedReadyFromAnotherStoreOrLogicalObjectNeverOverwritesIt() {
        String path = "/run/best.pt";
        String sha = ModelArtifactObjectStore.hash("data");
        StorageTarget target = new StorageTarget("submitter", "models", ModelArtifactObjectStore.hash("endpoint|Y|models"));
        for (String config : new String[]{"worker-default", "submitter"}) {
            doReturn(new ModelArtifactObjectStore.StoredArtifact(config, "models/other-tenant/object", "best.pt", 4, sha))
                .when(store).find("tenant-a", path);
            assertThrows(IOException.class, () -> store.archive(path, "best.pt", target, file -> fail("unexpected overwrite")));
        }
        verify(store, never()).archiveClient(any());
        verifyNoInteractions(client, jdbc);
    }

    @Test void missingTenantCannotReadOrArchive() {
        TenantContextHolder.clear();
        assertThrows(IllegalStateException.class, () -> store.find("/run/best.pt"));
        assertThrows(IllegalStateException.class, () -> store.archive("/run/best.pt", "best.pt", local -> {}));
    }

    @Test void archivedDownloadsUseMinioAndTaskTenantWithoutSsh() throws Exception {
        RemoteModelArtifactService artifacts = new RemoteModelArtifactService();
        SSHService ssh = mock(SSHService.class);
        ReflectionTestUtils.setField(artifacts, "objectStore", store);
        ReflectionTestUtils.setField(artifacts, "sshService", ssh);
        ModelArtifactObjectStore.StoredArtifact stored = new ModelArtifactObjectStore.StoredArtifact("minio", "key", "best.pt", 3, "abc");
        doReturn(stored).when(store).find("tenant-a", "/run/best.pt");
        when(client.getObjectContent("key")).thenReturn(new ByteArrayInputStream(new byte[]{1, 2, 3}));
        TenantContextHolder.clear();
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        artifacts.streamForTenant("tenant-a", "/run/best.pt", "abc", bytes);
        assertArrayEquals(new byte[]{1, 2, 3}, bytes.toByteArray());
        assertThrows(IOException.class, () -> artifacts.streamForTenant("tenant-a", "/run/best.pt", "different", bytes));
        verifyNoInteractions(ssh);
    }

    @Test void activeLeaseDoesNotStartAnotherUpload() throws Exception {
        when(jdbc.update(contains("storage_state='COPYING'"), any(), any(), any())).thenReturn(0);
        assertFalse(store.archive("/run/best.pt", "best.pt", local -> fail("Lease must exclude another worker")));
        verifyNoInteractions(client);
    }

    @Test void archiveContinuesAfterMissingFileAndRestoresTenant() throws Exception {
        ModelArtifactObjectStore archiveStore = mock(ModelArtifactObjectStore.class);
        when(archiveStore.archive(eq("/missing.pt"), anyString(), any())).thenThrow(new IOException("missing"));
        ModelArtifactArchiveService service = new ModelArtifactArchiveService(jdbc, archiveStore, mock(RemoteModelArtifactService.class), mock(ModelClassFileService.class));
        Map<String,Object> row = new HashMap<>();
        row.put("tenant_id", "tenant-b"); row.put("training_id", 1L); row.put("pt", "/missing.pt"); row.put("onnx", "/good.onnx");
        service.archiveRow(row);
        verify(archiveStore).archive(eq("/good.onnx"), eq("good.onnx"), any());
        verify(archiveStore).archive(eq(ModelClassFileService.storagePath("/missing.pt")), eq("classes.yaml"), any());
        assertEquals("tenant-a", TenantContextHolder.getTenantId());
        service.close();
    }

    @Test void browserDownloadStreamsThroughArtifactService() throws Exception {
        ModelFileDownloadService download = new ModelFileDownloadService();
        IVlsAlgorithmTrainingService trainingService = mock(IVlsAlgorithmTrainingService.class);
        RemoteModelArtifactService artifacts = mock(RemoteModelArtifactService.class);
        ReflectionTestUtils.setField(download, "algorithmTrainingService", trainingService);
        ReflectionTestUtils.setField(download, "artifactService", artifacts);
        AlgorithmTraining training = new AlgorithmTraining(); training.setModelOutputPath("/run/best.pt");
        when(trainingService.getById(1L)).thenReturn(training);
        when(artifacts.inspect("/run/best.pt")).thenReturn(new RemoteModelArtifactService.ArtifactMetadata("best.pt", 3, "abc"));
        doAnswer(call -> { ((java.io.OutputStream)call.getArgument(1)).write(new byte[]{1,2,3}); return null; }).when(artifacts).stream(eq("/run/best.pt"), any());
        MockHttpServletResponse response = new MockHttpServletResponse();
        download.downloadTrainingModel(1L, "pt", response);
        assertArrayEquals(new byte[]{1,2,3}, response.getContentAsByteArray());
        assertEquals("3", response.getHeader("Content-Length"));
        assertEquals("abc", response.getHeader("X-Model-SHA256"));
    }
}
