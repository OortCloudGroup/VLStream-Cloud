/* SPDX-License-Identifier: MIT */
package com.ruoyi.vlstream.test.vlstream.service;

import cn.hutool.core.util.IdUtil;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.vlstream.test.vlstream.config.VlsLlmReviewProperties;
import com.ruoyi.vlstream.test.vlstream.mapper.LlmProviderMapper;
import com.ruoyi.vlstream.test.vlstream.pojo.entity.LlmProvider;
import lombok.RequiredArgsConstructor;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.Date;
import java.util.Objects;

/** Owns the tenant-local row that points to the operator-managed OortCloud relay. */
@Service
@RequiredArgsConstructor
public class LlmSystemProviderService {

	public static final String SYSTEM_PROVIDER_NAME = "OortCloud";

	// Snowflake IDs for persisted providers are positive. This virtual provider never stores a key in SQL.
	public static final Long VISION_ID = -1L;
	public static final String VISION_NAME = "OortCloud Vision";

	private final LlmProviderMapper providerMapper;
	private final VlsLlmReviewProperties properties;
	private final LlmApiKeyCipher apiKeyCipher;

	@Transactional(rollbackFor = Exception.class)
	public LlmProvider getOrCreate() {
		LlmProvider provider = providerMapper.selectOne(new LambdaQueryWrapper<LlmProvider>()
			.eq(LlmProvider::getName, SYSTEM_PROVIDER_NAME)
			.last("limit 1"));
		if (provider == null) {
			provider = new LlmProvider();
			provider.setId(IdUtil.getSnowflakeNextId());
			provider.setName(SYSTEM_PROVIDER_NAME);
			provider.setEnabled(true);
			applyRuntimeConfiguration(provider);
			provider.setStatus(1);
			provider.setIsDeleted(0);
			providerMapper.insert(provider);
			return provider;
		}
		if (applyRuntimeConfiguration(provider)) {
			providerMapper.update(null, new LambdaUpdateWrapper<LlmProvider>()
				.eq(LlmProvider::getId, provider.getId())
				.set(LlmProvider::getBaseUrl, provider.getBaseUrl())
				.set(LlmProvider::getTimeoutSeconds, provider.getTimeoutSeconds()));
		}
		return provider;
	}

	@Transactional(rollbackFor = Exception.class)
	public LlmProvider authorize(String platformUserId, String platformUserName, String apiKey) {
		return authorize(platformUserId, platformUserName, apiKey, false);
	}

	@Transactional(rollbackFor = Exception.class)
	public LlmProvider authorize(String platformUserId, String platformUserName, String apiKey, boolean automatic) {
		LlmProvider provider = getOrCreate();
		if (automatic && !Boolean.TRUE.equals(provider.getEnabled())) {
			return provider;
		}
		if (StringUtils.isBlank(platformUserId)) {
			throw new ServiceException("OortCloud 用户标识不能为空");
		}
		String normalizedApiKey = StringUtils.trimToEmpty(apiKey);
		if (normalizedApiKey.isEmpty() && !visionConfigured()) {
			throw new ServiceException("OortCloud 可用令牌不能为空");
		}
		if (!normalizedApiKey.isEmpty() && !StringUtils.startsWith(normalizedApiKey, "sk-")) {
			normalizedApiKey = "sk-" + normalizedApiKey;
		}
		// An identity-only grant must never carry the previous account's paid token across accounts.
		String credential = !normalizedApiKey.isEmpty() ? apiKeyCipher.encrypt(normalizedApiKey)
			: (platformUserId.equals(provider.getPlatformUserId()) && isAuthorized(provider) ? provider.getApiKeyCiphertext() : "");
		LambdaUpdateWrapper<LlmProvider> update = new LambdaUpdateWrapper<LlmProvider>()
			.eq(LlmProvider::getId, provider.getId());
		if (automatic) {
			// A concurrent cancellation must win over an in-flight default authorization.
			update.eq(LlmProvider::getEnabled, true);
		}
		update.set(LlmProvider::getEnabled, true)
			.set(LlmProvider::getPlatformUserId, StringUtils.abbreviate(StringUtils.trim(platformUserId), 128))
			.set(LlmProvider::getPlatformUserName, StringUtils.abbreviate(StringUtils.trimToEmpty(platformUserName), 200))
			.set(LlmProvider::getApiKeyCiphertext, credential)
			.set(LlmProvider::getAuthorizedAt, new Date());
		providerMapper.update(null, update);
		return getOrCreate();
	}

	@Transactional(rollbackFor = Exception.class)
	public LlmProvider revoke() {
		LlmProvider provider = getOrCreate();
		providerMapper.update(null, new LambdaUpdateWrapper<LlmProvider>()
			.eq(LlmProvider::getId, provider.getId()).set(LlmProvider::getEnabled, false)
			.set(LlmProvider::getApiKeyCiphertext, "").set(LlmProvider::getPlatformUserId, null)
			.set(LlmProvider::getPlatformUserName, null).set(LlmProvider::getAuthorizedAt, null));
		return getOrCreate();
	}

