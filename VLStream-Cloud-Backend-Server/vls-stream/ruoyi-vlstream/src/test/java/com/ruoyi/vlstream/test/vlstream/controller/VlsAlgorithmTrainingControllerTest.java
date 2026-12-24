/*
 * SPDX-FileCopyrightText: 2026 OortCloud (https://vls.oortcloudsmart.com/en/)
 * SPDX-License-Identifier: MIT
 */

package com.ruoyi.vlstream.test.vlstream.controller;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.vlstream.test.vlstream.compute.CloudTrainingJob;
import com.ruoyi.vlstream.test.vlstream.compute.CloudTrainingService;
import com.ruoyi.vlstream.test.vlstream.pojo.vo.AlgorithmTrainingVO;
import org.springblade.core.mp.support.Query;
import com.ruoyi.vlstream.test.vlstream.enums.AlgorithmTrainingStatusEnum;
import com.ruoyi.vlstream.test.vlstream.enums.AlgorithmCategoryEnum;
import com.ruoyi.vlstream.test.vlstream.pojo.entity.Algorithm;
import com.ruoyi.vlstream.test.vlstream.pojo.entity.AlgorithmAnnotation;
import com.ruoyi.vlstream.test.vlstream.pojo.entity.AlgorithmTraining;
import com.ruoyi.vlstream.test.vlstream.service.GpuTrainingSchedulerService;
import com.ruoyi.vlstream.test.vlstream.service.IVlsAlgorithmAnnotationService;
import com.ruoyi.vlstream.test.vlstream.service.IVlsAlgorithmService;
import com.ruoyi.vlstream.test.vlstream.service.IVlsAlgorithmTrainingService;
import com.ruoyi.vlstream.test.vlstream.service.RemoteTrainingService;
import com.ruoyi.vlstream.test.vlstream.service.SSHService;
import com.ruoyi.vlstream.test.vlstream.config.VlsSshProperties;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springblade.core.tool.api.R;
import org.mockito.ArgumentCaptor;

import java.lang.reflect.Field;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@Tag("dev")
class VlsAlgorithmTrainingControllerTest {
    @Test
    void creationReturnsTheGeneratedTaskIdAsAnExactString() throws Exception {
        VlsAlgorithmTrainingController controller = new VlsAlgorithmTrainingController();
        IVlsAlgorithmTrainingService service = mock(IVlsAlgorithmTrainingService.class);
        setField(controller, "vlsAlgorithmTrainingService", service);
        AlgorithmTraining task = new AlgorithmTraining();
        when(service.insertAlgorithmTraining(task)).thenAnswer(call -> {
            task.setId(1950000000000000002L);
            return 1;
        });

        R<String> receipt = controller.createTraining(task);

        assertEquals("1950000000000000002", receipt.getData());
        assertEquals("创建成功", receipt.getMsg());
    }

	@Test
	void deletingDatasetRejectsStartWithoutChangingHistoricalTask() throws Exception {
		VlsAlgorithmTrainingController controller = new VlsAlgorithmTrainingController();
        setField(controller, "trainingPublicationService", mock(com.ruoyi.vlstream.test.vlstream.service.TrainingPublicationService.class));
        setField(controller, "trainingDatasetPreflight", mock(com.ruoyi.vlstream.test.vlstream.service.TrainingDatasetPreflight.class));
		com.ruoyi.vlstream.test.vlstream.data.DataManagementService data = mock(com.ruoyi.vlstream.test.vlstream.data.DataManagementService.class);
		IVlsAlgorithmTrainingService training = mock(IVlsAlgorithmTrainingService.class);
		setField(controller, "dataManagementService", data);
		setField(controller, "vlsAlgorithmTrainingService", training);
		org.mockito.Mockito.doThrow(new com.ruoyi.common.exception.ServiceException("数据集正在删除")).when(data).lockDatasetForTask(10L);
		org.junit.jupiter.api.Assertions.assertThrows(com.ruoyi.common.exception.ServiceException.class,
			() -> controller.startTraining(1L, 10, 10L, 16, 640, null));
		org.mockito.Mockito.verifyNoInteractions(training);
	}

