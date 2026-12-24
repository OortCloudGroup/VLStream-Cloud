/*
 * SPDX-FileCopyrightText: 2021 RuoYi-Flowable-Plus
 * SPDX-FileCopyrightText: 2026 OortCloud (https://vls.oortcloudsmart.com/en/)
 * SPDX-License-Identifier: MIT
 * Created by: RuoYi-Flowable-Plus
 * Updated by: ChaoQun Lei
 */

package com.ruoyi.vlstream.test.vlstream.controller;

import com.ruoyi.vlstream.test.vlstream.enums.AlgorithmCategoryEnum;
import cn.dev33.satoken.annotation.SaCheckPermission;
import cn.dev33.satoken.annotation.SaMode;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.github.xiaoymin.knife4j.annotations.ApiOperationSupport;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import javax.servlet.http.HttpServletResponse;
import javax.validation.Valid;
import javax.validation.constraints.NotNull;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springblade.core.boot.ctrl.BladeController;
import org.springblade.core.excel.util.ExcelUtil;
import org.springblade.core.mp.support.Condition;
import org.springblade.core.mp.support.Query;
import org.springblade.core.secure.BladeUser;
import org.springblade.core.tool.api.R;
import org.springblade.core.tool.utils.DateUtil;
import org.springblade.core.tool.utils.Func;
import com.ruoyi.vlstream.test.vlstream.excel.VlsAlgorithmExcel;
import com.ruoyi.vlstream.test.vlstream.pojo.entity.Algorithm;
import com.ruoyi.vlstream.test.vlstream.pojo.vo.AlgorithmVO;
import com.ruoyi.vlstream.test.vlstream.service.IVlsAlgorithmService;
import com.ruoyi.vlstream.test.vlstream.service.AlgorithmCoverService;
import com.ruoyi.vlstream.test.vlstream.wrapper.VlsAlgorithmWrapper;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;

import java.util.List;
import java.util.Map;

/**
 * algorithm control
 *
 * @author Oort
 * @since 2025-12-23
 */
@Slf4j
@RestController
@RequiredArgsConstructor
@RequestMapping("/vlsAlgorithm")
@Tag(name = "算法表", description = "算法表接口")
public class VlsAlgorithmController extends BladeController {
    @org.springframework.beans.factory.annotation.Autowired
    private com.ruoyi.vlstream.test.vlstream.service.SharedAlgorithmCatalog shared;

	private final IVlsAlgorithmService vlsAlgorithmService;
	private final AlgorithmCoverService covers;

	@SaCheckPermission("vls:menu:algorithm-management")
	@PostMapping(value = "/{id}/image", consumes = "multipart/form-data")
	@Operation(summary = "上传算法封面", description = "上传至现有对象存储，保存算法时绑定图片引用")
	public R<Algorithm> uploadImage(@PathVariable Long id, @RequestPart("file") MultipartFile file) throws IOException {
		return R.data(covers.upload(id, file));
	}

	/**
	 * algorithm
	 */
	@SaCheckPermission(value = {"vls:menu:algorithm-management", "vls:menu:algorithm-training", "vls:menu:algorithm-model", "vls:menu:algorithm-arrangement"}, mode = SaMode.OR)
	@GetMapping("/detail")
	@ApiOperationSupport(order = 1)
	@Operation(summary = "详情", description = "传入vlsAlgorithm")
	public R<AlgorithmVO> detail(Algorithm vlsAlgorithm) {
		Algorithm detail = vlsAlgorithmService.getOne(Condition.getQueryWrapper(vlsAlgorithm));
		covers.prepare(detail);
		return R.data(VlsAlgorithmWrapper.build().entityVO(detail));
	}

	/**
	 * algorithm
	 */
	@SaCheckPermission(value = {"vls:menu:algorithm-management", "vls:menu:algorithm-training", "vls:menu:algorithm-model", "vls:menu:algorithm-arrangement"}, mode = SaMode.OR)
	@GetMapping("/list")
	@ApiOperationSupport(order = 2)
	@Operation(summary = "分页", description = "传入vlsAlgorithm")
	public R<IPage<AlgorithmVO>> list(@Parameter(hidden = true) @RequestParam Map<String, Object> vlsAlgorithm, Query query) {
		IPage<Algorithm> pages = vlsAlgorithmService.page(Condition.getPage(query), Condition.getQueryWrapper(vlsAlgorithm, Algorithm.class));
		pages.getRecords().forEach(covers::prepare);
		return R.data(VlsAlgorithmWrapper.build().pageVO(pages));
	}


