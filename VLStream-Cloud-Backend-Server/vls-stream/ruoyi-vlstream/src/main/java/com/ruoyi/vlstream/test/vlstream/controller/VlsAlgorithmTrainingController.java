/*
 * SPDX-FileCopyrightText: 2021 RuoYi-Flowable-Plus
 * SPDX-FileCopyrightText: 2026 OortCloud (https://vls.oortcloudsmart.com/en/)
 * SPDX-License-Identifier: MIT
 * Created by: RuoYi-Flowable-Plus
 * Updated by: ChaoQun Lei
 */

package com.ruoyi.vlstream.test.vlstream.controller;

import cn.dev33.satoken.annotation.SaCheckPermission;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.xiaoymin.knife4j.annotations.ApiOperationSupport;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import javax.annotation.Resource;
import javax.servlet.http.HttpServletResponse;
import javax.validation.Valid;
import javax.validation.constraints.NotNull;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springblade.core.boot.ctrl.BladeController;
import org.springblade.core.excel.util.ExcelUtil;
import org.springblade.core.mp.support.Condition;
import org.springblade.core.mp.support.Query;
import org.springblade.core.secure.BladeUser;
import org.springblade.core.tool.api.R;
import org.springblade.core.tool.utils.DateUtil;
import org.springblade.core.tool.utils.Func;
import com.ruoyi.vlstream.test.vlstream.config.VlsSshProperties;
import com.ruoyi.vlstream.test.vlstream.enums.AlgorithmTrainingStatusEnum;
import com.ruoyi.vlstream.test.vlstream.excel.VlsAlgorithmTrainingExcel;
import com.ruoyi.vlstream.test.vlstream.pojo.entity.Algorithm;
import com.ruoyi.vlstream.test.vlstream.pojo.entity.AlgorithmAnnotation;
import com.ruoyi.vlstream.test.vlstream.pojo.entity.AlgorithmModel;
import com.ruoyi.vlstream.test.vlstream.pojo.entity.AlgorithmTraining;
import com.ruoyi.vlstream.test.vlstream.pojo.vo.AlgorithmTrainingVO;
import com.ruoyi.vlstream.test.vlstream.service.*;
import com.ruoyi.vlstream.test.vlstream.wrapper.VlsAlgorithmTrainingWrapper;
import org.springframework.context.event.EventListener;
import org.springframework.web.bind.annotation.*;

import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * algorithmtrainingtask control
 *
 * @author Oort
 * @since 2025-12-23
 */
@Slf4j
@RestController
@RequestMapping("/vlsAlgorithmTraining")
@Tag(name = "算法训练任务表", description = "算法训练任务表接口")
public class VlsAlgorithmTrainingController extends BladeController {

	private static final String RKNN_MODEL_ZOO_PATH = "/data/work/ultralytics_yolov8-main/rknn_model_zoo-main";
	private static final String COCO_SUBSET_FILE_NAME = "coco_subset_20.txt";
	private static final String CONVERSION_CONVERTING = "converting";
	private static final String CONVERSION_COMPLETED = "completed";
	private static final String CONVERSION_FAILED = "failed";
	private static final int MAX_CONVERSION_ERROR_LENGTH = 8000;

	@Resource
	private IVlsAlgorithmTrainingService vlsAlgorithmTrainingService;

	@Resource
	private RemoteTrainingService remoteTrainingService;

	@Resource
	private GpuTrainingSchedulerService gpuTrainingSchedulerService;

	@Resource
	private com.ruoyi.vlstream.test.vlstream.compute.CloudTrainingService cloudTrainingService;
	@Resource private com.ruoyi.vlstream.test.vlstream.compute.ComputePublicTaskAccess publicAccess;
	@Resource
	private com.ruoyi.vlstream.test.vlstream.data.TrainingDatasetRuntimeService trainingDatasetRuntime;

	@Resource
	private IVlsAlgorithmAnnotationService algorithmAnnotationService;

	@Resource
	private com.ruoyi.vlstream.test.vlstream.data.DataManagementService dataManagementService;

	@Resource
	private com.ruoyi.vlstream.test.vlstream.data.DatasetConversionGuard datasetConversionGuard;

	@Resource
	private com.ruoyi.vlstream.test.vlstream.service.TrainingDatasetPreflight trainingDatasetPreflight;
	@Resource
	private com.ruoyi.vlstream.test.vlstream.service.TrainingPublicationService trainingPublicationService;
	@javax.annotation.Resource
	private com.ruoyi.vlstream.test.vlstream.compute.OmConversionService omConversionService;

	@Resource
	private IVlsAlgorithmService algorithmService;

    @org.springframework.beans.factory.annotation.Autowired
    private com.ruoyi.vlstream.test.vlstream.service.SharedAlgorithmCatalog sharedAlgorithms;

	@Resource
	private IVlsAlgorithmModelService algorithmModelService;

	@Resource
	private ObjectMapper objectMapper = new ObjectMapper();

	@Resource
	private SSHService sshService;

	@Resource
	private VlsSshProperties sshProperties;

	@Resource
	private ModelFileDownloadService modelFileDownloadService;

	/**
	 * algorithmtrainingtask
	 */
	@SaCheckPermission("vls:menu:algorithm-training")
	@GetMapping("/detail")
	@ApiOperationSupport(order = 1)
	@Operation(summary = "详情", description = "传入vlsAlgorithmTraining")
	public R<AlgorithmTrainingVO> detail(AlgorithmTraining vlsAlgorithmTraining) {
		QueryWrapper<AlgorithmTraining> wrapper=Condition.getQueryWrapper(vlsAlgorithmTraining);
		if(publicAccess!=null)publicAccess.filter(wrapper,"vls_algorithm_training.id");
		AlgorithmTraining detail = vlsAlgorithmTrainingService.getOne(wrapper);
		return R.data(VlsAlgorithmTrainingWrapper.build().entityVO(detail));
	}

	/**
	 * algorithmtrainingtask
	 */
	@SaCheckPermission("vls:menu:algorithm-training")
	@GetMapping("/list")
	@ApiOperationSupport(order = 2)
	@Operation(summary = "分页", description = "传入vlsAlgorithmTraining")
	public R<IPage<AlgorithmTrainingVO>> list(@Parameter(hidden = true) @RequestParam Map<String, Object> vlsAlgorithmTraining, Query query) {
		QueryWrapper<AlgorithmTraining> wrapper=Condition.getQueryWrapper(vlsAlgorithmTraining, AlgorithmTraining.class);
		if(publicAccess!=null)publicAccess.filter(wrapper,"vls_algorithm_training.id");
		IPage<AlgorithmTraining> pages = vlsAlgorithmTrainingService.page(Condition.getPage(query),wrapper);
		return R.data(VlsAlgorithmTrainingWrapper.build().pageVO(pages));
	}