	@Test
	void pagePreservesTasksWhenRelatedAlgorithmIsMissing() throws Exception {
		IVlsAlgorithmTrainingService service = mock(IVlsAlgorithmTrainingService.class);
		IVlsAlgorithmService algorithms = mock(IVlsAlgorithmService.class);
		com.ruoyi.vlstream.test.vlstream.pojo.vo.AlgorithmTrainingVO missing = new com.ruoyi.vlstream.test.vlstream.pojo.vo.AlgorithmTrainingVO();
		missing.setAlgorithmId(2098276259682451500L);
		com.ruoyi.vlstream.test.vlstream.pojo.vo.AlgorithmTrainingVO empty = new com.ruoyi.vlstream.test.vlstream.pojo.vo.AlgorithmTrainingVO();
		com.ruoyi.vlstream.test.vlstream.pojo.vo.AlgorithmTrainingVO valid = new com.ruoyi.vlstream.test.vlstream.pojo.vo.AlgorithmTrainingVO();
		valid.setAlgorithmId(50L);
        AlgorithmTrainingVO duplicate = new AlgorithmTrainingVO();
        duplicate.setAlgorithmId(50L);
        missing.setTrainType(AlgorithmCategoryEnum.detect);
        missing.setTargetModel("stale.pt");
        empty.setTrainType(AlgorithmCategoryEnum.detect);
        empty.setTargetModel("stale.pt");
		Algorithm algorithm = new Algorithm();
        algorithm.setId(50L);
		algorithm.setName("安全绳");
		algorithm.setCategory(AlgorithmCategoryEnum.detect);
		algorithm.setPtModelFilePath("/models/yolov8m.pt");
        when(algorithms.listByIds(new LinkedHashSet<>(Arrays.asList(missing.getAlgorithmId(), 50L))))
            .thenReturn(Collections.singletonList(algorithm));
        Page<AlgorithmTrainingVO> page = new Page<>(2, 5, 9);
        page.setRecords(Arrays.asList(missing, empty, valid, duplicate));
		when(service.selectVlsAlgorithmTrainingPage(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any())).thenReturn(page);
		VlsAlgorithmTrainingController controller = new VlsAlgorithmTrainingController();
        setField(controller, "trainingPublicationService", mock(com.ruoyi.vlstream.test.vlstream.service.TrainingPublicationService.class));
        setField(controller, "trainingDatasetPreflight", mock(com.ruoyi.vlstream.test.vlstream.service.TrainingDatasetPreflight.class));
		setField(controller, "vlsAlgorithmTrainingService", service);
		setField(controller, "algorithmService", algorithms);
		R<com.baomidou.mybatisplus.core.metadata.IPage<com.ruoyi.vlstream.test.vlstream.pojo.vo.AlgorithmTrainingVO>> response = controller.page(new com.ruoyi.vlstream.test.vlstream.pojo.vo.AlgorithmTrainingVO(), new org.springblade.core.mp.support.Query());
		assertTrue(response.isSuccess());
        org.junit.jupiter.api.Assertions.assertSame(page, response.getData());
        assertEquals(9, response.getData().getTotal());
        assertEquals(2, response.getData().getCurrent());
        assertEquals(5, response.getData().getSize());
        assertEquals(Arrays.asList(missing, empty, valid, duplicate), response.getData().getRecords());
        verify(algorithms).listByIds(new LinkedHashSet<>(Arrays.asList(missing.getAlgorithmId(), 50L)));
        org.mockito.Mockito.verifyNoMoreInteractions(algorithms);
        org.junit.jupiter.api.Assertions.assertNull(missing.getTrainType());
        org.junit.jupiter.api.Assertions.assertNull(missing.getTargetModel());
        org.junit.jupiter.api.Assertions.assertNull(empty.getTrainType());
        org.junit.jupiter.api.Assertions.assertNull(empty.getTargetModel());
        assertEquals(AlgorithmCategoryEnum.detect, valid.getTrainType());
        assertEquals("安全绳", duplicate.getAlgorithmName());
        assertEquals(AlgorithmCategoryEnum.detect, duplicate.getTrainType());
        assertEquals("/models/yolov8m.pt", duplicate.getTargetModel());
		assertEquals("关联算法不存在", missing.getAlgorithmName());
		assertEquals("关联算法不存在", empty.getAlgorithmName());
		assertEquals("安全绳", valid.getAlgorithmName());
		assertEquals("/models/yolov8m.pt", valid.getTargetModel());
	}

