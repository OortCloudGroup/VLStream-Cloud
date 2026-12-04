package com.ruoyi.vlstream.test.vlstream.data;

import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.common.helper.TenantContextHolder;
import com.ruoyi.vlstream.test.vlstream.mapper.DataSampleMapper;
import com.ruoyi.vlstream.test.vlstream.mapper.VlsAlgorithmAnnotationMapper;
import com.ruoyi.vlstream.test.vlstream.mapper.VlsAnnotationInstanceMapper;
import com.ruoyi.vlstream.test.vlstream.mapper.VlsAnnotationLabelMapper;
import com.ruoyi.vlstream.test.vlstream.pojo.entity.AlgorithmAnnotation;
import com.ruoyi.vlstream.test.vlstream.pojo.entity.AnnotationImage;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;
import java.io.IOException;
import java.util.Collections;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

@Tag("dev")
class DataTrainingPublisherObjectStoreTest {
    DataManagementService data;
    TrainingDatasetArtifactService storage;
    PlatformTransactionManager transactions;
    DatasetVersion version;
    TrainingDatasetArtifact artifact;
    DataTrainingPublisher publisher;
    DatasetGenerationPreflight preflight;
    DatasetGenerationReport report;
    @BeforeEach void setUp() throws Exception {
        data = mock(DataManagementService.class); storage = mock(TrainingDatasetArtifactService.class); transactions = mock(PlatformTransactionManager.class);
        when(transactions.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        DatasetSnapshot snapshot = new DatasetSnapshot(); snapshot.setAnnotationType("object_detection"); snapshot.setSamples(java.util.Collections.emptyList());
        when(data.snapshotForVersion(1L)).thenReturn(snapshot);
        version = new DatasetVersion(); version.setId(2L);
        when(data.savePreparedTrainingVersion(eq(1L), any(DatasetGenerationReport.class))).thenReturn(version);
        artifact = new TrainingDatasetArtifact(); artifact.setId("11111111-1111-1111-1111-111111111111");
        when(storage.ensure(1L, version)).thenReturn(artifact);
        preflight = mock(DatasetGenerationPreflight.class); report = new DatasetGenerationReport();
        when(preflight.check(eq(1L), any())).thenReturn(report);
        publisher = new DataTrainingPublisher(data, storage, preflight);
    }
    @Test void publishesReferenceOnlyAfterFrozenVersionCommittedAndObjectVerified() throws Exception {
        assertTrue(publisher.publish(1L));
        assertEquals("2", report.getVersionId());
        org.mockito.InOrder order = inOrder(data, preflight, storage);
        order.verify(data).snapshotForVersion(1L);
        order.verify(preflight).check(eq(1L), any());
        order.verify(data).savePreparedTrainingVersion(1L, report);
        order.verify(storage).ensure(1L, version);
        order.verify(data).recordPublishedDataset(1L, 2L, artifact.getReference());
    }
    @Test void failedArchiveDoesNotMakeDatasetReady() throws Exception {
        when(storage.ensure(1L, version)).thenThrow(new IOException("upload failed"));
        assertThrows(ServiceException.class, () -> publisher.publish(1L));
        verify(data, never()).recordPublishedDataset(anyLong(), anyLong(), anyString());
    }
    @Test void checksWorkingMediaAndOnlyFreezesUnderTheUsersConditions() throws Exception {
        DatasetSnapshot prepared = new DatasetSnapshot();
        AnnotationImage sample = new AnnotationImage();
        sample.setId(12L);
        sample.setContentSha256("first-read");
        prepared.setSamples(java.util.Collections.singletonList(sample));
        report.setOriginalJson("original-working-set");
        report.setPrepared(prepared);
        assertEquals("CHECKED", publisher.checkCurrent(1L, false, null).getStatus());
        report.setRepartitioned(true);
        assertEquals("CHECKED", publisher.checkCurrent(1L, true, null).getStatus());
        String approved = report.getCheckedFingerprint();
        sample.setContentSha256("different-media");
        assertThrows(ServiceException.class, () -> publisher.checkCurrent(1L, true, approved));
        verify(data, never()).savePreparedTrainingVersion(anyLong(), any());
        sample.setContentSha256("first-read");
        assertEquals("READY", publisher.checkCurrent(1L, false, approved).getStatus());
        verify(data).recordPublishedDataset(1L, version.getId(), artifact.getReference());
    }

    @Test void conditionalGenerationPublishesCleanInputsAndExplainsValidationFailures() throws Exception {
        DatasetSnapshot prepared = new DatasetSnapshot();
        prepared.setSamples(java.util.Collections.emptyList());
        report.setPrepared(prepared);
        report.setOriginalJson("original-working-set");
        assertEquals("READY", publisher.checkCurrent(1L, true, null).getStatus());
        when(preflight.check(eq(1L), any())).thenThrow(new ServiceException("至少需要两张有标注的图片"));
        DatasetGenerationReport blocked = publisher.checkCurrent(1L, true, null);
        assertEquals("BLOCKED", blocked.getStatus());
        assertEquals("1", blocked.getDatasetId());
        verify(data, times(1)).savePreparedTrainingVersion(anyLong(), any());
    }
    @Test void concurrentDatasetEditDoesNotReplaceTheCurrentReference() {
        doThrow(new ServiceException("changed working set")).when(data).recordPublishedDataset(1L, 2L, artifact.getReference());
        assertThrows(ServiceException.class, () -> publisher.publish(1L));
        verify(storage, never()).listForDataset(anyLong());
    }
    @Test void blockedPreflightReturnsAllIssuesWithoutFreezingOrUploading() throws Exception {
        report.setStatus("BLOCKED"); report.getErrors().add(DataManagementService.map("imageId", "2096777217777467393"));
        assertEquals("BLOCKED", publisher.generate(1L).getStatus());
        verify(data, never()).savePreparedTrainingVersion(anyLong(), any());
        verify(storage, never()).ensure(anyLong(), any());
    }

    @Test void generationAcceptsOneHundredThousandSamplesAndRejectsTheNextBeforePreflight() throws Exception {
        VlsAlgorithmAnnotationMapper projects = mock(VlsAlgorithmAnnotationMapper.class);
        DataSampleMapper samples = mock(DataSampleMapper.class);
        VlsAnnotationLabelMapper labels = mock(VlsAnnotationLabelMapper.class);
        VlsAnnotationInstanceMapper instances = mock(VlsAnnotationInstanceMapper.class);
        DataManagementService input = new DataManagementService(projects, samples, labels, instances, null, null, null);
        DataTrainingPublisher withRealInput = new DataTrainingPublisher(input, storage, preflight);
        when(projects.selectOne(any())).thenReturn(new AlgorithmAnnotation());
        AnnotationImage sample = new AnnotationImage();
        sample.setId(42L);
        when(samples.selectList(any())).thenAnswer(call -> {
            com.baomidou.mybatisplus.core.conditions.query.QueryWrapper<?> query = call.getArgument(0);
            assertTrue(query.getSqlSegment().endsWith("LIMIT 100001"));
            return Collections.nCopies(100_000, sample);
        }).thenReturn(Collections.nCopies(100_001, sample));
        when(labels.selectList(any())).thenReturn(Collections.emptyList());
        when(instances.selectList(any())).thenReturn(Collections.emptyList());
        report.setStatus("BLOCKED");
        TenantContextHolder.setTenantId("tenant-a");
        try {
            assertSame(report, withRealInput.generate(1L));
            verify(preflight).check(eq(1L), argThat(snapshot -> snapshot.getSamples().size() == 100_000));
            clearInvocations(preflight, labels, instances);
            ServiceException failure = assertThrows(ServiceException.class, () -> withRealInput.generate(1L));
            assertTrue(failure.getMessage().contains("100000"));
            verifyNoInteractions(preflight, labels, instances, storage);
        } finally {
            TenantContextHolder.clear();
        }
    }
}