	/**
	 * algorithm Custom
	 */
	@SaCheckPermission(value = {"vls:menu:algorithm-management", "vls:menu:algorithm-training", "vls:menu:algorithm-model", "vls:menu:algorithm-arrangement"}, mode = SaMode.OR)
	@GetMapping("/page")
	@ApiOperationSupport(order = 3)
	@Operation(summary = "分页", description = "传入vlsAlgorithm")
	public R<?> page(AlgorithmVO vlsAlgorithm, Query query,
	                 @RequestParam(defaultValue = "false") boolean forTraining,
                     @RequestParam(defaultValue = "false") boolean forModelBinding) {
        if (forModelBinding && !forTraining && shared != null && shared.available()) {
            IPage<Algorithm> options = Condition.getPage(query);
            return R.data(shared.modelTargets(new Page<>(options.getCurrent(), options.getSize()), vlsAlgorithm.getName(),
                vlsAlgorithm.getCategory() == null ? null : vlsAlgorithm.getCategory().getCode()));
        }
        vlsAlgorithm.setTrainingCategories(forTraining ? AlgorithmCategoryEnum.codesByModality("vision") : null);
        if (forTraining && shared != null && shared.available()) {
            cn.dev33.satoken.stp.StpUtil.checkPermission("vls:menu:algorithm-training");
            IPage<Algorithm> options = Condition.getPage(query);
            return R.data(shared.page(new Page<>(options.getCurrent(), options.getSize()), null, vlsAlgorithm.getName(),
                vlsAlgorithm.getCategory() == null ? null : vlsAlgorithm.getCategory().getCode(), vlsAlgorithm.getTrainingCategories()));
        }
		IPage<AlgorithmVO> pages = vlsAlgorithmService.selectVlsAlgorithmPage(Condition.getPage(query), vlsAlgorithm);
		for (AlgorithmVO algorithm : pages.getRecords()) {
			covers.prepare(algorithm);
			algorithm.setCategoryName(algorithm.getCategory() == null ? null : algorithm.getCategory().getDescription());
		}
		return R.data(pages);
	}

	/**
	 * algorithm Add
	 */
	@SaCheckPermission("vls:menu:algorithm-management")
	@PostMapping("/save")
	@ApiOperationSupport(order = 4)
	@Operation(summary = "新增", description = "传入vlsAlgorithm")
	public R save(@Valid @RequestBody Algorithm vlsAlgorithm) {
		covers.validate(vlsAlgorithm);
		vlsAlgorithm.setId(null);
		return R.status(vlsAlgorithmService.createAlgorithm(vlsAlgorithm));
	}

	/**
	 * algorithm Update
	 */
	@SaCheckPermission("vls:menu:algorithm-management")
	@PostMapping("/update")
	@ApiOperationSupport(order = 5)
	@Operation(summary = "修改", description = "传入vlsAlgorithm")
	public R update(@Valid @RequestBody Algorithm vlsAlgorithm) {
		covers.validate(vlsAlgorithm);
		return R.status(vlsAlgorithmService.updateAlgorithm(vlsAlgorithm));
	}

	/**
	 * algorithm Add Update
	 */
	@SaCheckPermission("vls:menu:algorithm-management")
	@PostMapping("/submit")
	@ApiOperationSupport(order = 6)
	@Operation(summary = "新增或修改", description = "传入vlsAlgorithm")
	public R submit(@Valid @RequestBody Algorithm vlsAlgorithm) {
		covers.validate(vlsAlgorithm);
		return R.status(vlsAlgorithm.getId() == null ? vlsAlgorithmService.createAlgorithm(vlsAlgorithm)
			: vlsAlgorithmService.updateAlgorithm(vlsAlgorithm));
	}

