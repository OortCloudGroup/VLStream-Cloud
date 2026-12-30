/* SPDX-License-Identifier: MIT */
package com.ruoyi.vlstream.test.vlstream.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.vlstream.test.vlstream.mapper.AlgorithmLlmReviewConfigMapper;
import com.ruoyi.vlstream.test.vlstream.mapper.LlmProviderMapper;
import com.ruoyi.vlstream.test.vlstream.mapper.VlsAlgorithmMapper;
import com.ruoyi.vlstream.test.vlstream.enums.AlgorithmCategoryEnum;
import com.ruoyi.vlstream.test.vlstream.pojo.entity.Algorithm;
import com.ruoyi.vlstream.test.vlstream.pojo.entity.AlgorithmLlmReviewConfig;
import com.ruoyi.vlstream.test.vlstream.pojo.entity.LlmProvider;
import com.ruoyi.vlstream.test.vlstream.pojo.dto.ReviewScopeRule;
import lombok.RequiredArgsConstructor;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.LinkedHashMap;

/** CRUD and validation boundary for provider and algorithm review settings. */
@Service
@RequiredArgsConstructor
public class LlmReviewManagementService {
    @org.springframework.beans.factory.annotation.Autowired
    private SharedAlgorithmCatalog shared;
    @org.springframework.beans.factory.annotation.Autowired
    private VisionCapabilities visual;

	public static final String DEFAULT_PROMPT = LlmReviewPrompts.DEFAULT;

	private final LlmProviderMapper providerMapper;
	private final AlgorithmLlmReviewConfigMapper configMapper;
	private final VlsAlgorithmMapper algorithmMapper;
	private final LlmApiKeyCipher apiKeyCipher;
	private final LlmSystemProviderService systemProviderService;

	public List<LlmProvider> listProviders() {
		systemProviderService.getOrCreate();
		List<LlmProvider> providers = providerMapper.selectList(new LambdaQueryWrapper<LlmProvider>()
			.orderByDesc(LlmProvider::getCreateTime));
		for (LlmProvider provider : providers) {
			mask(provider);
			visual.inspect(provider);
		}
		providers.sort((left, right) -> Boolean.compare(Boolean.TRUE.equals(right.getSystemProvider()),
			Boolean.TRUE.equals(left.getSystemProvider())));
		LlmProvider builtin = systemProviderService.vision();
		builtin.setMediaCapability("VIDEO");
		providers.add(Math.min(1, providers.size()), builtin);
		return providers;
	}

	public LlmProvider getProvider(Long id) {
		if (LlmSystemProviderService.VISION_ID.equals(id)) return systemProviderService.vision();
		LlmProvider provider = providerMapper.selectById(id);
		if (provider == null) {
			throw new ServiceException("大模型配置不存在");
		}
		return provider;
	}

	@Transactional(rollbackFor = Exception.class)
	public LlmProvider saveProvider(LlmProvider input) {
		validateProvider(input);
		input.setName(input.getName().trim());
		if (input.getId() == null) {
			validateExternalName(input.getName());
			if (StringUtils.isBlank(input.getApiKey())) {
				throw new ServiceException("API Key 不能为空");
			}
			input.setApiKeyCiphertext(apiKeyCipher.encrypt(input.getApiKey()));
			input.setStatus(1);
			input.setIsDeleted(0);
			providerMapper.insert(input);
		} else {
			LlmProvider existing = getProvider(input.getId());
			if (systemProviderService.isSystemProvider(existing)) {
				throw new ServiceException("内置 OortCloud 大模型不能编辑");
			}
			validateExternalName(input.getName());
			existing.setName(input.getName());
			if (StringUtils.isBlank(input.getApiKey()) && !sameOrigin(existing.getBaseUrl(), input.getBaseUrl()))
				throw new ServiceException("更换模型服务地址后请重新填写 API Key");
			existing.setBaseUrl(input.getBaseUrl());
			existing.setModelName(input.getModelName());
			existing.setTimeoutSeconds(input.getTimeoutSeconds());
			existing.setEnabled(input.getEnabled());
			if (StringUtils.isNotBlank(input.getApiKey())) {
				existing.setApiKeyCiphertext(apiKeyCipher.encrypt(input.getApiKey()));
			}
			providerMapper.updateById(existing);
			input = existing;
		}
		mask(input);
		input.setMediaCapability(VisionCapabilities.mode(input));
		return input;
	}