	/**
	 * algorithmtrainingtask Custom
	 */
	@SaCheckPermission("vls:menu:algorithm-training")
	@GetMapping("/page")
	@ApiOperationSupport(order = 3)
	@Operation(summary = "分页", description = "传入vlsAlgorithmTraining")
	public R<IPage<AlgorithmTrainingVO>> page(AlgorithmTrainingVO vlsAlgorithmTraining, Query query) {
		IPage<AlgorithmTrainingVO> pages = vlsAlgorithmTrainingService.selectVlsAlgorithmTrainingPage(Condition.getPage(query), vlsAlgorithmTraining);
        Set<Long> algorithmIds = new LinkedHashSet<>();
        for (AlgorithmTrainingVO training : pages.getRecords()) {
            if (training.getAlgorithmId() != null) {
                algorithmIds.add(training.getAlgorithmId());
            }
        }
        Map<Long, Algorithm> algorithmsById = new HashMap<>();
        if (!algorithmIds.isEmpty()) {
            for (Algorithm algorithm : algorithmService.listByIds(algorithmIds)) {
                algorithmsById.put(algorithm.getId(), algorithm);
            }
            if (sharedAlgorithms != null && sharedAlgorithms.available()) {
                for (Long algorithmId : algorithmIds) {
                    if (!algorithmsById.containsKey(algorithmId)) {
                        algorithmsById.put(algorithmId, sharedAlgorithms.visible(algorithmId));
                    }
                }
            }
        }
		for (AlgorithmTrainingVO training : pages.getRecords()) {
			if (com.ruoyi.vlstream.test.vlstream.compute.CloudTrainingService.isCloud(training)) {
				com.ruoyi.vlstream.test.vlstream.compute.CloudTrainingJob job = cloudTrainingService.current(training);
				training.setExecutionStage(job.getJobState());
				training.setCancelRequested(job.isCancelRequested());
				training.setExecutionMessage(job.getMessage());
			}
            Algorithm algorithm = algorithmsById.get(training.getAlgorithmId());
			if (algorithm == null) {
				training.setAlgorithmName("关联算法不存在");
				training.setTrainType(null);
				training.setTargetModel(null);
				continue;
			}
			training.setAlgorithmName(algorithm.getName());
			training.setTrainType(algorithm.getCategory());
			training.setTargetModel(algorithm.getPtModelFilePath());
		}
		return R.data(pages);
	}

	/**
	 * algorithmtrainingtask Add
	 */
	@SaCheckPermission("vls:menu:algorithm-training")
	@PostMapping("/save")
	@ApiOperationSupport(order = 4)
	@Operation(summary = "新增", description = "传入vlsAlgorithmTraining")
	public R save(@Valid @RequestBody AlgorithmTraining vlsAlgorithmTraining) {
		checkTrainingAlgorithm(vlsAlgorithmTraining.getAlgorithmId());
		return R.status(vlsAlgorithmTrainingService.save(vlsAlgorithmTraining));
	}

	/**
	 * algorithmtrainingtask Update
	 */
	@SaCheckPermission("vls:menu:algorithm-training")
	@PostMapping("/update")
	@ApiOperationSupport(order = 5)
	@Operation(summary = "修改", description = "传入vlsAlgorithmTraining")
	public R update(@Valid @RequestBody AlgorithmTraining vlsAlgorithmTraining) {
		guardCloudUpdate(vlsAlgorithmTraining);
		return R.status(vlsAlgorithmTrainingService.updateById(vlsAlgorithmTraining));
	}

	/**
	 * algorithmtrainingtask Add Update
	 */
	@SaCheckPermission("vls:menu:algorithm-training")
	@PostMapping("/submit")
	@ApiOperationSupport(order = 6)
	@Operation(summary = "新增或修改", description = "传入vlsAlgorithmTraining")
	public R submit(@Valid @RequestBody AlgorithmTraining vlsAlgorithmTraining) {
		if (vlsAlgorithmTraining.getId() == null) checkTrainingAlgorithm(vlsAlgorithmTraining.getAlgorithmId());
		guardCloudUpdate(vlsAlgorithmTraining);
		return R.status(vlsAlgorithmTrainingService.saveOrUpdate(vlsAlgorithmTraining));
	}

	/**
	 * algorithmtrainingtask Delete
	 */
	@SaCheckPermission("vls:menu:algorithm-training")
	@GetMapping("/remove")
	@ApiOperationSupport(order = 7)
	@Operation(summary = "逻辑删除", description = "传入ids")
	public R remove(@Parameter(description = "主键集合", required = true) @RequestParam String ids) {
		Func.toLongList(ids).forEach(this::guardCloudMutation);
		return R.status(vlsAlgorithmTrainingService.deleteLogic(Func.toLongList(ids)));
	}

	/**
	 * Export data
	 */
	@SaCheckPermission("vls:menu:algorithm-training")
	@GetMapping("/export-vlsAlgorithmTraining")
	@ApiOperationSupport(order = 8)
	@Operation(summary = "导出数据", description = "传入vlsAlgorithmTraining")
	public void exportVlsAlgorithmTraining(@Parameter(hidden = true) @RequestParam Map<String, Object> vlsAlgorithmTraining, BladeUser bladeUser, HttpServletResponse response) {
		QueryWrapper<AlgorithmTraining> queryWrapper = Condition.getQueryWrapper(vlsAlgorithmTraining, AlgorithmTraining.class);
		if(publicAccess!=null)publicAccess.filter(queryWrapper,"vls_algorithm_training.id");
		//if (!AuthUtil.isAdministrator()) {
		//	queryWrapper.lambda().eq(VlsAlgorithmTrainingEntity::getTenantId, bladeUser.getTenantId());
		//}
		//queryWrapper.lambda().eq(VlsAlgorithmTrainingEntity::getIsDeleted, BladeConstant.DB_NOT_DELETED);
		List<VlsAlgorithmTrainingExcel> list = vlsAlgorithmTrainingService.exportVlsAlgorithmTraining(queryWrapper);
		ExcelUtil.export(response, "算法训练任务表数据" + DateUtil.today(), "算法训练任务表数据表", list, VlsAlgorithmTrainingExcel.class);
	}

	/**
	 * IDQuery trainingtask
	 */
	@SaCheckPermission("vls:menu:algorithm-training")
	@GetMapping("/{id}")
	@Operation(summary = "查询训练任务详情", description = "根据ID获取训练任务详细信息")
	public R<AlgorithmTraining> getTrainingById(
		@Parameter(description = "训练任务ID", example = "1") @PathVariable @NotNull Long id) {

		log.info("查询训练任务详情：ID={}", id);

		AlgorithmTraining training = vlsAlgorithmTrainingService.selectAlgorithmTrainingById(id);
		if (training == null) {
			return R.fail("训练任务不存在");
		}

		return R.data(training);
	}

	/**
	 * Add trainingtask
	 */
	@SaCheckPermission("vls:menu:algorithm-training")
	@PostMapping
	@Operation(summary = "创建训练任务", description = "新增训练任务")
	public R<String> createTraining(@Valid @RequestBody AlgorithmTraining training) {
		checkTrainingAlgorithm(training.getAlgorithmId());
		training.setTrainStatus(AlgorithmTrainingStatusEnum.pending);
		log.info("创建训练任务：{}", training);

		int result = vlsAlgorithmTrainingService.insertAlgorithmTraining(training);
		if (result > 0) {
			R<String> receipt = R.success("创建成功");
			receipt.setData(training.getId().toString());
			return receipt;
		} else {
			return R.fail("创建失败");
		}
	}

