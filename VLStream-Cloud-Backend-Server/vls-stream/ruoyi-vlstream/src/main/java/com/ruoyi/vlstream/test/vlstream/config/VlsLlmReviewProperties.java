/*
 * SPDX-License-Identifier: MIT
 */
package com.ruoyi.vlstream.test.vlstream.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/** Runtime controls for optional algorithm-level vision review. */
@Data
@Component
@ConfigurationProperties(prefix = "vlstream.llm-review")
public class VlsLlmReviewProperties {

	/**
	 * Built-in key for local and out-of-the-box deployments. Production can override it
	 * with VLSTREAM_LLM_REVIEW_ENCRYPTION_KEY without exposing this setting to end users.
	 */
	public static final String DEFAULT_ENCRYPTION_KEY = "VLStream-Llm-Key-2026-Default-01";

	private Boolean enabled = Boolean.FALSE;
	private String encryptionKey = DEFAULT_ENCRYPTION_KEY;
	private String baseUrl = "https://workup.oortcloudsmart.com:2443/bus/apaas-newapi/v1/chat/completions";
	private String modelName = "qwen3.6-flash";
	/** Operator-managed OpenAI-compatible vision service. No tenant credentials are sent here. */
	private static final String DEFAULT_VISION_URL = "http://192.168.75.84:8080/v1";
	private static final String DEFAULT_VISION_KEY = "f0731f2e45861801c59301f99029a8d34b7e8a47e8a961eeec32158eb1cfce7e";
	private String visionBaseUrl = DEFAULT_VISION_URL;
	private String visionModelName = "Qwen3-VL-4B-Instruct";
	@lombok.ToString.Exclude
	private String visionApiKey;
	private String visionApiKeyFile;

	private Integer timeoutSeconds = 120;
	private Integer scanIntervalMillis = 3000;
	private Integer batchSize = 10;
	private Long staleLockMillis = 120000L;
	private Long firstRetryMillis = 10000L;
	private Long maxRetryMillis = 60000L;
	private Integer maxImageBytes = 10485760;

	/** Only use the bundled credential for its original endpoint. */
	public String resolveVisionKey(String configured) {
		String key = configured == null ? "" : configured.trim();
		if (key.isEmpty() && (visionApiKeyFile == null || visionApiKeyFile.trim().isEmpty())) {
			key = DEFAULT_VISION_KEY;
		}
		return DEFAULT_VISION_KEY.equals(key) && !DEFAULT_VISION_URL.equals(visionBaseUrl) ? null : key;
	}
}