	@Transactional(rollbackFor = Exception.class)
	public void deleteProvider(Long id) {
		LlmProvider provider = getProvider(id);
		if (systemProviderService.isSystemProvider(provider)) {
			throw new ServiceException("内置 OortCloud 大模型不能删除");
		}
		Long references = configMapper.selectCount(new LambdaQueryWrapper<AlgorithmLlmReviewConfig>()
			.eq(AlgorithmLlmReviewConfig::getProviderId, id)
			.eq(AlgorithmLlmReviewConfig::getEnabled, true));
		if (references != null && references > 0) {
			throw new ServiceException("该大模型仍被已启用的算法复核配置引用");
		}
		if (providerMapper.countScopeReferences(provider.getTenantId(), id) > 0)
			throw new ServiceException("该大模型仍被设备、分类或场景复核引用");
		providerMapper.deleteById(id);
	}

	@Transactional(rollbackFor = Exception.class)
	public Map<String, Object> authorizeOortCloud(String platformUserId, String platformUserName,
										 String apiKey) {
		return authorizationStatus(systemProviderService.authorize(platformUserId, platformUserName, apiKey));
	}

	public Map<String, Object> getOortCloudAuthorization() {
		return authorizationStatus(systemProviderService.getOrCreate());
	}

	public Map<String, Object> authorizeOortCloud(String platformUserId, String platformUserName,
			String apiKey, boolean automatic) {
		return authorizationStatus(systemProviderService.authorize(platformUserId, platformUserName, apiKey, automatic));
	}

	public Map<String, Object> revokeOortCloud() {
		return authorizationStatus(systemProviderService.revoke());
	}

	public LlmProvider selectOortCloudModel(String modelName) {
		return systemProviderService.selectModel(modelName);
	}

	public AlgorithmLlmReviewConfig getAlgorithmConfig(Long algorithmId) {
		AlgorithmLlmReviewConfig config = algorithmId == null ? null : configMapper.selectOne(
			new LambdaQueryWrapper<AlgorithmLlmReviewConfig>()
				.eq(AlgorithmLlmReviewConfig::getAlgorithmId, algorithmId)
				.last("limit 1"));
		if (config == null) config = defaultAlgorithmConfig(algorithmId);
		resolveAlgorithmPrompt(config);
		return config;
	}

	public String suggestedPrompt(String name, AlgorithmCategoryEnum category) {
		return LlmReviewPrompts.suggest(name, category);
	}

	void resolveAlgorithmPrompt(AlgorithmLlmReviewConfig config) {
		if (config.getAlgorithmId() != null && LlmReviewPrompts.isDefault(config.getPromptTemplate())) {
			Algorithm algorithm = algorithmMapper.selectById(config.getAlgorithmId());
			config.setPromptTemplate(algorithm == null ? DEFAULT_PROMPT : suggestedPrompt(algorithm.getName(), algorithm.getCategory()));
		}
	}

	private AlgorithmLlmReviewConfig defaultAlgorithmConfig(Long algorithmId) {
		AlgorithmLlmReviewConfig defaults = new AlgorithmLlmReviewConfig();
		defaults.setAlgorithmId(algorithmId);
		defaults.setProviderId(systemProviderService.getOrCreate().getId());
		defaults.setEnabled(false);
		defaults.setPromptTemplate(DEFAULT_PROMPT);
		defaults.setDecisionThreshold(new BigDecimal("0.8000"));
		defaults.setMaxRetries(2);
		defaults.setFailureStrategy("MANUAL_REVIEW");
		defaults.setImageMode("FULL_AND_CROP");
		return defaults;
	}

	public AlgorithmLlmReviewConfig getEventReviewConfig() {
		return defaultAlgorithmConfig(null);
	}