    @Test
    void pageSkipsAlgorithmLookupForEmptyPageAndNullAlgorithmIds() throws Exception {
        IVlsAlgorithmTrainingService service = mock(IVlsAlgorithmTrainingService.class);
        IVlsAlgorithmService algorithms = mock(IVlsAlgorithmService.class);
        CloudTrainingService cloud = mock(CloudTrainingService.class);
        VlsAlgorithmTrainingController controller = new VlsAlgorithmTrainingController();
        setField(controller, "vlsAlgorithmTrainingService", service);
        setField(controller, "algorithmService", algorithms);
        setField(controller, "cloudTrainingService", cloud);
        Page<AlgorithmTrainingVO> page = new Page<>(1, 5, 0);
        when(service.selectVlsAlgorithmTrainingPage(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any()))
            .thenReturn(page);

        assertTrue(controller.page(new AlgorithmTrainingVO(), new Query()).getData().getRecords().isEmpty());
        AlgorithmTrainingVO missing = new AlgorithmTrainingVO();
        page.setRecords(Collections.singletonList(missing));
        controller.page(new AlgorithmTrainingVO(), new Query());
        assertEquals("关联算法不存在", missing.getAlgorithmName());
        org.mockito.Mockito.verifyNoInteractions(algorithms, cloud);
    }

    @Test
    void pageStillReadsEachCloudJobAndPropagatesAuthorizationFailure() throws Exception {
        IVlsAlgorithmTrainingService service = mock(IVlsAlgorithmTrainingService.class);
        IVlsAlgorithmService algorithms = mock(IVlsAlgorithmService.class);
        CloudTrainingService cloud = mock(CloudTrainingService.class);
        AlgorithmTrainingVO first = new AlgorithmTrainingVO();
        first.setId(1L);
        first.setConfigParams("{\"cloudJobId\":\"first\"}");
        AlgorithmTrainingVO second = new AlgorithmTrainingVO();
        second.setId(2L);
        second.setConfigParams("{\"cloudJobId\":\"second\"}");
        Page<AlgorithmTrainingVO> page = new Page<>(1, 5, 2);
        page.setRecords(Arrays.asList(first, second));
        when(service.selectVlsAlgorithmTrainingPage(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any()))
            .thenReturn(page);
        CloudTrainingJob firstJob = new CloudTrainingJob();
        firstJob.setJobState("RUNNING");
        firstJob.setMessage("training");
        CloudTrainingJob secondJob = new CloudTrainingJob();
        secondJob.setJobState("QUEUED");
        secondJob.setMessage("waiting");
        when(cloud.current(first)).thenReturn(firstJob);
        when(cloud.current(second)).thenReturn(secondJob);
        VlsAlgorithmTrainingController controller = new VlsAlgorithmTrainingController();
        setField(controller, "vlsAlgorithmTrainingService", service);
        setField(controller, "algorithmService", algorithms);
        setField(controller, "cloudTrainingService", cloud);

        R<IPage<AlgorithmTrainingVO>> response = controller.page(new AlgorithmTrainingVO(), new Query());
        assertTrue(response.isSuccess());
        assertEquals("RUNNING", first.getExecutionStage());
        assertEquals("training", first.getExecutionMessage());
        assertEquals("QUEUED", second.getExecutionStage());
        assertEquals("waiting", second.getExecutionMessage());
        verify(cloud).current(first);
        verify(cloud).current(second);
        org.mockito.Mockito.verifyNoMoreInteractions(cloud);

        ServiceException denied = new ServiceException("线上训练记录不存在或无权访问");
        when(cloud.current(second)).thenThrow(denied);
        org.junit.jupiter.api.Assertions.assertSame(denied,
            org.junit.jupiter.api.Assertions.assertThrows(ServiceException.class,
                () -> controller.page(new AlgorithmTrainingVO(), new Query())));
        verify(cloud, org.mockito.Mockito.times(2)).current(first);
        verify(cloud, org.mockito.Mockito.times(2)).current(second);
        org.mockito.Mockito.verifyNoInteractions(algorithms);
    }

