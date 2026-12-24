/*
 * SPDX-FileCopyrightText: 2021 RuoYi-Flowable-Plus
 * SPDX-FileCopyrightText: 2026 OortCloud (https://vls.oortcloudsmart.com/en/)
 * SPDX-License-Identifier: MIT
 * Created by: RuoYi-Flowable-Plus
 * Updated by: ChaoQun Lei
 */

package com.ruoyi.vlstream.test.vlstream.service.impl;

import com.ruoyi.vlstream.test.vlstream.data.AnnotationTaskType;
import com.ruoyi.vlstream.test.vlstream.data.AnnotationPayloads;
import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import javax.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springblade.core.mp.base.BaseServiceImpl;
import com.ruoyi.vlstream.test.vlstream.enums.AlgorithmAnnotationTypeEnum;
import com.ruoyi.vlstream.test.vlstream.enums.AlgorithmAnnotationStatusEnum;
import com.ruoyi.vlstream.test.vlstream.excel.VlsAnnotationInstanceExcel;
import com.ruoyi.vlstream.test.vlstream.mapper.VlsAlgorithmAnnotationMapper;
import com.ruoyi.vlstream.test.vlstream.mapper.VlsAnnotationImageMapper;
import com.ruoyi.vlstream.test.vlstream.mapper.VlsAnnotationInstanceMapper;
import com.ruoyi.vlstream.test.vlstream.pojo.entity.AlgorithmAnnotation;
import com.ruoyi.vlstream.test.vlstream.pojo.entity.AnnotationImage;
import com.ruoyi.vlstream.test.vlstream.pojo.entity.AnnotationInstance;
import com.ruoyi.vlstream.test.vlstream.pojo.vo.AnnotationInstanceVO;
import com.ruoyi.vlstream.test.vlstream.service.IVlsAnnotationImageService;
import com.ruoyi.vlstream.test.vlstream.service.IVlsAnnotationInstanceService;
import com.ruoyi.vlstream.test.vlstream.service.IVlsAnnotationLabelService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * annotationinstance service
 *
 * @author Oort
 * @since 2025-12-23
 */
@Slf4j
@Service
public class VlsAnnotationInstanceServiceImpl extends BaseServiceImpl<VlsAnnotationInstanceMapper, AnnotationInstance> implements IVlsAnnotationInstanceService {

	@Resource
	private IVlsAnnotationLabelService annotationLabelService;

	@Resource
	private IVlsAnnotationImageService annotationImageService;

	@Resource
	private VlsAlgorithmAnnotationMapper algorithmAnnotationMapper;

	@Resource
	private VlsAnnotationImageMapper annotationImageMapper;

	@Resource
	private com.ruoyi.vlstream.test.vlstream.data.DataManagementService dataManagementService;
	@Resource
	private com.ruoyi.vlstream.test.vlstream.data.DataMediaStorage dataMediaStorage;
	@Resource
	private com.ruoyi.vlstream.test.vlstream.data.SampleMediaInspector sampleMediaInspector;
	@Resource
	private com.fasterxml.jackson.databind.ObjectMapper objectMapper;

	@Override
	public IPage<AnnotationInstanceVO> selectVlsAnnotationInstancePage(IPage<AnnotationInstanceVO> page, AnnotationInstanceVO vlsAnnotationInstance) {
		return page.setRecords(baseMapper.selectVlsAnnotationInstancePage(page, vlsAnnotationInstance));
	}

	@Override
	public List<VlsAnnotationInstanceExcel> exportVlsAnnotationInstance(Wrapper<AnnotationInstance> queryWrapper) {
		List<VlsAnnotationInstanceExcel> vlsAnnotationInstanceList = baseMapper.exportVlsAnnotationInstance(queryWrapper);
		//vlsAnnotationInstanceList.forEach(vlsAnnotationInstance -> {
		//	vlsAnnotationInstance.setTypeName(DictCache.getValue(DictEnum.YES_NO, VlsAnnotationInstanceEntity.getType()));
		//});
		return vlsAnnotationInstanceList;
	}

	@Override
	public List<AnnotationInstance> getByAnnotationIdAndImageName(Long annotationId, String imageName) {
		log.debug("查询标注实例: annotationId={}, imageName={}", annotationId, imageName);
		return baseMapper.selectByAnnotationIdAndImageName(annotationId, imageName);
	}