	@Transactional(rollbackFor = Exception.class)
	public LlmProvider selectModel(String modelName) {
		if (StringUtils.isBlank(modelName) || modelName.trim().length() > 200) {
			throw new ServiceException("请选择有效的模型");
		}
		LlmProvider provider = getOrCreate();
		providerMapper.update(null, new LambdaUpdateWrapper<LlmProvider>()
			.eq(LlmProvider::getId, provider.getId()).set(LlmProvider::getModelName, modelName.trim()));
		return mask(getOrCreate());
	}

	public LlmProvider requireAuthorized() {
		LlmProvider provider = getOrCreate();
		if (!isAuthorized(provider)) {
			throw new ServiceException("请在大模型管理中授权 OortCloud 后再使用");
		}
		return provider;
	}

	public LlmProvider vision() {
		LlmProvider cloud = getOrCreate();
		LlmProvider provider = new LlmProvider();
		provider.setId(VISION_ID);
		provider.setTenantId(cloud.getTenantId());
		provider.setName(VISION_NAME);
		provider.setVisionProvider(true);
		provider.setSystemProvider(true);
		provider.setModelName(properties.getVisionModelName());
		provider.setBaseUrl(properties.getVisionBaseUrl());
		provider.setTimeoutSeconds(clampTimeout(properties.getTimeoutSeconds()));
		provider.setEnabled(cloud.getEnabled());
		provider.setPlatformUserId(cloud.getPlatformUserId());
		provider.setPlatformUserName(cloud.getPlatformUserName());
		provider.setAuthorizedAt(cloud.getAuthorizedAt());
		String key = visionKey();
		provider.setApiKeyConfigured(StringUtils.isNoneBlank(key, provider.getBaseUrl(), provider.getModelName()));
		if (hasGrant(cloud) && provider.getApiKeyConfigured()) {
			provider.setApiKeyCiphertext(apiKeyCipher.encrypt(key));
		}
		provider.setAuthorized(isAuthorized(provider));
		return provider;
	}

	public boolean visionConfigured() {
		return StringUtils.isNotBlank(visionKey()) && StringUtils.isNoneBlank(properties.getVisionBaseUrl(), properties.getVisionModelName());
	}

	public LlmProvider requireGrant() {
		LlmProvider cloud = getOrCreate();
		if (!hasGrant(cloud) || (!isAuthorized(cloud) && !visionConfigured()))
			throw new ServiceException("请先登录 OortCloud 并授权内置模型", 403);
		return cloud;
	}

	private String visionKey() {
		if (StringUtils.isNotBlank(properties.getVisionApiKey()) || StringUtils.isBlank(properties.getVisionApiKeyFile())) {
			return properties.resolveVisionKey(properties.getVisionApiKey());
		}
		try {
			java.nio.file.Path path = Paths.get(properties.getVisionApiKeyFile());
			if (!Files.isRegularFile(path) || Files.size(path) > 8192) return null;
			return properties.resolveVisionKey(StringUtils.removeStart(new String(Files.readAllBytes(path), StandardCharsets.UTF_8), "\uFEFF"));
		} catch (IOException | java.nio.file.InvalidPathException unavailable) {
			return null;
		}
	}

	public LlmProvider requireVision() {
		LlmProvider provider = vision();
		if (!provider.getApiKeyConfigured()) throw new ServiceException("内置视觉服务未配置，请联系管理员");
		if (!isAuthorized(provider)) throw new ServiceException("请先登录 OortCloud 并授权内置模型");
		return provider;
	}

	public boolean hasGrant(LlmProvider provider) {
		return provider != null && Boolean.TRUE.equals(provider.getEnabled()) && StringUtils.isNotBlank(provider.getPlatformUserId())
			&& provider.getAuthorizedAt() != null;
	}

	public boolean isAuthorized(LlmProvider provider) {
		return hasGrant(provider) && StringUtils.isNotBlank(provider.getApiKeyCiphertext());
	}

	public boolean isSystemProvider(LlmProvider provider) {
		return provider != null && (VISION_ID.equals(provider.getId()) || SYSTEM_PROVIDER_NAME.equals(provider.getName()));
	}

	public LlmProvider mask(LlmProvider provider) {
		provider.setApiKey(null);
		provider.setApiKeyConfigured(StringUtils.isNotBlank(provider.getApiKeyCiphertext()));
		provider.setAuthorized(isAuthorized(provider));
		provider.setSystemProvider(true);
		return provider;
	}

	private boolean applyRuntimeConfiguration(LlmProvider provider) {
		boolean changed = false;
		changed |= assignIfChanged(provider.getBaseUrl(), properties.getBaseUrl(), provider::setBaseUrl);
		if (provider.getId() == null || StringUtils.isBlank(provider.getModelName())) {
			provider.setModelName(properties.getModelName());
		}
		changed |= assignIfChanged(provider.getTimeoutSeconds(), clampTimeout(properties.getTimeoutSeconds()),
			provider::setTimeoutSeconds);
		return changed;
	}

	private <T> boolean assignIfChanged(T current, T desired, java.util.function.Consumer<T> setter) {
		if (Objects.equals(current, desired)) {
			return false;
		}
		setter.accept(desired);
		return true;
	}

	private int clampTimeout(Integer value) {
		int timeout = value == null ? 120 : value;
		return Math.max(5, Math.min(timeout, 600));
	}
}