	@Test
	void completedStatusWaitsUntilPtPathHasBeenPersisted() throws Exception {
		IVlsAlgorithmTrainingService trainingService = mock(IVlsAlgorithmTrainingService.class);
		RemoteTrainingService remoteTrainingService = mock(RemoteTrainingService.class);
		AlgorithmTraining training = new AlgorithmTraining();
		training.setId(30L);
		training.setTrainStatus(AlgorithmTrainingStatusEnum.completed);
		training.setProgress(100);
		when(trainingService.selectAlgorithmTrainingById(30L)).thenReturn(training);

		VlsAlgorithmTrainingController controller = new VlsAlgorithmTrainingController();
        setField(controller, "trainingPublicationService", mock(com.ruoyi.vlstream.test.vlstream.service.TrainingPublicationService.class));
        setField(controller, "trainingDatasetPreflight", mock(com.ruoyi.vlstream.test.vlstream.service.TrainingDatasetPreflight.class));
		setField(controller, "vlsAlgorithmTrainingService", trainingService);
		setField(controller, "remoteTrainingService", remoteTrainingService);

		R<RemoteTrainingService.TrainingProgress> response = controller.getTrainingStatus(30L, null);
		RemoteTrainingService.TrainingProgress progress = response.getData();

		assertEquals(AlgorithmTrainingStatusEnum.training.getCode(), progress.getStatus());
		assertEquals(99, progress.getPercentage());
		assertFalse(progress.isCompleted());
		assertEquals("训练完成，正在整理PT模型文件", progress.getMessage());
		verify(remoteTrainingService, never()).getProgress(anyLong(), isNull());
	}

	@Test
	void detectedCompletionIsHeldUntilPtPathHasBeenPersisted() throws Exception {
		IVlsAlgorithmTrainingService trainingService = mock(IVlsAlgorithmTrainingService.class);
		RemoteTrainingService remoteTrainingService = mock(RemoteTrainingService.class);
		AlgorithmTraining training = new AlgorithmTraining();
		training.setId(31L);
		training.setTrainStatus(AlgorithmTrainingStatusEnum.training);
		RemoteTrainingService.TrainingProgress detected = new RemoteTrainingService.TrainingProgress();
		detected.setTaskId(31L);
		detected.setCompleted(true);
		detected.setStatus(AlgorithmTrainingStatusEnum.completed.getCode());
		detected.setPercentage(100);
		when(trainingService.selectAlgorithmTrainingById(31L)).thenReturn(training);
		when(remoteTrainingService.getProgress(31L, null)).thenReturn(detected);

		VlsAlgorithmTrainingController controller = new VlsAlgorithmTrainingController();
        setField(controller, "trainingPublicationService", mock(com.ruoyi.vlstream.test.vlstream.service.TrainingPublicationService.class));
        setField(controller, "trainingDatasetPreflight", mock(com.ruoyi.vlstream.test.vlstream.service.TrainingDatasetPreflight.class));
		setField(controller, "vlsAlgorithmTrainingService", trainingService);
		setField(controller, "remoteTrainingService", remoteTrainingService);

		R<RemoteTrainingService.TrainingProgress> response = controller.getTrainingStatus(31L, null);
		RemoteTrainingService.TrainingProgress progress = response.getData();

		assertEquals(AlgorithmTrainingStatusEnum.training.getCode(), progress.getStatus());
		assertEquals(99, progress.getPercentage());
		assertFalse(progress.isCompleted());
		verify(trainingService, never()).updateAlgorithmTraining(org.mockito.ArgumentMatchers.any());
	}