	/**
	 * Update trainingtask
	 */
	@SaCheckPermission("vls:menu:algorithm-training")
	@PutMapping("/{id}")
	@Operation(summary = "更新训练任务", description = "根据ID更新训练任务信息")
	public R<String> updateTraining(
		@Parameter(description = "训练任务ID", example = "1") @PathVariable @NotNull Long id,
		@Valid @RequestBody AlgorithmTraining training) {

		log.info("更新训练任务：ID={}, 数据={}", id, training);

		training.setId(id);
		guardCloudUpdate(training);
		int result = vlsAlgorithmTrainingService.updateAlgorithmTraining(training);
		if (result > 0) {
			return R.success("更新成功");
		} else {
			return R.fail("更新失败");
		}
	}

	/**
	 * new training
	 */
	@SaCheckPermission("vls:menu:algorithm-training")
	@PutMapping("/{id}/status")
	@Operation(summary = "更新训练状态", description = "更新指定训练任务的状态")
	public R<String> updateTrainingStatus(
		@Parameter(description = "训练任务ID", example = "1") @PathVariable @NotNull Long id,
		@RequestBody Map<String, String> statusUpdate) {

		String trainStatus = statusUpdate.get("trainStatus");
		log.info("更新训练状态：ID={}, 状态={}", id, trainStatus);

		try {
			// Get trainingtask
			AlgorithmTraining training = vlsAlgorithmTrainingService.selectAlgorithmTrainingById(id);
			if (training == null) {
				return R.fail("训练任务不存在");
			}

			// new
			training.setTrainStatus(AlgorithmTrainingStatusEnum.of(trainStatus));
			int result = vlsAlgorithmTrainingService.updateAlgorithmTraining(training);

			if (result > 0) {
				log.info("训练状态更新成功：ID={}, 新状态={}", id, trainStatus);
				return R.success("状态更新成功");
			} else {
				return R.fail("状态更新失败");
			}
		} catch (Exception e) {
			log.error("更新训练状态异常：ID={}, 错误={}", id, e.getMessage());
			return R.fail("状态更新异常：" + e.getMessage());
		}
	}

	/**
	 * Delete trainingtask
	 */
	@SaCheckPermission("vls:menu:algorithm-training")
	@DeleteMapping("/{id}")
	@Operation(summary = "删除训练任务", description = "根据ID删除训练任务")
	public R<String> deleteTraining(
		@Parameter(description = "训练任务ID", example = "1") @PathVariable @NotNull Long id) {

		log.info("删除训练任务：ID={}", id);

		guardCloudMutation(id);
		int result = vlsAlgorithmTrainingService.deleteAlgorithmTrainingById(id);
		if (result > 0) {
			return R.success("删除成功");
		} else {
			return R.fail("删除失败");
		}
	}

	/**
	 * Batch delete trainingtask
	 */
	@SaCheckPermission("vls:menu:algorithm-training")
	@DeleteMapping("/batch")
	@Operation(summary = "批量删除训练任务", description = "根据ID列表批量删除训练任务")
	public R<String> batchDeleteTraining(@RequestBody List<Long> ids) {

		log.info("批量删除训练任务：IDs={}", ids);

		if (ids == null || ids.isEmpty()) {
			return R.fail("请选择要删除的训练任务");
		}

		ids.forEach(this::guardCloudMutation);
		int result = vlsAlgorithmTrainingService.deleteAlgorithmTrainingByIds(ids.toArray(new Long[0]));
		if (result > 0) {
			return R.success("批量删除成功");
		} else {
			return R.fail("批量删除失败");
		}
	}

	/**
	 * starttrainingtask
	 */
	@SaCheckPermission("vls:menu:algorithm-training")
	@PostMapping("/{id}/start")
	@org.springframework.transaction.annotation.Transactional(rollbackFor = Exception.class)
	@Operation(summary = "开始训练任务", description = "开始指定的训练任务")
	public R<RemoteTrainingService.StartResult> startTraining(
		@Parameter(description = "训练任务ID", example = "1") @PathVariable @NotNull Long id,
		@Parameter(description = "训练轮次") @RequestParam(defaultValue = "10") Integer epochs,
		@Parameter(description = "数据集id") @RequestParam Long datasetId,
		@Parameter(description = "批大小") @RequestParam(defaultValue = "16") Integer batchSize,
		@Parameter(description = "图像尺寸") @RequestParam(required = false) Integer imgSize,
		@Parameter(description = "额外训练参数") @RequestParam(required = false) String extraParams) {

		log.info("=== 开始训练任务 ===");
		log.info("训练任务ID: {}", id);
		// Share the project lock with deletion; a rejected start must not rewrite training history.
		dataManagementService.lockDatasetForTask(datasetId);
		trainingPublicationService.lockForStart(id);
		com.ruoyi.vlstream.test.vlstream.service.TrainingOptions options =
			new com.ruoyi.vlstream.test.vlstream.service.TrainingOptions(epochs, batchSize, imgSize, extraParams);

		try {
			AlgorithmTraining training = vlsAlgorithmTrainingService.selectAlgorithmTrainingById(id);
			if (training == null) {
				return R.fail("训练任务不存在");
			}
			AlgorithmAnnotation annotation = algorithmAnnotationService.getById(datasetId);
			if (annotation == null) {
				return R.fail("数据集不存在");
			}
			Algorithm algorithm = trainingAlgorithm(training.getAlgorithmId());
			if (algorithm == null) {
				return R.fail("算法不存在");
			}
			com.ruoyi.vlstream.test.vlstream.data.AnnotationTaskType annotationTask = com.ruoyi.vlstream.test.vlstream.data.AnnotationTaskType.of(annotation.getAnnotationType());
            if (annotationTask.isAudio() || "audio".equals(algorithm.getModality()))
                throw new com.ruoyi.common.exception.ServiceException("音频算法/数据集暂不支持启动 YOLO 视觉训练");
			if (annotation.getDatasetPath() == null || annotation.getDatasetPath().trim().isEmpty()) {
				return R.fail("数据集尚未生成或已失效，请先到算法标注页面生成数据集");
			}
			String datasetPath = annotation.getDatasetPath().trim();
			String datasetArtifactRef = com.ruoyi.vlstream.test.vlstream.data.TrainingDatasetArtifactService.isReference(datasetPath) ? datasetPath : null;
			if (datasetArtifactRef == null) {
				String datasetError = validateRemoteTrainingDataset(datasetPath);
				if (datasetError != null) return R.fail(datasetError);
			}

            if (algorithm.getCategory() == null || !annotationTask.getModelTask().equals(algorithm.getCategory().getCode())) return R.fail("算法模型类型与数据集标注类型不匹配");
			String baseModel = algorithm.getPtModelFilePath();
			if (StringUtils.isBlank(baseModel)) baseModel = "@preset/" + annotationTask.getModelTask();
			if (datasetArtifactRef != null) {
				datasetPath = trainingDatasetRuntime.prepareDefault(datasetId, datasetArtifactRef);
				String datasetError = validateRemoteTrainingDataset(datasetPath);
				if (datasetError != null) return R.fail(datasetError);
			}
			trainingDatasetPreflight.validate(datasetPath, baseModel, annotation.getAnnotationType(), annotation.getId());

			Integer finalEpochs = options.getEpochs();
			Integer finalBatch = options.getBatchSize();
			Integer finalImgSize = options.getImgSize();

			AlgorithmTraining queueUpdate = new AlgorithmTraining();
			queueUpdate.setId(id);
			queueUpdate.setDatasetId(datasetId);
			queueUpdate.setTrainStatus(AlgorithmTrainingStatusEnum.pending);
			queueUpdate.setEpochTotal(finalEpochs);
			com.fasterxml.jackson.databind.node.ObjectNode fixedConfig = (com.fasterxml.jackson.databind.node.ObjectNode) objectMapper.readTree(options.toJson());
			fixedConfig.put("runtimeDatasetPath", datasetPath);
			if (datasetArtifactRef != null) fixedConfig.put("datasetArtifactRef", datasetArtifactRef);
			queueUpdate.setConfigParams(fixedConfig.toString());
			queueUpdate.setProgress(0);
			queueUpdate.setErrorMessage(null);
			if (vlsAlgorithmTrainingService.updateAlgorithmTraining(queueUpdate) <= 0) {
				return R.fail("更新训练任务排队状态失败");
			}

			RemoteTrainingService.StartResult startResult = gpuTrainingSchedulerService.enqueue(
				algorithm.getCategory().getCode(),
				id,
				datasetPath,
				baseModel,
				finalEpochs,
				finalBatch,
				finalImgSize
			);

			AlgorithmTraining update = new AlgorithmTraining();
			update.setId(id);
			update.setLogPath(startResult.getLogPath());
			vlsAlgorithmTrainingService.updateAlgorithmTraining(update);
			trainingPublicationService.configure(id, options.isAutoPublish());

			log.info("训练任务{}已进入GPU队列，日志路径: {}", id, startResult.getLogPath());
			return R.data(startResult);
		} catch (Exception e) {
			log.error("触发训练任务失败: {}", e.getMessage(), e);
			// Roll back queue/config mutations and preserve any previous successful run.
			throw new com.ruoyi.common.exception.ServiceException("训练未启动：" + e.getMessage());
		}
	}

