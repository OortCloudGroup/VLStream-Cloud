/* SPDX-License-Identifier: MIT */
package com.ruoyi.vlstream.test.vlstream.controller;

import cn.dev33.satoken.annotation.SaCheckPermission;
import cn.dev33.satoken.annotation.SaMode;
import cn.hutool.json.JSONObject;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.vlstream.test.vlstream.pojo.entity.AlgorithmLlmReviewConfig;
import com.ruoyi.vlstream.test.vlstream.pojo.entity.LlmProvider;
import com.ruoyi.vlstream.test.vlstream.pojo.entity.LlmReviewTask;
import com.ruoyi.vlstream.test.vlstream.service.LlmReviewManagementService;
import com.ruoyi.vlstream.test.vlstream.service.LlmReviewTaskService;
import com.ruoyi.vlstream.test.vlstream.service.OpenAiVisionClient;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.apache.commons.lang3.StringUtils;
import org.springblade.core.tool.api.R;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Base64;
import java.util.List;
import java.util.Map;

@RestController
@RequiredArgsConstructor
@RequestMapping("/vlsLlmReview")
@Tag(name = "大模型事件复核")
public class VlsLlmReviewController {

	private final LlmReviewManagementService managementService;
	private final LlmReviewTaskService taskService;
	private final OpenAiVisionClient visionClient;

	@SaCheckPermission(value = {"vls:menu:llm-provider-management", "vls:menu:algorithm-management"}, mode = SaMode.OR)
	@GetMapping("/providers")
	@Operation(summary = "查询当前租户的大模型配置")
	public R<List<LlmProvider>> providers() {
		return R.data(managementService.listProviders());
	}

	@SaCheckPermission("vls:menu:llm-provider-management")
	@GetMapping("/oortcloud-authorization")
	@Operation(summary = "查询当前租户的 OortCloud 大模型授权状态")
	public R<Map<String, Object>> oortCloudAuthorization() {
		return R.data(managementService.getOortCloudAuthorization());
	}

	@SaCheckPermission("vls:menu:llm-provider-management")
	@PostMapping("/oortcloud-authorization")
	@Operation(summary = "在平台登录校验成功后授权当前租户使用 OortCloud 大模型")
	public R<Map<String, Object>> authorizeOortCloud(@RequestBody Map<String, String> body) {
		return R.data(managementService.authorizeOortCloud(body.get("platformUserId"),
			body.get("platformUserName"), body.get("apiKey"), "true".equals(body.get("automatic"))));
	}

	@SaCheckPermission("vls:menu:llm-provider-management")
	@DeleteMapping("/oortcloud-authorization")
	public R<Map<String, Object>> revokeOortCloud() {
		return R.data(managementService.revokeOortCloud());
	}

	@SaCheckPermission("vls:menu:llm-provider-management")
	@PutMapping("/oortcloud-model")
	public R<LlmProvider> selectOortCloudModel(@RequestBody Map<String, String> body) {
		return R.data(managementService.selectOortCloudModel(body.get("modelName")));
	}

	@SaCheckPermission("vls:menu:llm-provider-management")
	@GetMapping("/providers/{id}/models")
	public R<List<String>> providerModels(@PathVariable Long id) {
		return R.data(visionClient.listModels(managementService.getProvider(id)));
	}

	@SaCheckPermission("vls:menu:llm-provider-management")
	@PostMapping("/providers")
	@Operation(summary = "新增外部大模型配置")
	public R<LlmProvider> createProvider(@RequestBody LlmProvider provider) {
		provider.setId(null);
		return R.data(managementService.saveProvider(provider));
	}

	@SaCheckPermission("vls:menu:llm-provider-management")
	@PutMapping("/providers/{id}")
	@Operation(summary = "编辑外部大模型配置")
	public R<LlmProvider> updateProvider(@PathVariable Long id, @RequestBody LlmProvider provider) {
		provider.setId(id);
		return R.data(managementService.saveProvider(provider));
	}