	@Override
	@Transactional(rollbackFor = Exception.class)
	public AnnotationInstance saveAnnotation(Long annotationId, Long labelId, Long imageId, AlgorithmAnnotationTypeEnum annotationType, String annotationData) {
		dataManagementService.beginAnnotationEdit(annotationId);
		dataManagementService.validateAnnotationOwner(annotationId, imageId, java.util.Collections.singletonList(labelId));
		log.info("保存标注实例: annotationId={}, labelId={}, imageId={}", annotationId, labelId, imageId);

		AnnotationInstance instance = new AnnotationInstance();
		instance.setAnnotationId(annotationId);
		instance.setLabelId(labelId);
		instance.setImageId(imageId);
		instance.setAnnotationType(annotationType);
		instance.setAnnotationData(annotationData);
		instance.setConfidence(new BigDecimal("1.0000"));
		instance.setVerified(0);
		java.util.List<AnnotationInstance> proposed = imageInstances(annotationId, imageId);
		proposed.add(instance);
		validateTypedAnnotations(annotationId, imageId, proposed);

		save(instance);

		// new
		annotationLabelService.updateUsageCount(labelId);
		refreshAnnotationProgress(annotationId);

		log.info("标注实例保存成功，ID: {}", instance.getId());
		return instance;
	}

	@Override
	@Transactional(rollbackFor = Exception.class)
	public AnnotationInstance updateAnnotation(Long instanceId, Long labelId,
											   AlgorithmAnnotationTypeEnum annotationType, String annotationData) {
		log.info("更新标注实例: instanceId={}, labelId={}", instanceId, labelId);

		AnnotationInstance instance = baseMapper.selectById(instanceId);
		if (instance == null) {
			throw new RuntimeException("标注实例不存在");
		}

		Long oldLabelId = instance.getLabelId();
		dataManagementService.beginAnnotationEdit(instance.getAnnotationId());
		dataManagementService.validateAnnotationOwner(instance.getAnnotationId(), instance.getImageId(), java.util.Collections.singletonList(labelId));

		instance.setLabelId(labelId);
		instance.setAnnotationType(annotationType);
		instance.setAnnotationData(annotationData);

		java.util.List<AnnotationInstance> proposed = imageInstances(instance.getAnnotationId(), instance.getImageId());
		proposed.removeIf(existing -> existing.getId().equals(instanceId)); proposed.add(instance);
		validateTypedAnnotations(instance.getAnnotationId(), instance.getImageId(), proposed);
		updateById(instance);

		// new
		if (!oldLabelId.equals(labelId)) {
			annotationLabelService.updateUsageCount(oldLabelId);
			annotationLabelService.updateUsageCount(labelId);
		}

		log.info("标注实例更新成功");
		return instance;
	}

	@Override
	@Transactional(rollbackFor = Exception.class)
	public boolean deleteAnnotation(Long instanceId) {
		log.info("删除标注实例: instanceId={}", instanceId);

		AnnotationInstance instance = baseMapper.selectById(instanceId);
		if (instance == null) {
			throw new RuntimeException("标注实例不存在");
		}

		Long labelId = instance.getLabelId();
		dataManagementService.beginAnnotationEdit(instance.getAnnotationId());
		java.util.List<AnnotationInstance> remaining = imageInstances(instance.getAnnotationId(), instance.getImageId());
		remaining.removeIf(existing -> existing.getId().equals(instanceId));
		validateTypedAnnotations(instance.getAnnotationId(), instance.getImageId(), remaining, true);

		int result = baseMapper.deleteById(instanceId);

		// new
		annotationLabelService.updateUsageCount(labelId);

		if (result > 0) {
			refreshAnnotationProgress(instance.getAnnotationId());
		}

		log.info("标注实例删除成功");
		return result > 0;
	}