	/**
	 * algorithm Delete
	 */
	@SaCheckPermission("vls:menu:algorithm-management")
	@GetMapping("/remove")
	@ApiOperationSupport(order = 7)
	@Operation(summary = "逻辑删除", description = "传入ids")
	public R remove(@Parameter(description = "主键集合", required = true) @RequestParam String ids) {
		return R.status(vlsAlgorithmService.batchDeleteAlgorithms(Func.toLongList(ids)));
	}

	/**
	 * Export data
	 */
	@SaCheckPermission("vls:menu:algorithm-management")
	@GetMapping("/export-vlsAlgorithm")
	@ApiOperationSupport(order = 8)
	@Operation(summary = "导出数据", description = "传入vlsAlgorithm")
	public void exportVlsAlgorithm(@Parameter(hidden = true) @RequestParam Map<String, Object> vlsAlgorithm, BladeUser bladeUser, HttpServletResponse response) {
		QueryWrapper<Algorithm> queryWrapper = Condition.getQueryWrapper(vlsAlgorithm, Algorithm.class);
		//if (!AuthUtil.isAdministrator()) {
		//	queryWrapper.lambda().eq(VlsAlgorithmEntity::getTenantId, bladeUser.getTenantId());
		//}
		//queryWrapper.lambda().eq(VlsAlgorithmEntity::getIsDeleted, BladeConstant.DB_NOT_DELETED);
		List<VlsAlgorithmExcel> list = vlsAlgorithmService.exportVlsAlgorithm(queryWrapper);
		ExcelUtil.export(response, "算法表数据" + DateUtil.today(), "算法表数据表", list, VlsAlgorithmExcel.class);
	}

	/**
	 * IDQuery algorithm list
	 */
	@SaCheckPermission(value = {"vls:menu:algorithm-management", "vls:menu:algorithm-training", "vls:menu:algorithm-model", "vls:menu:algorithm-arrangement"}, mode = SaMode.OR)
	@GetMapping("/repository/{repositoryId}")
	@Operation(summary = "根据仓库ID查询算法列表", description = "获取指定仓库下的所有算法")
	public R<List<Algorithm>> getAlgorithmsByRepositoryId(
		@Parameter(description = "仓库ID", example = "1") @PathVariable @NotNull Long repositoryId) {

		log.info("根据仓库ID查询算法列表：{}", repositoryId);

		List<Algorithm> algorithms = vlsAlgorithmService.getByRepositoryId(repositoryId);
		algorithms.forEach(covers::prepare);
		return R.data(algorithms);
	}

	/**
	 * Query algorithm list
	 */
	@SaCheckPermission(value = {"vls:menu:algorithm-management", "vls:menu:algorithm-training", "vls:menu:algorithm-model", "vls:menu:algorithm-arrangement"}, mode = SaMode.OR)
	@GetMapping("/category/{category}")
	@Operation(summary = "根据分类查询算法列表", description = "获取指定分类的所有算法")
	public R<List<Algorithm>> getAlgorithmsByCategory(
		@Parameter(description = "算法类型", example = "person-detection") @PathVariable String category) {

		log.info("根据分类查询算法列表：{}", category);

		List<Algorithm> algorithms = vlsAlgorithmService.getByCategory(category);
		algorithms.forEach(covers::prepare);
		return R.data(algorithms);
	}

	/**
	 * IDQuery algorithm
	 */
	@SaCheckPermission(value = {"vls:menu:algorithm-management", "vls:menu:algorithm-training", "vls:menu:algorithm-model", "vls:menu:algorithm-arrangement"}, mode = SaMode.OR)
	@GetMapping("/{id}")
	@Operation(summary = "查询算法详情", description = "根据ID获取算法详细信息")
	public R<Algorithm> getAlgorithmById(
		@Parameter(description = "算法ID", example = "1") @PathVariable @NotNull Long id) {

		log.info("查询算法详情：ID={}", id);

		Algorithm algorithm = vlsAlgorithmService.getById(id);
		if (algorithm == null && shared != null) algorithm = shared.visible(id);
		if (algorithm == null) {
			return R.fail("算法不存在");
		}

		covers.prepare(algorithm);
		return R.data(algorithm);
	}