	@Test
	void startPersistsTheExactSelectedDatasetIdBeforeEnqueueing() throws Exception {
		Long datasetId = 2096777217777467393L;
		IVlsAlgorithmTrainingService trainingService = mock(IVlsAlgorithmTrainingService.class);
		IVlsAlgorithmAnnotationService annotationService = mock(IVlsAlgorithmAnnotationService.class);
		IVlsAlgorithmService algorithmService = mock(IVlsAlgorithmService.class);
		GpuTrainingSchedulerService schedulerService = mock(GpuTrainingSchedulerService.class);

		AlgorithmTraining training = new AlgorithmTraining();
		training.setId(40L);
		training.setAlgorithmId(50L);
		AlgorithmAnnotation annotation = new AlgorithmAnnotation();
        annotation.setAnnotationType("object_detection");
		annotation.setDatasetPath("/data/datasets/annotation-60/dataset.yaml");
		Algorithm algorithm = new Algorithm();
		algorithm.setCategory(AlgorithmCategoryEnum.detect);
		algorithm.setPtModelFilePath("/data/models/yolov8m.pt");
		RemoteTrainingService.StartResult startResult = new RemoteTrainingService.StartResult();
		startResult.setLogPath("/data/logs/training-40.log");

		when(trainingService.selectAlgorithmTrainingById(40L)).thenReturn(training);
		when(trainingService.updateAlgorithmTraining(org.mockito.ArgumentMatchers.any())).thenReturn(1);
		when(annotationService.getById(datasetId)).thenReturn(annotation);
		when(algorithmService.getById(50L)).thenReturn(algorithm);
		when(schedulerService.enqueue(anyString(), org.mockito.ArgumentMatchers.eq(40L), anyString(),
			anyString(), org.mockito.ArgumentMatchers.eq(10), org.mockito.ArgumentMatchers.eq(16),
			org.mockito.ArgumentMatchers.eq(640))).thenReturn(startResult);

		VlsAlgorithmTrainingController controller = new VlsAlgorithmTrainingController();
        setField(controller, "trainingPublicationService", mock(com.ruoyi.vlstream.test.vlstream.service.TrainingPublicationService.class));
        setField(controller, "trainingDatasetPreflight", mock(com.ruoyi.vlstream.test.vlstream.service.TrainingDatasetPreflight.class));
		setField(controller, "vlsAlgorithmTrainingService", trainingService);
		setField(controller, "algorithmAnnotationService", annotationService);
		setField(controller, "dataManagementService", mock(com.ruoyi.vlstream.test.vlstream.data.DataManagementService.class));
		setField(controller, "algorithmService", algorithmService);
		setField(controller, "gpuTrainingSchedulerService", schedulerService);
		mockDatasetProbe(controller, "READY", true);

		R<RemoteTrainingService.StartResult> response = controller.startTraining(40L, 10, datasetId, 16, 640, null);
		assertTrue(response.isSuccess());

		ArgumentCaptor<AlgorithmTraining> updates = ArgumentCaptor.forClass(AlgorithmTraining.class);
		verify(trainingService, org.mockito.Mockito.times(2)).updateAlgorithmTraining(updates.capture());
		assertEquals(datasetId, updates.getAllValues().get(0).getDatasetId());
		verify(schedulerService).enqueue("detect", 40L, annotation.getDatasetPath(),
			"/data/models/yolov8m.pt", 10, 16, 640);
	}

	@ParameterizedTest
	@NullAndEmptySource
	@ValueSource(strings = {"   ", "relative/dataset.yaml", "/data/image.jpg"})
	void rejectsMissingOrInvalidDatasetPathWithoutQueueing(String path) throws Exception {
		assertDatasetRejected(path, "READY", true, null);
	}

	@ParameterizedTest
	@ValueSource(strings = {"MISSING", "EMPTY", "UNREADABLE", "unexpected"})
	void rejectsUnavailableRemoteDatasetWithoutQueueing(String output) throws Exception {
		assertDatasetRejected("/data/dataset.yaml", output, true, null);
	}

	@Test
	void sshFailureDoesNotChangeTaskStateOrQueue() throws Exception {
		assertDatasetRejected("/data/dataset.yaml", "", false, "连接");
	}

	@Test
	void remoteDatasetPathIsShellQuoted() throws Exception {
		SSHService ssh = assertDatasetRejected("/data/a'$(touch bad)/dataset.yaml", "MISSING", true, "不存在");
		ArgumentCaptor<String> command = ArgumentCaptor.forClass(String.class);
		verify(ssh).executeCommand(anyString(), org.mockito.ArgumentMatchers.anyInt(), anyString(), anyString(), command.capture());
		assertTrue(command.getValue().contains("'/data/a'\"'\"'$(touch bad)/dataset.yaml'"));
	}

	@Test
	void audioDatasetIsRejectedBeforeAnyRemoteProbe() throws Exception {
		assertAudioRejected("sound_classification", AlgorithmCategoryEnum.detect);
	}

	@Test
	void audioAlgorithmIsRejectedBeforeAnyRemoteProbe() throws Exception {
		assertAudioRejected("object_detection", AlgorithmCategoryEnum.speechRecognition);
	}