	@SaCheckPermission("vls:menu:algorithm-training")
	@GetMapping("/{id}/publication")
	public R<Map<String,Object>> publicationStatus(@PathVariable Long id) {
		publicAccess.training(id);
		return R.data(trainingPublicationService.status(id));
	}

	@SaCheckPermission("vls:menu:algorithm-training")
	@PostMapping("/{id}/publication/retry")
	public R<String> retryPublication(@PathVariable Long id) {
		publicAccess.training(id);
		trainingPublicationService.retry(id);
		return R.success("已提交发布重试");
	}

	/**
	 * Convert model
	 */
	@SaCheckPermission("vls:menu:algorithm-training")
	@PostMapping("/{id}/convert-model")
	@org.springframework.transaction.annotation.Transactional(rollbackFor = Exception.class)
	@ApiOperationSupport(order = 9)
	@Operation(summary = "转换模型", description = "把pt模型转换为onnx、rknn、int8-rknn和Hi3519DV500 OM")
	public synchronized R<String> convertModel(
		@Parameter(description = "模型训练ID", example = "1") @PathVariable @NotNull Long id) {

		log.info("模型训练: id={}", id);
		AlgorithmTraining training = vlsAlgorithmTrainingService.selectAlgorithmTrainingById(id);
		if (training == null) {
			return R.fail("找不到模型训练");
		}
		if (com.ruoyi.vlstream.test.vlstream.compute.CloudTrainingService.isCloud(training)) {
			omConversionService.enqueue(id, true);
			return R.success("已提交 Hi3519DV500 OM 转换；完成后自动回存并更新同一模型版本");
		}
		dataManagementService.lockDatasetForTask(training.getDatasetId());
		String ptModelPath = training.getModelOutputPath();
		if (ptModelPath == null || ptModelPath.isEmpty()) {
			return R.fail("模型路径不能为空");
		}
		String completedType = "detect";
		try {
			if (StringUtils.isNotBlank(training.getConfigParams())) completedType = new com.fasterxml.jackson.databind.ObjectMapper().readTree(training.getConfigParams()).path("trainType").asText("detect");
		} catch (java.io.IOException ignored) { /* Historical runs may not have structured type metadata. */ }
		if (!"detect".equals(completedType)) {
			AlgorithmTraining ready = new AlgorithmTraining(); ready.setId(id);
			ready.setOnnxConversionStatus("not_required"); ready.setOmConversionStatus("not_required"); ready.setOnnxConversionError(""); ready.setOmConversionError("");
			vlsAlgorithmTrainingService.updateAlgorithmTraining(ready);
			return R.success("PT模型已就绪，可保存模型或用于智能标注");
		}
		if (CONVERSION_CONVERTING.equals(training.getOnnxConversionStatus())
			|| CONVERSION_CONVERTING.equals(training.getOmConversionStatus())) {
			return R.success("模型正在转换中");
		}
		AlgorithmTraining convertingUpdate = new AlgorithmTraining();
		datasetConversionGuard.start(training);
		convertingUpdate.setId(id);
		convertingUpdate.setOnnxModelOutputPath("");
		convertingUpdate.setOnnxConversionStatus(CONVERSION_CONVERTING);
		convertingUpdate.setOnnxConversionError("");
		convertingUpdate.setOmModelOutputPath("");
		convertingUpdate.setOmConversionStatus(CONVERSION_CONVERTING);
		convertingUpdate.setOmConversionError("");
		if (vlsAlgorithmTrainingService.updateAlgorithmTraining(convertingUpdate) <= 0) {
			datasetConversionGuard.finish(training);
			return R.fail("初始化模型转换状态失败");
		}
		String datasetPath = resolveDatasetPath(training);
		AlgorithmTraining trainingSnapshot = training;
		String datasetPathSnapshot = datasetPath;

		log.info("数据集路径：{}", datasetPathSnapshot);
		Thread convertThread = new Thread(() -> {
			try {
				// Ultralytics derives intermediate files from the PT basename. Running these exports in
				// parallel can make one conversion read or replace another conversion's partial ONNX file.
				String onnxPath = convertOnnxAndRecord(id, ptModelPath);
				String omPath = convertOmAndRecord(id, ptModelPath, datasetPathSnapshot);
				String rknnPath = convertRknnSafely(id, ptModelPath);
				String synsetDatasetPath = datasetPathSnapshot;
				if (synsetDatasetPath == null || synsetDatasetPath.trim().isEmpty()) {
					synsetDatasetPath = resolveDatasetPath(trainingSnapshot);
				}
				String int8RknnPath = null;
				if (onnxPath != null && !onnxPath.isEmpty()) {
					if (synsetDatasetPath == null || synsetDatasetPath.trim().isEmpty()) {
						log.warn("Dataset path is empty, skip synset generation: id={}", id);
					} else {
						remoteTrainingService.generateOnnxSynsetFile(id, onnxPath, synsetDatasetPath);
					}
					String datasetDir = resolveDatasetDirectory(synsetDatasetPath);
					if (datasetDir == null || datasetDir.trim().isEmpty()) {
						log.warn("Dataset directory is empty, skip int8 conversion: id={}, datasetPath={}", id, synsetDatasetPath);
					} else {
						String cocoSubsetPath = datasetDir + "/" + COCO_SUBSET_FILE_NAME;
						String int8OutputPath = buildInt8RknnOutputPath(onnxPath);
						if (int8OutputPath == null || int8OutputPath.trim().isEmpty()) {
							log.warn("Int8 output path is empty, skip conversion: id={}, onnxPath={}", id, onnxPath);
						} else {
							String convertCommand = String.format(
								"find \"%s\" -type f \\( -iname '*.jpg' -o -iname '*.jpeg' -o -iname '*.png' \\) | head -n 20 > \"%s\" && "
									+ "test -s \"%s\" && cd \"%s\" && python3 convert.py --model \"%s\" --dataset \"%s\" --platform rk3588 --output \"%s\"",
								datasetDir, cocoSubsetPath, cocoSubsetPath, RKNN_MODEL_ZOO_PATH, onnxPath, cocoSubsetPath, int8OutputPath);
							SSHService.SSHExecutionResult convertResult = sshService.executeCommand(
								sshProperties.getHost(),
								sshProperties.getPort(),
								sshProperties.getUsername(),
								sshProperties.getPassword(),
								convertCommand
							);
							boolean int8FileExists = convertResult.isSuccess() && checkRemoteFileExists(int8OutputPath);
							if (int8FileExists) {
								int8RknnPath = int8OutputPath;
								log.info("Int8 RKNN conversion completed: id={}, path={}", id, int8RknnPath);
								if (convertResult.getErrorMsg() != null && !convertResult.getErrorMsg().trim().isEmpty()) {
									log.info("Int8 RKNN conversion stderr captured: id={}, errorLength={}", id, convertResult.getErrorMsg().length());
								}
							} else {
								log.warn("Int8 RKNN conversion failed: id={}, error={}", id, convertResult.getErrorMsg());
							}
						}
					}
				}
				AlgorithmTraining update = new AlgorithmTraining();
				update.setId(id);
				update.setRknnModelOutputPath(rknnPath);
				update.setInt8RknnModelOutputPath(int8RknnPath);
				int updateResult = vlsAlgorithmTrainingService.updateAlgorithmTraining(update);
				if (updateResult > 0) {
					log.info("模型路径更新成功: id={}, onnxPath={}, rknnPath={}, int8RknnPath={}, omPath={}",
						id, onnxPath, rknnPath, int8RknnPath, omPath);
				} else {
					log.warn("模型路径更新失败: id={}, onnxPath={}, rknnPath={}, int8RknnPath={}, omPath={}",
						id, onnxPath, rknnPath, int8RknnPath, omPath);
				}
			} catch (Exception exception) {
				log.error("模型转换异常: id={}, error={}", id, exception.getMessage(), exception);
			} finally {
				datasetConversionGuard.finish(trainingSnapshot);
			}
		});
		convertThread.setName("model-convert-" + id);
		if (org.springframework.transaction.support.TransactionSynchronizationManager.isSynchronizationActive()) {
			org.springframework.transaction.support.TransactionSynchronizationManager.registerSynchronization(new org.springframework.transaction.support.TransactionSynchronization() {
				@Override public void afterCommit() { convertThread.start(); }
			});
		} else convertThread.start();
		return R.success("模型转换任务已提交");
	}

