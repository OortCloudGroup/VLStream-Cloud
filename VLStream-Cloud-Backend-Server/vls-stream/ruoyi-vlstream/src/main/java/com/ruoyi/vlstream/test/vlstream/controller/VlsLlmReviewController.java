/* SPDX-License-Identifier: MIT */
package com.ruoyi.vlstream.test.vlstream.controller;

import cn.dev33.satoken.annotation.SaCheckPermission;
import cn.dev33.satoken.annotation.SaMode;
import com.ruoyi.vlstream.test.vlstream.enums.AlgorithmCategoryEnum;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.vlstream.test.vlstream.pojo.dto.ReviewScopeRule;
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
import org.springframework.web.bind.annotation.RequestAttribute;
import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.vlstream.test.vlstream.service.LlmSystemProviderService;
import com.ruoyi.vlstream.test.vlstream.service.JevDecisionClient;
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
	private final JevDecisionClient jev;

	@SaCheckPermission(value = {"vls:menu:llm-provider-management", "vls:menu:algorithm-management"}, mode = SaMode.OR)
	@GetMapping("/providers")
	@Operation(summary = "查询当前租户的大模型配置")
	public R<List<LlmProvider>> providers() {
		return R.data(managementService.listProviders());
	}

	@SaCheckPermission("vls:menu:llm-review-tasks")
	@GetMapping("/options")
	public R<List<Map<String, Object>>> options() {
		return R.data(managementService.reviewOptions());
	}

	@SaCheckPermission("vls:menu:algorithm-management")
	@PostMapping("/algorithms/suggested-prompt")
	public R<String> suggestedPrompt(@RequestBody Map<String, String> body) {
		return R.data(managementService.suggestedPrompt(body.get("name"),
			org.apache.commons.lang3.EnumUtils.getEnum(AlgorithmCategoryEnum.class, body.get("category"))));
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
	public R<Map<String, Object>> authorizeOortCloud(@RequestBody Map<String, String> body,
			@RequestAttribute("vls.assistant.verifiedPlatformId") String verifiedId) {
		if (!verifiedId.equals(body.get("platformUserId"))) throw new ServiceException("平台授权账号不匹配", 403);
		return R.data(managementService.authorizeOortCloud(verifiedId,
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
		return R.data(visionClient.listModels(managementService.requireAvailable(id)));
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
	@Operation(summary = "使用单张图片或内置视觉模型的短视频测试连通性")
	public R<OpenAiVisionClient.VisionDecision> testProvider(@PathVariable Long id,
											 @RequestBody Map<String, String> body) {
		LlmProvider provider = managementService.requireAvailable(id);
		if (JevDecisionClient.supports(provider)) {
			if (StringUtils.isNotBlank(body.get("videoBase64")) || StringUtils.isNotBlank(body.get("imageBase64")))
				throw new ServiceException("请使用示例状态测试 Jev 决策接口");
			return R.data(jev.test(provider, body.get("prompt")));
		}
		String video = body.get("videoBase64");
		if (StringUtils.isNotBlank(video)) {
			if (!LlmSystemProviderService.VISION_ID.equals(id) || StringUtils.isNotBlank(body.get("imageBase64")))
				throw new ServiceException("短视频测试仅支持内置视觉模型，请单独上传 MP4");
			String data = StringUtils.removeStart(video, "data:video/mp4;base64,");
			if (data.length() > 4 * ((OpenAiVisionClient.MAX_TEST_VIDEO_BYTES + 2) / 3))
				throw new ServiceException("测试视频不能超过 8 MiB");
			byte[] clip;
			try {
				clip = Base64.getDecoder().decode(data);
			} catch (IllegalArgumentException invalid) {
				throw new ServiceException("测试视频 Base64 格式不正确");
			}
			return R.data(visionClient.testVideo(provider, body.get("prompt"), clip));
		}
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
	public R<LlmReviewTask> reviewExistingEvent(@PathVariable String eventId,
			@RequestBody(required = false) ReviewScopeRule rule) {
		return R.data(taskService.reviewExistingEvent(eventId, null, rule == null ? null : rule.getProviderId(),
			rule == null ? null : rule.getPromptTemplate()));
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
