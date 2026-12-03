package com.ruoyi.vlstream.test.vlstream.data;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.common.helper.TenantContextHolder;
import com.ruoyi.vlstream.test.vlstream.mapper.DataSampleMapper;
import com.ruoyi.vlstream.test.vlstream.mapper.DatasetVersionMapper;
import com.ruoyi.vlstream.test.vlstream.mapper.VlsAlgorithmAnnotationMapper;
import com.ruoyi.vlstream.test.vlstream.mapper.VlsAnnotationInstanceMapper;
import com.ruoyi.vlstream.test.vlstream.mapper.VlsAnnotationLabelMapper;
import com.ruoyi.vlstream.test.vlstream.pojo.entity.AlgorithmAnnotation;
import com.ruoyi.vlstream.test.vlstream.pojo.entity.AnnotationImage;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;

import java.util.Collections;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.*;

@Tag("dev")
class DataSampleQualityBatchTest {
    private final VlsAlgorithmAnnotationMapper projects = mock(VlsAlgorithmAnnotationMapper.class);
    private final DataSampleMapper samples = mock(DataSampleMapper.class);
    private final DatasetVersionMapper versions = mock(DatasetVersionMapper.class);
    private final DataManagementService service = new DataManagementService(projects, samples,
        mock(VlsAnnotationLabelMapper.class), mock(VlsAnnotationInstanceMapper.class), versions,
        new ObjectMapper(), mock(DataMediaStorage.class));
    private final AlgorithmAnnotation lockedProject = new AlgorithmAnnotation();
    private final AnnotationImage current = new AnnotationImage();
    private final DataRequests.Batch request = new DataRequests.Batch();

    @BeforeEach
    void prepareReview() {
        TenantContextHolder.setTenantId("quality-test");
        lockedProject.setId(10L);
        lockedProject.setDatasetPath("vls-dataset://original");
        current.setId(21L);
        current.setImageName("frame.jpg");
        current.setDatasetSplit("train");
        current.setQualityStatus("pending");
        when(versions.lockProject(10L, "quality-test")).thenReturn(lockedProject);
        when(projects.selectOne(any())).thenReturn(lockedProject);
        when(samples.selectList(any())).thenReturn(Collections.singletonList(current));

        DataRequests.SampleQualityExpectation preview = new DataRequests.SampleQualityExpectation();
        preview.setImageName(current.getImageName());
        preview.setQualityStatus(current.getQualityStatus());
        preview.setQualityNote("");
        preview.setDatasetSplit(current.getDatasetSplit());
        preview.setDatasetPath(lockedProject.getDatasetPath());
        request.setExpected(preview);
        request.setIds(Collections.singletonList(current.getId()));
        request.setAction("low");
        request.setNote("模糊");
    }

    @AfterEach
    void clearTenant() {
        TenantContextHolder.clear();
    }

    @Test
    void rejectsTrainingPackagePublishedAfterPreview() {
        lockedProject.setDatasetPath("vls-dataset://newly-published");
        assertConflictWithoutWrite();
        assertEquals("vls-dataset://newly-published", lockedProject.getDatasetPath());
    }

    @Test
    void rejectsAnotherReviewersNoteWithoutOverwritingIt() {
        current.setQualityNote("另一位审核员已复核");
        assertConflictWithoutWrite();
        assertEquals("另一位审核员已复核", current.getQualityNote());
    }

    @Test
    void unchangedPreviewCanUpdateAnUnreviewedSample() {
        service.batch(10L, request);
        verify(samples).updateById(current);
        assertEquals("low", current.getQualityStatus());
    }

    @Test
    void legacyRequestWithoutExpectationStillReviewsAndUnassignsSample() {
        request.setExpected(null);
        current.setQualityNote("以前的备注");
        service.batch(10L, request);
        verify(samples).updateById(current);
        assertEquals("low", current.getQualityStatus());
        assertEquals("模糊", current.getQualityNote());
        assertEquals("unassigned", current.getDatasetSplit());
    }

    private void assertConflictWithoutWrite() {
        ServiceException conflict = assertThrows(ServiceException.class, () -> service.batch(10L, request));
        assertTrue(conflict.getMessage().contains("已变化"));
        InOrder order = inOrder(versions, samples);
        order.verify(versions).lockProject(10L, "quality-test");
        order.verify(samples).selectList(any());
        verify(samples, never()).updateById(any());
        verify(projects, never()).update(isNull(), any());
        assertEquals("pending", current.getQualityStatus());
        assertEquals("train", current.getDatasetSplit());
    }
}