	private void assertAudioRejected(String annotationType, AlgorithmCategoryEnum category) throws Exception {
		IVlsAlgorithmTrainingService trainingService = mock(IVlsAlgorithmTrainingService.class);
		IVlsAlgorithmAnnotationService annotationService = mock(IVlsAlgorithmAnnotationService.class);
		IVlsAlgorithmService algorithmService = mock(IVlsAlgorithmService.class);
		GpuTrainingSchedulerService scheduler = mock(GpuTrainingSchedulerService.class);
		AlgorithmTraining training = new AlgorithmTraining();
		training.setId(40L);
		training.setAlgorithmId(50L);
		Algorithm algorithm = new Algorithm();
		algorithm.setCategory(category);
		AlgorithmAnnotation annotation = new AlgorithmAnnotation();
		annotation.setAnnotationType(annotationType);
		annotation.setDatasetPath("/data/dataset.yaml");
		when(trainingService.selectAlgorithmTrainingById(40L)).thenReturn(training);
		when(annotationService.getById(2096777217777467393L)).thenReturn(annotation);
		when(algorithmService.getById(50L)).thenReturn(algorithm);
		VlsAlgorithmTrainingController controller = new VlsAlgorithmTrainingController();
		setField(controller, "trainingPublicationService", mock(com.ruoyi.vlstream.test.vlstream.service.TrainingPublicationService.class));
		setField(controller, "trainingDatasetPreflight", mock(com.ruoyi.vlstream.test.vlstream.service.TrainingDatasetPreflight.class));
		setField(controller, "vlsAlgorithmTrainingService", trainingService);
		setField(controller, "algorithmAnnotationService", annotationService);
		setField(controller, "dataManagementService", mock(com.ruoyi.vlstream.test.vlstream.data.DataManagementService.class));
		setField(controller, "algorithmService", algorithmService);
		setField(controller, "gpuTrainingSchedulerService", scheduler);
		SSHService ssh = mockDatasetProbe(controller, "READY", true);
		ServiceException rejected = org.junit.jupiter.api.Assertions.assertThrows(ServiceException.class,
			() -> controller.startTraining(40L, 10, 2096777217777467393L, 16, 640, null));
		assertTrue(rejected.getMessage().contains("音频"));
		verify(trainingService, never()).updateAlgorithmTraining(org.mockito.ArgumentMatchers.any());
		org.mockito.Mockito.verifyNoInteractions(scheduler, ssh);
	}

	private SSHService assertDatasetRejected(String path, String output, boolean success, String message) throws Exception {
		IVlsAlgorithmTrainingService trainingService = mock(IVlsAlgorithmTrainingService.class);
        IVlsAlgorithmAnnotationService annotationService = mock(IVlsAlgorithmAnnotationService.class);
        IVlsAlgorithmService algorithmService = mock(IVlsAlgorithmService.class);
        GpuTrainingSchedulerService scheduler = mock(GpuTrainingSchedulerService.class);
        AlgorithmTraining training = new AlgorithmTraining();
        training.setId(40L);
        training.setAlgorithmId(50L);
        Algorithm algorithm = new Algorithm();
        algorithm.setCategory(AlgorithmCategoryEnum.detect);
        AlgorithmAnnotation annotation = new AlgorithmAnnotation();
        annotation.setAnnotationType("object_detection");
        annotation.setDatasetPath(path);
        when(trainingService.selectAlgorithmTrainingById(40L)).thenReturn(training);
        when(annotationService.getById(2096777217777467393L)).thenReturn(annotation);
        when(algorithmService.getById(50L)).thenReturn(algorithm);
        VlsAlgorithmTrainingController controller = new VlsAlgorithmTrainingController();
        setField(controller, "trainingPublicationService", mock(com.ruoyi.vlstream.test.vlstream.service.TrainingPublicationService.class));
        setField(controller, "trainingDatasetPreflight", mock(com.ruoyi.vlstream.test.vlstream.service.TrainingDatasetPreflight.class));
        setField(controller, "vlsAlgorithmTrainingService", trainingService);
        setField(controller, "algorithmAnnotationService", annotationService);
        setField(controller, "dataManagementService", mock(com.ruoyi.vlstream.test.vlstream.data.DataManagementService.class));
        setField(controller, "algorithmService", algorithmService);
        setField(controller, "gpuTrainingSchedulerService", scheduler);
		SSHService ssh = mockDatasetProbe(controller, output, success);
		R<RemoteTrainingService.StartResult> response = controller.startTraining(40L, 10, 2096777217777467393L, 16, 640, null);
		assertFalse(response.isSuccess());
		if (message != null) assertTrue(response.getMsg().contains(message));
		verify(trainingService, never()).updateAlgorithmTraining(org.mockito.ArgumentMatchers.any());
		org.mockito.Mockito.verifyNoInteractions(scheduler);
		if (path == null || path.trim().isEmpty() || !path.startsWith("/") || !path.endsWith("/dataset.yaml")) {
			org.mockito.Mockito.verifyNoInteractions(ssh);
		}
		return ssh;
	}