	/**
	 * algorithm
	 */
	@SaCheckPermission("vls:menu:algorithm-management")
	@PostMapping
	@Operation(summary = "创建算法", description = "新增算法")
	public R<String> createAlgorithm(@Valid @RequestBody Algorithm algorithm) {
		covers.validate(algorithm);
		log.info("创建算法：{}", algorithm.getName());

		boolean success = vlsAlgorithmService.createAlgorithm(algorithm);
		if (success) {
			return R.success("算法创建成功");
		} else {
			return R.fail("算法创建失败，同一仓库下名称可能已存在");
		}
	}

	/**
	 * new algorithm
	 */
	@SaCheckPermission("vls:menu:algorithm-management")
	@PutMapping("/{id}")
	@Operation(summary = "更新算法", description = "根据ID更新算法信息")
	public R<String> updateAlgorithm(
		@Parameter(description = "算法ID", example = "1") @PathVariable @NotNull Long id,
		@Valid @RequestBody Algorithm algorithm) {

		log.info("更新算法：ID={}", id);

		algorithm.setId(id);
		covers.validate(algorithm);
		boolean success = vlsAlgorithmService.updateAlgorithm(algorithm);

		if (success) {
			return R.success("算法更新成功");
		} else {
			return R.fail("算法更新失败");
		}
	}

	/**
	 * Delete algorithm
	 */
	@SaCheckPermission("vls:menu:algorithm-management")
	@DeleteMapping("/{id}")
	@Operation(summary = "删除算法", description = "根据ID删除算法（软删除）")
	public R<String> deleteAlgorithm(
		@Parameter(description = "算法ID", example = "1") @PathVariable @NotNull Long id) {

		log.info("删除算法：ID={}", id);

		boolean success = vlsAlgorithmService.deleteAlgorithm(id);
		if (success) {
			return R.success("算法删除成功");
		} else {
			return R.fail("算法删除失败");
		}
	}

	/**
	 * Batch delete algorithm
	 */
	@SaCheckPermission("vls:menu:algorithm-management")
	@DeleteMapping("/batch")
	@Operation(summary = "批量删除算法", description = "根据ID列表批量删除算法")
	public R<String> batchDeleteAlgorithms(@RequestBody List<Long> ids) {
		log.info("批量删除算法：IDs={}", ids);

		if (ids == null || ids.isEmpty()) {
			return R.fail("请选择要删除的算法");
		}

		boolean success = vlsAlgorithmService.batchDeleteAlgorithms(ids);
		if (success) {
			return R.success("算法批量删除成功");
		} else {
			return R.fail("算法批量删除失败");
		}
	}

	/**
	 * new
	 */
	@SaCheckPermission("vls:menu:algorithm-management")
	@PutMapping("/{id}/deploy-status")
	@Operation(summary = "更新部署状态", description = "更新算法的部署状态")
	public R<String> updateDeployStatus(
		@Parameter(description = "算法ID", example = "1") @PathVariable @NotNull Long id,
		@Parameter(description = "部署状态", example = "deployed") @RequestParam @NotNull String deployStatus) {

		log.info("更新算法部署状态：ID={}, Status={}", id, deployStatus);

		boolean success = vlsAlgorithmService.updateDeployStatus(id, deployStatus);
		if (success) {
			return R.success("部署状态更新成功");
		} else {
			return R.fail("部署状态更新失败");
		}
	}

	/**
	 * new
	 */
	@SaCheckPermission("vls:menu:algorithm-management")
	@PutMapping("/batch/deploy-status")
	@Operation(summary = "批量更新部署状态", description = "批量更新算法的部署状态")
	public R<String> batchUpdateDeployStatus(
		@RequestBody List<Long> ids,
		@Parameter(description = "部署状态", example = "deployed") @RequestParam @NotNull String deployStatus) {

		log.info("批量更新算法部署状态：IDs={}, Status={}", ids, deployStatus);

		if (ids == null || ids.isEmpty()) {
			return R.fail("请选择要更新的算法");
		}

		boolean success = vlsAlgorithmService.batchUpdateDeployStatus(ids, deployStatus);
		if (success) {
			return R.success("部署状态批量更新成功");
		} else {
			return R.fail("部署状态批量更新失败");
		}
	}