	@Transactional(rollbackFor = Exception.class)
	public AlgorithmLlmReviewConfig saveAlgorithmConfig(Long algorithmId,
													 AlgorithmLlmReviewConfig input) {
		lockWritableAlgorithm(algorithmId, input != null && Boolean.TRUE.equals(input.getEnabled()));
		return persistAlgorithmConfig(algorithmId,input,lockedConfig(algorithmId));
	}

	private void lockWritableAlgorithm(Long algorithmId, boolean enabling) {
		com.ruoyi.vlstream.test.vlstream.pojo.entity.Algorithm algorithm = algorithmMapper.selectOne(
			new com.baomidou.mybatisplus.core.conditions.query.QueryWrapper<com.ruoyi.vlstream.test.vlstream.pojo.entity.Algorithm>()
				.eq("id", algorithmId).last("for update"));
		if (algorithm == null) {
			throw new ServiceException("算法不存在");
		}
        if (enabling && "audio".equals(algorithm.getModality())) throw new ServiceException("音频算法不支持视觉大模型事件复核");
        if (shared != null) shared.checkAlgorithmWritable(algorithm);
	}

	private AlgorithmLlmReviewConfig lockedConfig(Long algorithmId) {
		return configMapper.selectOne(new LambdaQueryWrapper<AlgorithmLlmReviewConfig>()
			.eq(AlgorithmLlmReviewConfig::getAlgorithmId, algorithmId).last("limit 1 for update"));
	}

	private List<Object> reviewSettings(AlgorithmLlmReviewConfig c) {
		return java.util.Arrays.asList(c.getAlgorithmId(), c.getId(), c.getEnabled(), c.getProviderId(), c.getPromptTemplate(),
			c.getDecisionThreshold()==null?null:c.getDecisionThreshold().stripTrailingZeros(), c.getMaxRetries(), c.getFailureStrategy(), c.getImageMode());
	}

	@Transactional(rollbackFor = Exception.class)
	public AlgorithmLlmReviewConfig toggleAlgorithmConfig(Long id, boolean enabled, AlgorithmLlmReviewConfig expected, String modelName) {
		lockWritableAlgorithm(id, enabled);
		AlgorithmLlmReviewConfig existing = lockedConfig(id);
		AlgorithmLlmReviewConfig current = existing == null ? defaultAlgorithmConfig(id) : existing;
		resolveAlgorithmPrompt(current);
		if (!reviewSettings(current).equals(reviewSettings(expected))) throw new ServiceException("复核配置已变化，请重新核对后确认。",409);
		if (enabled) {
			LlmProvider provider = LlmSystemProviderService.VISION_ID.equals(current.getProviderId())
				? systemProviderService.requireVision() : providerMapper.selectOne(new LambdaQueryWrapper<LlmProvider>()
				.eq(LlmProvider::getId,current.getProviderId()).last("for update"));
			if (provider==null || !StringUtils.equals(modelName,provider.getModelName()))
				throw new ServiceException("视觉模型已变化，请重新核对后确认。",409);
		}
		current.setEnabled(enabled);
		return persistAlgorithmConfig(id,current,existing);
	}

	private AlgorithmLlmReviewConfig persistAlgorithmConfig(Long algorithmId, AlgorithmLlmReviewConfig input, AlgorithmLlmReviewConfig existing) {
		input.setAlgorithmId(algorithmId);
		applyConfigDefaults(input);
		validateAlgorithmConfig(input);
		if (existing == null) {
			input.setStatus(1);
			input.setIsDeleted(0);
			configMapper.insert(input);
			return input;
		}
		existing.setProviderId(input.getProviderId());
		existing.setEnabled(input.getEnabled());
		existing.setPromptTemplate(input.getPromptTemplate());
		existing.setDecisionThreshold(input.getDecisionThreshold());
		existing.setMaxRetries(input.getMaxRetries());
		existing.setFailureStrategy(input.getFailureStrategy());
		existing.setImageMode(input.getImageMode());
		configMapper.updateById(existing);
		return existing;
	}