	private SSHService mockDatasetProbe(VlsAlgorithmTrainingController controller, String output, boolean success) throws Exception {
		SSHService ssh = mock(SSHService.class);
		SSHService.SSHExecutionResult result = new SSHService.SSHExecutionResult();
		result.setSuccess(success);
		result.setOutput(output);
		when(ssh.executeCommand(anyString(), org.mockito.ArgumentMatchers.anyInt(), anyString(), anyString(), anyString())).thenReturn(result);
		setField(controller, "sshService", ssh);
		VlsSshProperties sshProperties = new VlsSshProperties();
		sshProperties.setPassword("test-only-password");
		setField(controller, "sshProperties", sshProperties);
		return ssh;
	}

	@Test
	void convertsFormatsInOrderToAvoidSharedOnnxIntermediateFiles() throws Exception {
		IVlsAlgorithmTrainingService trainingService = mock(IVlsAlgorithmTrainingService.class);
		IVlsAlgorithmAnnotationService annotationService = mock(IVlsAlgorithmAnnotationService.class);
		RemoteTrainingService remoteTrainingService = mock(RemoteTrainingService.class);
		AlgorithmTraining training = new AlgorithmTraining();
		training.setId(70L);
		training.setDatasetId(71L);
		training.setModelOutputPath("/data/weights/测试.pt");
		AlgorithmAnnotation annotation = new AlgorithmAnnotation();
        annotation.setAnnotationType("object_detection");
		annotation.setDatasetPath("/data/datasets/annotation-71/dataset.yaml");
		List<String> calls = new CopyOnWriteArrayList<>();
		CountDownLatch completed = new CountDownLatch(1);

		when(trainingService.selectAlgorithmTrainingById(70L)).thenReturn(training);
		when(trainingService.updateAlgorithmTraining(org.mockito.ArgumentMatchers.any())).thenReturn(1);
		when(annotationService.getById(71L)).thenReturn(annotation);
		when(remoteTrainingService.exportModel("/data/weights/测试.pt", "onnx")).thenAnswer(invocation -> {
			calls.add("onnx");
			return null;
		});
		when(remoteTrainingService.exportHisiliconOm("/data/weights/测试.pt",
			"/data/datasets/annotation-71/dataset.yaml")).thenAnswer(invocation -> {
			calls.add("om");
			return "/data/weights/测试.om";
		});
		when(remoteTrainingService.exportModel("/data/weights/测试.pt", "rknn")).thenAnswer(invocation -> {
			calls.add("rknn");
			completed.countDown();
			return "/data/weights/测试-rk3588.rknn";
		});

		VlsAlgorithmTrainingController controller = new VlsAlgorithmTrainingController();
        setField(controller, "trainingPublicationService", mock(com.ruoyi.vlstream.test.vlstream.service.TrainingPublicationService.class));
        setField(controller, "trainingDatasetPreflight", mock(com.ruoyi.vlstream.test.vlstream.service.TrainingDatasetPreflight.class));
		setField(controller, "vlsAlgorithmTrainingService", trainingService);
		setField(controller, "algorithmAnnotationService", annotationService);
		setField(controller, "dataManagementService", mock(com.ruoyi.vlstream.test.vlstream.data.DataManagementService.class));
		setField(controller, "remoteTrainingService", remoteTrainingService);

		setField(controller, "datasetConversionGuard", mock(com.ruoyi.vlstream.test.vlstream.data.DatasetConversionGuard.class));
		controller.convertModel(70L);

		assertTrue(completed.await(2, TimeUnit.SECONDS));
		assertEquals(Arrays.asList("onnx", "om", "rknn"), calls);
	}

	private void setField(Object target, String name, Object value) throws Exception {
		Field field = target.getClass().getDeclaredField(name);
		field.setAccessible(true);
		field.set(target, value);
	}
}