	@EventListener
	@org.springframework.transaction.annotation.Transactional(rollbackFor = Exception.class)
	public void convertModelWhenTrainingArtifactReady(TrainingModelReadyEvent event) {
		if (event == null || event.getTrainingId() == null) {
			return;
		}
		log.info("训练模型已就绪，处理本轮产物: id={}, modelPath={}",
			event.getTrainingId(), event.getModelPath());
		convertModel(event.getTrainingId());
	}

	private String convertOnnxAndRecord(Long trainingId, String ptModelPath) {
		try {
			String path = remoteTrainingService.exportModel(ptModelPath, "onnx");
			if (StringUtils.isBlank(path)) {
				throw new IllegalStateException("ONNX转换未生成模型文件");
			}
			AlgorithmTraining update = new AlgorithmTraining();
			update.setId(trainingId);
			update.setOnnxModelOutputPath(path);
			update.setOnnxConversionStatus(CONVERSION_COMPLETED);
			update.setOnnxConversionError("");
			vlsAlgorithmTrainingService.updateAlgorithmTraining(update);
			return path;
		} catch (Exception exception) {
			String error = extractConversionError(exception);
			AlgorithmTraining update = new AlgorithmTraining();
			update.setId(trainingId);
			update.setOnnxModelOutputPath("");
			update.setOnnxConversionStatus(CONVERSION_FAILED);
			update.setOnnxConversionError(error);
			vlsAlgorithmTrainingService.updateAlgorithmTraining(update);
			log.error("ONNX模型转换失败: id={}, error={}", trainingId, error, exception);
			return null;
		}
	}

	private String convertOmAndRecord(Long trainingId, String ptModelPath, String datasetPath) {
		try {
			String path = remoteTrainingService.exportHisiliconOm(ptModelPath, datasetPath);
			if (StringUtils.isBlank(path)) {
				throw new IllegalStateException("OM转换未生成模型文件");
			}
			AlgorithmTraining update = new AlgorithmTraining();
			update.setId(trainingId);
			update.setOmModelOutputPath(path);
			update.setOmConversionStatus(CONVERSION_COMPLETED);
			update.setOmConversionError("");
			vlsAlgorithmTrainingService.updateAlgorithmTraining(update);
			return path;
		} catch (Exception exception) {
			String error = extractConversionError(exception);
			AlgorithmTraining update = new AlgorithmTraining();
			update.setId(trainingId);
			update.setOmModelOutputPath("");
			update.setOmConversionStatus(CONVERSION_FAILED);
			update.setOmConversionError(error);
			vlsAlgorithmTrainingService.updateAlgorithmTraining(update);
			log.error("OM模型转换失败: id={}, error={}", trainingId, error, exception);
			return null;
		}
	}

	private String extractConversionError(Throwable throwable) {
		Throwable current = throwable;
		while (current.getCause() != null && current.getCause() != current) {
			current = current.getCause();
		}
		String message = current.getMessage();
		if (StringUtils.isBlank(message)) {
			message = current.getClass().getSimpleName();
		}
		message = message.trim();
		return message.length() <= MAX_CONVERSION_ERROR_LENGTH
			? message
			: message.substring(0, MAX_CONVERSION_ERROR_LENGTH);
	}

	/**
	 * service conda
	 */
	@SaCheckPermission("vls:menu:algorithm-training")
	@GetMapping("/diagnose-conda")
	@Operation(summary = "诊断conda环境", description = "检查远程服务器上的conda安装情况")
	public R<String> diagnoseConda() {
		try {
			// Build
			StringBuilder diagCmd = new StringBuilder();
			diagCmd.append("echo '=== 环境诊断 ===' && ");
			diagCmd.append("echo 'PATH: '$PATH && ");
			diagCmd.append("echo '=== 查找conda ===' && ");
			diagCmd.append("which conda 2>/dev/null || echo 'conda not in PATH' && ");
			diagCmd.append("find /home -name 'conda' -type f 2>/dev/null | head -5 && ");
			diagCmd.append("find /opt -name 'conda' -type f 2>/dev/null | head -5 && ");
			diagCmd.append("find /usr -name 'conda' -type f 2>/dev/null | head -5 && ");
			diagCmd.append("echo '=== 查找conda.sh ===' && ");
			diagCmd.append("find /home -name 'conda.sh' -type f 2>/dev/null | head -5 && ");
			diagCmd.append("find /opt -name 'conda.sh' -type f 2>/dev/null | head -5 && ");
			diagCmd.append("echo '=== 查找yolo ===' && ");
			diagCmd.append("which yolo 2>/dev/null || echo 'yolo not in PATH' && ");
			diagCmd.append("find /home -name 'yolo' -type f 2>/dev/null | head -3 && ");
			diagCmd.append("echo '=== Python环境 ===' && ");
			diagCmd.append("which python 2>/dev/null || echo 'python not found' && ");
			diagCmd.append("which python3 2>/dev/null || echo 'python3 not found' && ");
			diagCmd.append("echo '=== 完成 ==='");

			SSHService.SSHExecutionResult result = sshService.executeCommand(
				sshProperties.getHost(),
				sshProperties.getPort(),
				sshProperties.getUsername(),
				sshProperties.getPassword(),
				diagCmd.toString()
			);

			if (result.isSuccess()) {
				log.info("Conda诊断成功: {}", result.getOutput());
				return R.success("Conda诊断结果:\n" + result.getOutput());
			} else {
				log.error("Conda诊断失败: {}", result.getErrorMsg());
				return R.fail("Conda诊断失败: " + result.getErrorMsg());
			}
		} catch (Exception e) {
			log.error("Conda诊断异常: {}", e.getMessage(), e);
			return R.fail("Conda诊断异常: " + e.getMessage());
		}
	}