	private void applyConfigDefaults(AlgorithmLlmReviewConfig config) {
		config.setEnabled(Boolean.TRUE.equals(config.getEnabled()));
		resolveAlgorithmPrompt(config);
		config.setPromptTemplate(StringUtils.defaultIfBlank(config.getPromptTemplate(), DEFAULT_PROMPT));
		if (config.getPromptTemplate().length() > 8000) throw new ServiceException("复核提示词不能超过 8000 字");
		config.setDecisionThreshold(config.getDecisionThreshold() == null
			? new BigDecimal("0.8000") : config.getDecisionThreshold());
		config.setMaxRetries(clamp(config.getMaxRetries(), 0, 5, 2));
		config.setFailureStrategy(StringUtils.defaultIfBlank(config.getFailureStrategy(), "MANUAL_REVIEW"));
		config.setImageMode(StringUtils.defaultIfBlank(config.getImageMode(), "FULL_AND_CROP"));
	}

	private void validateExternalName(String name) {
		if (StringUtils.equalsAnyIgnoreCase(name, LlmSystemProviderService.SYSTEM_PROVIDER_NAME, LlmSystemProviderService.VISION_NAME)) {
			throw new ServiceException("内置大模型名称不可用，请使用其他名称");
		}
	}

	private void validateProvider(LlmProvider provider) {
		if (provider == null || StringUtils.isAnyBlank(provider.getName(), provider.getBaseUrl(), provider.getModelName())) {
			throw new ServiceException("名称、API 地址和模型名称不能为空");
		}
		if (!StringUtils.startsWithAny(provider.getBaseUrl(), "http://", "https://")) {
			throw new ServiceException("API 地址必须以 http:// 或 https:// 开头");
		}
		provider.setModelName(provider.getModelName().trim());
		if (JevDecisionClient.supports(provider)) provider.setBaseUrl(JevDecisionClient.apiBase(provider.getBaseUrl()));
		provider.setTimeoutSeconds(clamp(provider.getTimeoutSeconds(), 5, 600, 120));
		provider.setEnabled(provider.getEnabled() == null || provider.getEnabled());
	}

	private void validateAlgorithmConfig(AlgorithmLlmReviewConfig config) {
		if (config.getDecisionThreshold().compareTo(BigDecimal.ZERO) < 0
			|| config.getDecisionThreshold().compareTo(BigDecimal.ONE) > 0) {
			throw new ServiceException("自动判定阈值必须在 0 到 1 之间");
		}
		if (!"FULL".equals(config.getImageMode()) && !"CROP".equals(config.getImageMode())
			&& !"FULL_AND_CROP".equals(config.getImageMode())) {
			throw new ServiceException("图片模式不合法");
		}
		if (!"MANUAL_REVIEW".equals(config.getFailureStrategy())) {
			throw new ServiceException("当前仅支持失败后转人工复核");
		}
		if (Boolean.TRUE.equals(config.getEnabled())) {
			if (config.getProviderId() == null || StringUtils.isBlank(config.getPromptTemplate())) {
				throw new ServiceException("开启复核时必须选择大模型并填写提示词");
			}
			requireVisual(config.getProviderId());
		}
	}

	public Map<String, ReviewScopeRule.Parameters> deviceDefaults() {
		Map<String, ReviewScopeRule.Parameters> result = new LinkedHashMap<>();
		// Do not expose prompts, endpoints or credentials through the device menu.
		for (AlgorithmLlmReviewConfig config : configMapper.selectList(new LambdaQueryWrapper<AlgorithmLlmReviewConfig>()
				.select(AlgorithmLlmReviewConfig::getAlgorithmId, AlgorithmLlmReviewConfig::getDecisionThreshold,
					AlgorithmLlmReviewConfig::getMaxRetries)
				.eq(AlgorithmLlmReviewConfig::getEnabled,true)
				.and(q -> q.ne(AlgorithmLlmReviewConfig::getDecisionThreshold, new BigDecimal("0.8"))
					.or().ne(AlgorithmLlmReviewConfig::getMaxRetries, 2)))) {
			result.put(String.valueOf(config.getAlgorithmId()), new ReviewScopeRule.Parameters(config.getDecisionThreshold(), config.getMaxRetries()));
		}
		return result;
	}