	@Override
	@Transactional(rollbackFor = Exception.class)
	public boolean batchSaveAnnotations(Long annotationId, Long imageId, List<AnnotationInstance> annotations) {
		dataManagementService.beginAnnotationEdit(annotationId);
		dataManagementService.validateAnnotationOwner(annotationId, imageId, annotations.stream().map(AnnotationInstance::getLabelId).collect(Collectors.toList()));
		validateTypedAnnotations(annotationId, imageId, annotations);
		log.info("批量保存标注实例: annotationId={}, imageName={}, count={}", annotationId, imageId, annotations.size());

		// Delete all annotation
		LambdaQueryWrapper<AnnotationInstance> wrapper = new LambdaQueryWrapper<>();
		wrapper.eq(AnnotationInstance::getAnnotationId, annotationId)
			.eq(AnnotationInstance::getImageId, imageId);

		List<AnnotationInstance> existingInstances = baseMapper.selectList(wrapper);
		if (!existingInstances.isEmpty()) {
			baseMapper.delete(wrapper);

			// new Delete annotation
			existingInstances.forEach(instance -> {
				annotationLabelService.updateUsageCount(instance.getLabelId());
			});
		}

		// new annotation
		for (AnnotationInstance annotation : annotations) {
			annotation.setId(null);
			annotation.setAnnotationId(annotationId);
			annotation.setImageId(imageId);
			annotation.setTenantId(dataManagementService.tenant());
			save(annotation);

			// new
			annotationLabelService.updateUsageCount(annotation.getLabelId());
		}

		refreshAnnotationProgress(annotationId);

		log.info("批量保存标注实例成功");
		return true;
	}

	@Override
	public List<AnnotationInstance> getByAnnotationId(Long annotationId) {
		log.debug("查询标注项目的所有标注实例: annotationId={}", annotationId);
		return baseMapper.selectByAnnotationId(annotationId);
	}

	@Override
	public Integer countByLabelId(Long labelId) {
		log.debug("统计标签使用次数: labelId={}", labelId);
		return baseMapper.countByLabelId(labelId);
	}

	@Override
	@Transactional(rollbackFor = Exception.class)
	public boolean deleteImageAndRelatedData(Long annotationId, Long imageId) {
		dataManagementService.beginAnnotationEdit(annotationId);
		log.info("开始删除图片及相关数据：annotationId={}, imageName={}", annotationId, imageId);

		try {
			// 1. Query all annotationinstance
			LambdaQueryWrapper<AnnotationInstance> instanceQuery = new LambdaQueryWrapper<>();
			instanceQuery.eq(AnnotationInstance::getAnnotationId, annotationId)
				.eq(AnnotationInstance::getImageId, imageId);
			List<AnnotationInstance> instances = baseMapper.selectList(instanceQuery);

			log.info("找到 {} 个标注实例需要删除", instances.size());

			// 2. each , after new
			Map<Long, Integer> labelCountMap = new HashMap<>();
			for (AnnotationInstance instance : instances) {
				Long labelId = instance.getLabelId();
				labelCountMap.put(labelId, labelCountMap.getOrDefault(labelId, 0) + 1);
			}

			// 3. Delete all annotationinstance
			if (!instances.isEmpty()) {
				List<Long> instanceIds = instances.stream()
					.map(AnnotationInstance::getId)
					.collect(Collectors.toList());

				int deletedInstances = baseMapper.deleteBatchIds(instanceIds);
				log.info("删除了 {} 个标注实例", deletedInstances);
			}

			// 4. Delete record (annotation_image )
			try {
				// Get annotation item all
				List<AnnotationImage> allImages = annotationImageService.getImagesByAnnotationId(annotationId);

				// need to Delete record
				AnnotationImage imageToDelete = null;
				for (AnnotationImage image : allImages) {
					if (imageId.equals(image.getId())) {
						imageToDelete = image;
						break;
					}
				}

				if (imageToDelete != null) {
					annotationImageService.deleteImage(imageToDelete.getId());
					log.info("删除图片记录: ID={}, imageId={}", imageToDelete.getId(), imageId);
				} else {
					log.warn("未找到要删除的图片记录: imageId={}", imageId);
				}
			} catch (Exception e) {
				log.error("删除图片记录失败: imageId={}", imageId, e);
				// , Execute after
			}

			// 5. new (annotation_label )
			for (Map.Entry<Long, Integer> entry : labelCountMap.entrySet()) {
				Long labelId = entry.getKey();
				Integer count = entry.getValue();

				//
				annotationLabelService.updateUsageCount(labelId);
				log.info("更新标签 {} 的使用计数", labelId);
			}

			refreshAnnotationProgress(annotationId);

			log.info("成功删除图片及相关数据：imageId={}", imageId);
			return true;

		} catch (Exception e) {
			log.error("删除图片及相关数据失败：imageId={}", imageId, e);
			throw new RuntimeException("删除图片及相关数据失败：" + e.getMessage());
		}
	}