	/**
	 * trainingtask
	 */
	@SaCheckPermission("vls:menu:algorithm-training")
	@PostMapping(value = "/{id}/stop", params = "!executionId")
	@Operation(summary = "停止训练任务", description = "停止指定的训练任务")
	public R<String> stopTraining(@Parameter(description = "训练任务ID", example = "1") @PathVariable @NotNull Long id) {

		log.info("停止训练任务: ID={}", id);
		AlgorithmTraining training = vlsAlgorithmTrainingService.selectAlgorithmTrainingById(id);
		if (training == null) {
			return R.fail("找不到训练任务");
		}

		if (com.ruoyi.vlstream.test.vlstream.compute.CloudTrainingService.isCloud(training)) {
			cloudTrainingService.stop(training);
			return R.data("stop_requested");
		}
		boolean stopped = remoteTrainingService.stopTraining(id, training.getLogPath());
		if (stopped) {
			AlgorithmTraining update = new AlgorithmTraining();
			update.setId(id);
			update.setTrainStatus(AlgorithmTrainingStatusEnum.stop);
			update.setEndTime(new Date());
			vlsAlgorithmTrainingService.updateAlgorithmTraining(update);
			return R.success("训练任务已停止");
		}
		return R.fail("训练任务停止失败");
	}

	@SaCheckPermission("vls:menu:algorithm-training")
	@PostMapping(value = "/{id}/stop", params = "executionId")
	public R<String> stopExecution(@PathVariable Long id, @RequestParam String executionId) {
		AlgorithmTraining training = vlsAlgorithmTrainingService.selectAlgorithmTrainingById(id);
		if (training == null || !com.ruoyi.vlstream.test.vlstream.compute.CloudTrainingService.isCloud(training))
			return R.fail("原云训练轮次已变化，请重新核对");
		cloudTrainingService.stop(training, executionId);
		return R.data("stop_requested");
	}

	/**
	 * Get traininglog
	 */
	@SaCheckPermission("vls:menu:algorithm-training")
	@GetMapping("/{id}/logs")
	@Operation(summary = "获取训练状态", description = "获取指定训练任务的日志")
	public R<RemoteTrainingService.LogResult> getTrainingLogs(
		@Parameter(description = "训练任务ID", example = "1") @PathVariable @NotNull Long id,
		@RequestParam(value = "logPath", required = false) String logPath,
		@RequestParam(value = "lines", defaultValue = "200") Integer lines) {

		log.info("获取训练日志：ID={}?logPath={}", id, logPath);
		AlgorithmTraining training = vlsAlgorithmTrainingService.selectAlgorithmTrainingById(id);
		if (training == null) {
			return R.fail("找不到训练任务");
		}
		if (com.ruoyi.vlstream.test.vlstream.compute.CloudTrainingService.isCloud(training)) {
			return R.data(cloudTrainingService.logs(training));
		}
		Algorithm algorithm = trainingAlgorithm(training.getAlgorithmId());
		String trainType = algorithm != null && algorithm.getCategory() != null
			? algorithm.getCategory().getCode()
			: "detect";
		RemoteTrainingService.LogResult logResult = remoteTrainingService.getTrainingLogs(
			id,
			logPath,
			trainType,
			training.getTaskName(),
			lines == null ? 200 : lines
		);
		return R.data(logResult);
	}

	/**
	 * Get training
	 */
	@SaCheckPermission("vls:menu:algorithm-training")
	@GetMapping("/{id}/status")
	@Operation(summary = "获取训练状态", description = "获取指定训练任务的状态")
	public R<RemoteTrainingService.TrainingProgress> getTrainingStatus(
		@Parameter(description = "训练任务ID", example = "1") @PathVariable @NotNull Long id,
		@RequestParam(value = "logPath", required = false) String logPath) {

		log.info("获取训练状态：ID={}?logPath={}", id, logPath);
		AlgorithmTraining training = vlsAlgorithmTrainingService.selectAlgorithmTrainingById(id);
		if (training == null) {
			return R.fail("找不到训练任务");
		}
		if (com.ruoyi.vlstream.test.vlstream.compute.CloudTrainingService.isCloud(training)) {
			return R.data(cloudTrainingService.progress(training));
		}
		if (training.getTrainStatus() == AlgorithmTrainingStatusEnum.pending) {
			RemoteTrainingService.TrainingProgress queuedProgress = new RemoteTrainingService.TrainingProgress();
			queuedProgress.setTaskId(id);
			queuedProgress.setStatus(AlgorithmTrainingStatusEnum.pending.getCode());
			queuedProgress.setPercentage(0);
			queuedProgress.setMessage("等待GPU资源：当前采用整卡独占，需等待前序任务完成且GPU无其他计算进程");
			return R.data(queuedProgress);
		}
		if (training.getTrainStatus() == AlgorithmTrainingStatusEnum.completed
			|| training.getTrainStatus() == AlgorithmTrainingStatusEnum.failed
			|| training.getTrainStatus() == AlgorithmTrainingStatusEnum.stop) {
			if (training.getTrainStatus() == AlgorithmTrainingStatusEnum.completed
				&& StringUtils.isBlank(training.getModelOutputPath())) {
				return R.data(modelFinalizingProgress(id));
			}
			RemoteTrainingService.TrainingProgress persistedProgress = new RemoteTrainingService.TrainingProgress();
			persistedProgress.setTaskId(id);
			persistedProgress.setStatus(training.getTrainStatus().getCode());
			persistedProgress.setCompleted(training.getTrainStatus() == AlgorithmTrainingStatusEnum.completed);
			persistedProgress.setFailed(training.getTrainStatus() == AlgorithmTrainingStatusEnum.failed);
			persistedProgress.setPercentage(training.getProgress());
			persistedProgress.setMessage(training.getErrorMessage());
			return R.data(persistedProgress);
		}
		RemoteTrainingService.TrainingProgress progress = remoteTrainingService.getProgress(id, logPath);
		if (progress == null) {
			progress = new RemoteTrainingService.TrainingProgress();
			progress.setTaskId(id);
			progress.setStatus(training.getTrainStatus() == null
				? AlgorithmTrainingStatusEnum.training.getCode()
				: training.getTrainStatus().getCode());
			progress.setMessage("暂未读取到训练进度");
		} else if (progress.isCompleted() && StringUtils.isBlank(training.getModelOutputPath())) {
			progress = modelFinalizingProgress(id);
		} else if (progress.isCompleted()) {
			AlgorithmTraining update = new AlgorithmTraining();
			update.setId(id);
			update.setTrainStatus(AlgorithmTrainingStatusEnum.completed);
			update.setProgress(100);
			update.setEndTime(new Date());
			vlsAlgorithmTrainingService.updateAlgorithmTraining(update);
		} else if (progress.isFailed()) {
			AlgorithmTraining update = new AlgorithmTraining();
			update.setId(id);
			update.setTrainStatus(AlgorithmTrainingStatusEnum.failed);
			update.setErrorMessage(progress.getMessage());
			update.setEndTime(new Date());
			vlsAlgorithmTrainingService.updateAlgorithmTraining(update);
		}
		return R.data(progress);
	}