	public LlmProvider requireVisual(Long id) {
		LlmProvider provider = requireAvailable(id);
		ensureVisual(provider);
		return provider;
	}

	public void ensureVisual(LlmProvider provider) {
		if (!VisionCapabilities.supported(VisionCapabilities.mode(provider))) {
			if (visual != null) visual.inspect(provider);
			throw new ServiceException("请先选择支持视频或连续画面的模型");
		}
	}

	public LlmProvider requireAvailable(Long id) {
		LlmProvider provider = getProvider(id);
		if (!Boolean.TRUE.equals(provider.getEnabled())) throw new ServiceException("选择的大模型已禁用");
		if (provider.isVisionProvider() && !provider.getApiKeyConfigured()) throw new ServiceException("内置视觉服务未配置，请联系管理员");
		if (systemProviderService.isSystemProvider(provider) && !systemProviderService.isAuthorized(provider))
			throw new ServiceException("请在大模型管理中授权 OortCloud 后再使用");
		if (StringUtils.isBlank(provider.getApiKeyCiphertext())) throw new ServiceException("选择的大模型 API Key 未配置");
		return provider;
	}

	/** Review operators may choose a provider without receiving relay endpoints or account details. */
	public List<Map<String, Object>> reviewOptions() {
		List<Map<String, Object>> options = new java.util.ArrayList<>();
		for (LlmProvider p : listProviders()) {
			Map<String, Object> option = new LinkedHashMap<>();
			option.put("id", p.getId().toString());
			option.put("name", p.getName());
			option.put("modelName", p.getModelName());
			option.put("systemProvider", p.getSystemProvider());
			option.put("visionProvider", p.isVisionProvider());
			String capability = VisionCapabilities.mode(p);
			option.put("mediaCapability", capability);
			option.put("available", VisionCapabilities.supported(capability) && Boolean.TRUE.equals(p.getEnabled()) && Boolean.TRUE.equals(p.getApiKeyConfigured())
				&& !Boolean.FALSE.equals(p.getAuthorized()));
			options.add(option);
		}
		return options;
	}

	private void mask(LlmProvider provider) {
		provider.setApiKey(null);
		provider.setApiKeyConfigured(StringUtils.isNotBlank(provider.getApiKeyCiphertext()));
		provider.setSystemProvider(systemProviderService.isSystemProvider(provider));
		provider.setAuthorized(systemProviderService.isSystemProvider(provider)
			? systemProviderService.isAuthorized(provider) : null);
	}

	private Map<String, Object> authorizationStatus(LlmProvider provider) {
		Map<String, Object> result = new LinkedHashMap<String, Object>();
		result.put("authorized", systemProviderService.isAuthorized(provider));
		result.put("visionConfigured", systemProviderService.visionConfigured());
		result.put("visionAuthorized", systemProviderService.hasGrant(provider) && systemProviderService.visionConfigured());
		result.put("revoked", Boolean.FALSE.equals(provider.getEnabled()));
		result.put("platformUserId", provider.getPlatformUserId());
		result.put("platformUserName", provider.getPlatformUserName());
		result.put("authorizedAt", provider.getAuthorizedAt());
		result.put("apiKeyConfigured", StringUtils.isNotBlank(provider.getApiKeyCiphertext()));
		return result;
	}

	private int clamp(Integer value, int min, int max, int fallback) {
		int number = value == null ? fallback : value;
		return Math.max(min, Math.min(number, max));
	}

    private static boolean sameOrigin(String before, String after) {
        if (StringUtils.equals(before, after)) return true;
        try {
            java.net.URI old = java.net.URI.create(before), next = java.net.URI.create(after);
            return old.getHost() != null && old.getHost().equalsIgnoreCase(next.getHost())
                && old.getScheme().equalsIgnoreCase(next.getScheme()) && old.getPort() == next.getPort()
                && next.getRawUserInfo() == null;
        } catch (RuntimeException invalid) { return false; }
    }
}