	/**
	 * algorithm device
	 */
	@SaCheckPermission(value = {"vls:menu:algorithm-management", "vls:menu:algorithm-arrangement"}, mode = SaMode.OR)
	@PostMapping("/{id}/deploy")
	@Operation(summary = "部署算法到设备", description = "将算法部署到指定设备")
	public R<String> deployAlgorithmToDevices(
		@Parameter(description = "算法ID", example = "1") @PathVariable @NotNull Long algorithmId,
		@RequestBody List<Long> deviceIds) {

		log.info("部署算法到设备：AlgorithmId={}, DeviceIds={}", algorithmId, deviceIds);

		if (deviceIds == null || deviceIds.isEmpty()) {
			return R.fail("请选择要部署的设备");
		}

        Algorithm target = vlsAlgorithmService.getById(algorithmId);
        if (target == null && shared != null) target = shared.visible(algorithmId);
        if (target != null && "audio".equals(target.getModality())) return R.fail("音频算法暂不支持下发到视频摄像机");
        boolean success = vlsAlgorithmService.deployAlgorithmToDevices(algorithmId, deviceIds);
		if (success) {
			return R.success("算法部署成功");
		} else {
			return R.fail("算法部署失败");
		}
	}

	/**
	 * algorithm
	 */
	@SaCheckPermission("vls:menu:algorithm-management")
	@PostMapping("/{algorithmId}/evaluate")
	@Operation(summary = "算法评估", description = "对算法进行性能评估")
	public R<Map<String, Object>> evaluateAlgorithm(@Parameter(description = "算法ID", example = "1") @PathVariable @NotNull Long algorithmId) {

		log.info("算法评估：AlgorithmId={}", algorithmId);

		Map<String, Object> result = vlsAlgorithmService.evaluateAlgorithm(algorithmId);
		if (result != null) {
			return R.data(result);
		} else {
			return R.fail("算法评估失败，算法不存在");
		}
	}

	/**
	 * Get algorithm
	 */
	@SaCheckPermission("vls:menu:algorithm-management")
	@GetMapping("/statistics/category")
	@Operation(summary = "获取算法分类统计", description = "获取各分类的算法数量统计")
	public R<List<Map<String, Object>>> getCategoryStatistics() {
		log.info("获取算法分类统计");

		List<Map<String, Object>> statistics = vlsAlgorithmService.getCategoryStatistics();
		return R.data(statistics);
	}

	/**
	 * Get algorithm
	 */
	@SaCheckPermission("vls:menu:algorithm-management")
	@GetMapping("/statistics/type")
	@Operation(summary = "获取算法类型统计", description = "获取各类型的算法数量统计")
	public R<List<Map<String, Object>>> getTypeStatistics() {
		log.info("获取算法类型统计");

		List<Map<String, Object>> statistics = vlsAlgorithmService.getTypeStatistics();
		return R.data(statistics);
	}

	/**
	 * Get
	 */
	@SaCheckPermission("vls:menu:algorithm-management")
	@GetMapping("/statistics/deploy-status")
	@Operation(summary = "获取部署状态统计", description = "获取各部署状态的算法数量统计")
	public R<List<Map<String, Object>>> getDeployStatusStatistics() {
		log.info("获取部署状态统计");

		List<Map<String, Object>> statistics = vlsAlgorithmService.getDeployStatusStatistics();
		return R.data(statistics);
	}

	/**
	 * algorithm
	 */
	@SaCheckPermission("vls:menu:algorithm-management")
	@GetMapping("/count/repository/{repositoryId}")
	@Operation(summary = "统计某仓库下的算法数量", description = "获取指定仓库的算法数量")
	public R<Long> countByRepositoryId(
		@Parameter(description = "仓库ID", example = "1") @PathVariable @NotNull Long repositoryId) {

		log.info("统计某仓库下的算法数量：RepositoryId={}", repositoryId);

		Long count = vlsAlgorithmService.countByRepositoryId(repositoryId);
		return R.data(count);
	}

}