	private void guardCloudUpdate(AlgorithmTraining update) {
		if (update.getId() == null) return;
		AlgorithmTraining existing = vlsAlgorithmTrainingService.selectAlgorithmTrainingById(update.getId());
		com.ruoyi.vlstream.test.vlstream.compute.ComputePublicTaskAccess.protectTrainingUpdate(existing,update);
		if (update.getAlgorithmId() != null && (existing == null || !update.getAlgorithmId().equals(existing.getAlgorithmId()))) {
			checkTrainingAlgorithm(update.getAlgorithmId());
		}
		if (com.ruoyi.vlstream.test.vlstream.compute.CloudTrainingService.isCloud(existing)) {
			protectDatasetRelation(existing, update);
			cloudTrainingService.preserveExecutionConfig(existing, update);
		} else if (hasFrozenDataset(existing)) {
			trainingPublicationService.lockForStart(existing.getId());
			protectDatasetRelation(existing, update);
			try {
				com.fasterxml.jackson.databind.node.ObjectNode original = (com.fasterxml.jackson.databind.node.ObjectNode) objectMapper.readTree(existing.getConfigParams());
				com.fasterxml.jackson.databind.node.ObjectNode merged = original.deepCopy();
				if (StringUtils.isNotBlank(update.getConfigParams())) merged.setAll((com.fasterxml.jackson.databind.node.ObjectNode) objectMapper.readTree(update.getConfigParams()));
				for (String key : new String[]{"datasetArtifactRef", "runtimeDatasetPath", "runDirectory", "trainType", "annotationType"}) {
					if (original.has(key)) merged.set(key, original.get(key)); else merged.remove(key);
				}
				update.setConfigParams(merged.toString());
			} catch (java.io.IOException | ClassCastException e) { throw new com.ruoyi.common.exception.ServiceException("训练配置格式无效"); }
		}
	}

    private Algorithm trainingAlgorithm(Long id) {
        if (id == null) return null;
        return sharedAlgorithms == null ? algorithmService.getById(id) : sharedAlgorithms.forTraining(id);
    }

    private void checkTrainingAlgorithm(Long id) {
        if (sharedAlgorithms != null && sharedAlgorithms.available() && trainingAlgorithm(id) == null) {
            throw new com.ruoyi.common.exception.ServiceException("算法不存在或无权用于训练");
        }
    }

	private boolean hasFrozenDataset(AlgorithmTraining training) {
		if (training == null || StringUtils.isBlank(training.getConfigParams())) return false;
		try {
			com.fasterxml.jackson.databind.JsonNode config = objectMapper.readTree(training.getConfigParams());
			return config.has("datasetArtifactRef") || config.has("runtimeDatasetPath");
		} catch (java.io.IOException e) { throw new com.ruoyi.common.exception.ServiceException("训练配置无法读取"); }
	}

	private void protectDatasetRelation(AlgorithmTraining original, AlgorithmTraining update) {
		if (update.getDatasetId() != null && !java.util.Objects.equals(original.getDatasetId(), update.getDatasetId()))
			throw new com.ruoyi.common.exception.ServiceException("已有训练记录的数据集关系不能直接修改，请在重新训练时选择新的数据集");
	}

	private void guardCloudMutation(Long id) {
		if (id == null) return;
		AlgorithmTraining existing = vlsAlgorithmTrainingService.selectAlgorithmTrainingById(id);
		if (com.ruoyi.vlstream.test.vlstream.compute.CloudTrainingService.isCloud(existing)) cloudTrainingService.assertInactive(existing);
		else if (hasFrozenDataset(existing)) trainingPublicationService.lockForStart(id);
	}

	private String convertRknnSafely(Long trainingId, String ptModelPath) {
		try {
			return remoteTrainingService.exportModel(ptModelPath, "rknn");
		} catch (Exception exception) {
			log.error("RKNN模型转换失败: id={}, error={}", trainingId,
				extractConversionError(exception), exception);
			return null;
		}
	}

	private RemoteTrainingService.TrainingProgress modelFinalizingProgress(Long id) {
		RemoteTrainingService.TrainingProgress progress = new RemoteTrainingService.TrainingProgress();
		progress.setTaskId(id);
		progress.setStatus(AlgorithmTrainingStatusEnum.training.getCode());
		progress.setPercentage(99);
		progress.setCompleted(false);
		progress.setMessage("训练完成，正在整理PT模型文件");
		return progress;
	}

	private String resolveDatasetDirectory(String datasetPath) {
		if (datasetPath == null || datasetPath.trim().isEmpty()) {
			return null;
		}
		String normalized = datasetPath.trim();
		while (normalized.endsWith("/")) {
			normalized = normalized.substring(0, normalized.length() - 1);
		}
		String lowerPath = normalized.toLowerCase(java.util.Locale.ROOT);
		if (lowerPath.endsWith(".yaml") || lowerPath.endsWith(".yml")) {
			int lastSlash = normalized.lastIndexOf('/');
			if (lastSlash <= 0) {
				return null;
			}
			return normalized.substring(0, lastSlash);
		}
		return normalized;
	}

	private String buildInt8RknnOutputPath(String onnxPath) {
		if (onnxPath == null || onnxPath.trim().isEmpty()) {
			return null;
		}
		String normalized = onnxPath.trim();
		int lastSlash = normalized.lastIndexOf('/');
		String dir = lastSlash >= 0 ? normalized.substring(0, lastSlash) : "";
		String fileName = lastSlash >= 0 ? normalized.substring(lastSlash + 1) : normalized;
		int dotIndex = fileName.lastIndexOf('.');
		String baseName = dotIndex > 0 ? fileName.substring(0, dotIndex) : fileName;
		String targetName = baseName + "-rk3588-int8.rknn";
		return dir.isEmpty() ? targetName : dir + "/" + targetName;
	}