	@SaCheckPermission("vls:menu:llm-provider-management")
	@DeleteMapping("/providers/{id}")
	@Operation(summary = "删除外部大模型配置")
	public R<String> deleteProvider(@PathVariable Long id) {
		managementService.deleteProvider(id);
		return R.success("删除成功");
	}

	@SaCheckPermission("vls:menu:llm-provider-management")
	@PostMapping("/providers/{id}/test")
	@Operation(summary = "使用一张图片测试视觉模型")
	public R<OpenAiVisionClient.VisionDecision> testProvider(@PathVariable Long id,
											 @RequestBody Map<String, String> body) {
		String imageBase64 = body.get("imageBase64");
		String encoded = StringUtils.contains(imageBase64, "base64,")
			? StringUtils.substringAfter(imageBase64, "base64,") : imageBase64;
		if (StringUtils.isBlank(encoded)) {
			throw new ServiceException("测试图片不能为空");
		}
		try {
			return R.data(taskService.testProvider(id, body.get("prompt"), Base64.getDecoder().decode(encoded)));
		} catch (IllegalArgumentException exception) {
			throw new ServiceException("测试图片 Base64 格式不正确");
		}
	}

	@SaCheckPermission("vls:menu:algorithm-management")
	@GetMapping("/algorithms/{algorithmId}/config")
	@Operation(summary = "查询算法的大模型复核配置")
	public R<AlgorithmLlmReviewConfig> algorithmConfig(@PathVariable Long algorithmId) {
		return R.data(managementService.getAlgorithmConfig(algorithmId));
	}

	@SaCheckPermission("vls:menu:algorithm-management")
	@PutMapping("/algorithms/{algorithmId}/config")
	@Operation(summary = "保存算法的大模型复核配置")
	public R<AlgorithmLlmReviewConfig> saveAlgorithmConfig(@PathVariable Long algorithmId,
														@RequestBody AlgorithmLlmReviewConfig config) {
		return R.data(managementService.saveAlgorithmConfig(algorithmId, config));
	}

	@SaCheckPermission("vls:menu:algorithm-management")
	@PutMapping("/algorithms/{algorithmId}/config/enabled")
	public R<AlgorithmLlmReviewConfig> toggleAlgorithmConfig(@PathVariable Long algorithmId, @RequestParam boolean enabled,
			@RequestParam(required=false) String modelName, @RequestBody AlgorithmLlmReviewConfig expected) {
		return R.data(managementService.toggleAlgorithmConfig(algorithmId, enabled, expected, modelName));
	}

	@SaCheckPermission({"vls:menu:llm-review-tasks", "active-safety:events:list"})
	@PostMapping("/events/{eventId}/review")
	@Operation(summary = "立即复核已有主动安全事件，重复提交返回同一任务")
	public R<LlmReviewTask> reviewExistingEvent(@PathVariable String eventId) {
		return R.data(taskService.reviewExistingEvent(eventId));
	}

	@SaCheckPermission("vls:menu:llm-review-tasks")
	@GetMapping("/tasks")
	@Operation(summary = "分页查询大模型复核任务")
	public R<IPage<LlmReviewTask>> tasks(@RequestParam(defaultValue = "1") int current,
										 @RequestParam(defaultValue = "10") int size,
										 @RequestParam(required = false) String status,
										 @RequestParam(required = false) Long algorithmId) {
		return R.data(taskService.page(current, size, status, algorithmId));
	}

	@SaCheckPermission("vls:menu:llm-review-tasks")
	@GetMapping("/tasks/{id}")
	@Operation(summary = "查询复核任务详情")
	public R<LlmReviewTask> task(@PathVariable Long id) {
		return R.data(taskService.detail(id));
	}

	@SaCheckPermission("vls:menu:llm-review-tasks")
	@PostMapping("/tasks/{id}/manual-decision")
	@Operation(summary = "人工确认事件或误报")
	public R<LlmReviewTask> manualDecision(@PathVariable Long id, @RequestBody Map<String, String> body) {
		return R.data(taskService.manualDecision(id, body.get("decision")));
	}
}