	private java.util.List<AnnotationInstance> imageInstances(Long annotationId, Long imageId) {
		return new java.util.ArrayList<>(baseMapper.selectList(new LambdaQueryWrapper<AnnotationInstance>()
			.eq(AnnotationInstance::getAnnotationId, annotationId).eq(AnnotationInstance::getImageId, imageId)));
	}

	private void validateTypedAnnotations(Long annotationId, Long imageId, java.util.List<AnnotationInstance> values) {
		validateTypedAnnotations(annotationId, imageId, values, false);
	}

	private void validateTypedAnnotations(Long annotationId, Long imageId, java.util.List<AnnotationInstance> values, boolean removal) {
		AlgorithmAnnotation project = dataManagementService.project(annotationId);
		if (project == null || project.getAnnotationType() == null || values.isEmpty()) return;
		if (removal && "object_detection".equals(project.getAnnotationType())) return;
		AnnotationImage image = dataManagementService.sample(annotationId, imageId);
		if ("video".equals(image.getMediaType())) throw new com.ruoyi.common.exception.ServiceException("视频需先切图后再标注");
        if (AnnotationTaskType.isAudioCode(project.getAnnotationType())) {
            if (!"audio".equals(image.getMediaType())) throw new com.ruoyi.common.exception.ServiceException("请选择音频样本");
            AnnotationPayloads.validateAudio(AnnotationTaskType.of(project.getAnnotationType()),
                AnnotationPayloads.read(project.getAnnotationType(), values, objectMapper), image.getMediaDurationMs());
            return;
        }
        Integer width = image.getMediaWidth(), height = image.getMediaHeight();
		if (width == null || height == null || width <= 0 || height <= 0) {
			try (java.io.InputStream input = dataMediaStorage.read(image.getLocalPath()); java.io.ByteArrayOutputStream output = new java.io.ByteArrayOutputStream()) {
				byte[] buffer = new byte[32768]; int count;
				while ((count = input.read(buffer)) != -1) { if (output.size() + count > 25 * 1024 * 1024) throw new java.io.IOException("图片过大"); output.write(buffer, 0, count); }
				com.ruoyi.vlstream.test.vlstream.data.SampleMediaInspector.Inspection inspected = sampleMediaInspector.inspect(image.getOriginalName(), output.toByteArray());
				width = inspected.getWidth(); height = inspected.getHeight();
			} catch (Exception ex) { throw new com.ruoyi.common.exception.ServiceException("无法校验图片尺寸"); }
		}
		if ("object_detection".equals(project.getAnnotationType())) {
			new com.ruoyi.vlstream.test.vlstream.data.YoloDatasetWriter(objectMapper).validateForSave(values, width, height);
			return;
		}
		com.ruoyi.vlstream.test.vlstream.data.AnnotationPayloads.validate(project.getAnnotationType(),
			com.ruoyi.vlstream.test.vlstream.data.AnnotationPayloads.read(project.getAnnotationType(), values, objectMapper), width, height);
	}

	private void refreshAnnotationProgress(Long annotationId) {
		dataManagementService.beginAnnotationEdit(annotationId);
		AlgorithmAnnotation annotation = algorithmAnnotationMapper.selectById(annotationId);
		if (annotation == null) {
			throw new IllegalStateException("标注项目不存在: " + annotationId);
		}

		Integer countedImages = baseMapper.countDistinctAnnotatedImages(annotationId);
		int annotatedCount = countedImages == null ? 0 : countedImages;
		int totalCount = annotationImageMapper.countActiveImages(annotationId);
		int progress = totalCount == 0 ? 0 : Math.min(100, (annotatedCount * 100) / totalCount);

		annotation.setAnnotatedCount(annotatedCount);
		annotation.setTotalCount(totalCount);
		annotation.setProgress(progress);
		annotation.setAnnotationStatus(progress == 0
			? AlgorithmAnnotationStatusEnum.none
			: progress < 100 ? AlgorithmAnnotationStatusEnum.partial : AlgorithmAnnotationStatusEnum.completed);

		if (algorithmAnnotationMapper.updateById(annotation) <= 0) {
			throw new IllegalStateException("更新标注进度失败: " + annotationId);
		}
	}

}