	// Run before persisting queue state; a failed preflight must not create a GPU job.
	private String validateRemoteTrainingDataset(String datasetPath) {
		if (!datasetPath.startsWith("/") || !datasetPath.endsWith("/dataset.yaml")) {
			return "数据集路径无效，请重新生成数据集";
		}
		String quotedPath = "'" + datasetPath.replace("'", "'\"'\"'") + "'";
		String command = "if [ ! -f " + quotedPath + " ]; then echo MISSING; "
			+ "elif [ ! -r " + quotedPath + " ]; then echo UNREADABLE; "
			+ "elif [ ! -s " + quotedPath + " ]; then echo EMPTY; else echo READY; fi";
		try {
			SSHService.SSHExecutionResult result = sshService.executeCommand(
				sshProperties.getHost(), sshProperties.getPort(), sshProperties.getUsername(),
				sshProperties.getPassword(), command);
			if (result == null || !result.isSuccess()) {
				return "无法验证训练服务器的数据集文件，请检查训练服务器连接后重试";
			}
			String output = result.getOutput() == null ? "" : result.getOutput().trim();
			switch (output) {
				case "READY": return null;
				case "MISSING": return "训练服务器上的 dataset.yaml 不存在，请重新生成数据集";
				case "EMPTY": return "训练服务器上的 dataset.yaml 为空，请重新生成数据集";
				case "UNREADABLE": return "训练服务器上的 dataset.yaml 不可读，请检查文件权限";
				default: return "无法确认训练服务器的数据集文件状态，请检查后重试";
			}
		} catch (Exception e) {
			log.warn("Training dataset preflight failed: {}", e.getClass().getSimpleName());
			return "无法验证训练服务器的数据集文件，请检查训练服务器连接后重试";
		}
	}

	private boolean checkRemoteFileExists(String remotePath) {
		if (remotePath == null || remotePath.trim().isEmpty()) {
			return false;
		}
		String normalizedPath = remotePath.trim().replace("\"", "\\\"");
		String checkCommand = String.format("if [ -f \"%s\" ]; then echo OK; else echo MISSING; fi", normalizedPath);
		SSHService.SSHExecutionResult checkResult = sshService.executeCommand(
			sshProperties.getHost(),
			sshProperties.getPort(),
			sshProperties.getUsername(),
			sshProperties.getPassword(),
			checkCommand
		);
		if (!checkResult.isSuccess()) {
			log.warn("Remote file check failed: path={}, error={}", remotePath, checkResult.getErrorMsg());
			return false;
		}
		String output = checkResult.getOutput();
		return output != null && output.trim().equalsIgnoreCase("OK");
	}

	private Map<String, Object> parseConfigParams(String configJson) {
		if (configJson == null || configJson.trim().isEmpty()) {
			return Collections.emptyMap();
		}
		try {
			return objectMapper.readValue(configJson, new TypeReference<Map<String, Object>>() {
			});
		} catch (Exception e) {
			log.warn("解析异常: {}", e.getMessage());
			return Collections.emptyMap();
		}
	}

	/**
	 * Get configuration
	 */
	private Integer getIntFromConfig(Map<String, Object> config, String key, Integer fallback, Integer defaultValue) {
		if (config != null && config.containsKey(key)) {
			Object val = config.get(key);
			try {
				return Integer.parseInt(String.valueOf(val));
			} catch (Exception ignored) {
			}
		}
		if (fallback != null) {
			return fallback;
		}
		return defaultValue;
	}

	private String buildExtraParams(Map<String, Object> config, String extraParams) {
		StringBuilder sb = new StringBuilder();
		if (extraParams != null && !extraParams.trim().isEmpty()) {
			sb.append(extraParams.trim());
		}
		if (config != null) {
			config.forEach((k, v) -> {
				if (v == null) {
					return;
				}
				String key = k.toLowerCase();
				if (key.equals("epochs") || key.equals("batch") || key.equals("batchsize") || key.equals("imgsz") || key.equals("resolution") || key.equals("datasetid") || key.equals("datastrategy") || key.equals("autopublish") || key.equals("customvalidation")) {
					return;
				}
				sb.append(' ').append(k).append('=').append(String.valueOf(v));
			});
		}
		return sb.toString().trim();
	}

	private String resolveDatasetPath(AlgorithmTraining training) {
		if (training == null || training.getDatasetId() == null) {
			return null;
		}
		try {
			if (StringUtils.isNotBlank(training.getConfigParams())) {
				com.fasterxml.jackson.databind.JsonNode config = objectMapper.readTree(training.getConfigParams());
				if (config.has("datasetArtifactRef")) {
					return trainingDatasetRuntime.restoreDefault(training.getDatasetId(), config.path("datasetArtifactRef").asText(), config.path("runtimeDatasetPath").asText());
				}
				if (config.hasNonNull("runtimeDatasetPath")) {
					String frozen = config.path("runtimeDatasetPath").asText();
					if (!frozen.startsWith("/") || !frozen.endsWith("/dataset.yaml")) throw new java.io.IOException("训练数据目录无效");
					return frozen;
				}
			}
		} catch (java.io.IOException e) { throw new com.ruoyi.common.exception.ServiceException("本轮冻结数据集无法恢复：" + e.getMessage()); }
		AlgorithmAnnotation annotation = algorithmAnnotationService.getById(training.getDatasetId());
		if (annotation == null) {
			return null;
		}
		String datasetPath = annotation.getDatasetPath();
		if (datasetPath == null || datasetPath.trim().isEmpty()) {
			return null;
		}
		if (com.ruoyi.vlstream.test.vlstream.data.TrainingDatasetArtifactService.isReference(datasetPath)) {
			// An older training run must not borrow the dataset's newly published version.
			return remoteTrainingService.originalDatasetPath(training);
		}
		return datasetPath.trim();
	}

	/**
	 * trainingtask ID training , training ID model ID.
	 */
	@SaCheckPermission("vls:menu:algorithm-training")
	@GetMapping("/{id}/download-model")
	@Operation(summary = "下载训练产物", description = "根据训练任务ID下载该任务生成的模型文件")
	public void downloadTrainingModel(@PathVariable Long id,
		@RequestParam(defaultValue = "pt") String type, HttpServletResponse response) {
		downloadFile(response, () -> modelFileDownloadService.downloadTrainingModel(id, type, response));
	}

	/**
	 * old model , model ID history .
	 */
	@Deprecated
	@SaCheckPermission(value = {"vls:menu:algorithm-model", "vls:menu:algorithm-training", "vls:menu:vlstream:device", "vls:menu:legacy-device-management"}, mode = cn.dev33.satoken.annotation.SaMode.OR)
	@GetMapping("/download-model")
	@Operation(summary = "下载模型文件（兼容）", description = "兼容旧接口，id参数仍表示模型表ID")
	public void downloadModel(@RequestParam Long id,
		@RequestParam(defaultValue = "pt") String type, HttpServletResponse response) {
		downloadFile(response, () -> modelFileDownloadService.downloadModel(id, type, response));
	}

	/**
	 * Convert to HTTP and info.
	 */
	private void downloadFile(HttpServletResponse response, DownloadAction action) {
		try {
			action.run();
		} catch (IllegalArgumentException e) {
			ArtifactDownloadError.write(response, HttpServletResponse.SC_BAD_REQUEST, "Invalid artifact request");
		} catch (java.io.FileNotFoundException e) {
			ArtifactDownloadError.write(response, HttpServletResponse.SC_NOT_FOUND, "Artifact not found");
		} catch (com.ruoyi.vlstream.test.vlstream.service.ModelArtifactObjectStore.ArchiveReadException e) {
			log.warn("模型下载未能打开原归档文件", e);
			ArtifactDownloadError.write(response, HttpServletResponse.SC_BAD_GATEWAY, "Registered archive could not be read");
		} catch (Exception e) {
			log.error("下载模型文件失败: {}", e.getMessage(), e);
			ArtifactDownloadError.write(response, HttpServletResponse.SC_INTERNAL_SERVER_ERROR, "Artifact download failed");
		}
	}



	/**
	 * can model .
	 */
	@FunctionalInterface
	private interface DownloadAction {
		void run() throws Exception;
	}

}
