/* SPDX-License-Identifier: MIT */
package com.ruoyi.vlstream.test.vlstream.service;

import cn.hutool.json.JSONArray;
import cn.hutool.json.JSONObject;
import cn.hutool.json.JSONUtil;
import com.fasterxml.jackson.core.JsonFactory;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonToken;
import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.vlstream.test.vlstream.pojo.entity.LlmProvider;
import com.ruoyi.vlstream.test.vlstream.data.SampleMediaInspector;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Service;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.net.HttpURLConnection;
import java.net.SocketTimeoutException;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;
import org.apache.commons.io.input.BoundedInputStream;

/** Minimal OpenAI-compatible multimodal chat client. */
@Service
@RequiredArgsConstructor
@lombok.extern.slf4j.Slf4j
public class OpenAiVisionClient {

	public static final int MAX_TEST_VIDEO_BYTES = 8 * 1024 * 1024;
	public static final int MAX_CONDITION_LENGTH = 2000;
	public static final int MAX_ANNOTATION_IMAGE_BYTES = 8 * 1024 * 1024;
	private static final int MAX_ANNOTATION_RESPONSE_BYTES = 2 * 1024 * 1024;
	private static final int MAX_ANNOTATION_CONTENT_CHARS = 1024 * 1024;
	// SSE envelopes and reasoning deltas are much larger than the resulting HTML.
	private static final int MAX_SCENE_STREAM_BYTES = 24 * 1024 * 1024;
	private static final int GLM_SCENE_TOKENS = 32768;
	private static final int SCENE_TOKENS = 16384;
	private static final int SAFE_SCENE_TOKENS = 8192;
	private static final JsonFactory ANNOTATION_JSON = new JsonFactory().enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION);
	private static final String OORTCLOUD_MODELS_BASE = "https://workup.oortcloudsmart.com:2443/bus/apaas-newapi/v1";

	private final LlmApiKeyCipher apiKeyCipher;

	/** Read the provider's actual model catalogue without exposing its stored key. */
	public List<String> listModels(LlmProvider provider) {
		return listModels(provider, false, false);
	}

	public List<String> listAnnotationModels(LlmProvider provider) {
		return listModels(provider, true, false);
	}

	List<String> listSceneModels(LlmProvider provider) {
		return listModels(provider, false, true);
	}

	private List<String> listModels(LlmProvider provider, boolean annotation, boolean scene) {
		return listModels(provider, annotation, scene, null);
	}

	private List<String> listModels(LlmProvider provider, boolean annotation, boolean scene, List<JSONObject> matched) {
		if (provider == null || !Boolean.TRUE.equals(provider.getEnabled())) {
			throw new ServiceException("大模型配置不存在或已禁用");
		}
		// A fixed deployment has one trusted model. llama-server's catalogue can expose only a GGUF filename.
		if (provider.isVisionProvider()) {
			if (!Boolean.TRUE.equals(provider.getAuthorized())) throw new ServiceException("内置视觉模型未授权");
			return Collections.singletonList(provider.getModelName());
		}
		HttpURLConnection connection = null;
		try {
			String key = resolveApiKey(provider);
			if (StringUtils.isBlank(key)) throw new ServiceException("大模型 API Key 未配置");
			String base = StringUtils.removeEnd(StringUtils.trim(provider.getBaseUrl()), "/");
			base = JevDecisionClient.supports(provider) ? JevDecisionClient.apiBase(base) : StringUtils.removeEnd(base, "/chat/completions");
            if (JevDecisionClient.supports(provider)) {
                if (annotation || scene) return Collections.emptyList();
                // JevModel hosts multiple protocols at System One and documents no OpenAI /models endpoint.
                if ("https://jevmodel.org/v1".equalsIgnoreCase(base))
                    return Collections.singletonList(provider.getModelName());
            }
			connection = (HttpURLConnection) new URL(base + "/models").openConnection();
			connection.setInstanceFollowRedirects(false);
			connection.setConnectTimeout(15000);
			connection.setReadTimeout(15000);
			connection.setRequestProperty("Authorization", "Bearer " + key);
			int status = connection.getResponseCode();
			if (status < 200 || status >= 300) throw new ServiceException("加载模型列表失败，HTTP " + status);
			String response = readModelResponse(connection.getInputStream());
			JSONObject catalogue = JSONUtil.parseObj(response);
			boolean systemOne = catalogue.get("models") instanceof JSONArray && JevDecisionClient.supports(provider);
			JSONArray models = catalogue.getJSONArray(systemOne ? "models" : "data");
			if (models == null) throw new ServiceException("模型列表响应格式不正确");
			Set<String> names = new LinkedHashSet<>();
			for (int i = 0; i < models.size(); i++) {
				JSONObject model = models.getJSONObject(i);
				String name = model.getStr(systemOne ? "name" : "id");
				if (systemOne && !JevDecisionClient.isModel(name) || (annotation || scene) && JevDecisionClient.isModel(name)) continue;
				if (matched != null && StringUtils.equals(name, provider.getModelName())) matched.add(model);
				if (StringUtils.isNotBlank(name) && (!annotation || isAnnotationModel(model, name, base))
					&& (!scene || isTextModel(model))) names.add(name);
			}
			return new ArrayList<>(names);
		} catch (ServiceException exception) {
			throw exception;
		} catch (Exception exception) {
			throw new ServiceException("加载模型列表失败，请检查模型服务连接");
		} finally {
			if (connection != null) connection.disconnect();
		}
	}

	static boolean knownImageModel(LlmProvider provider) {
		String base = StringUtils.removeEnd(StringUtils.removeEnd(StringUtils.trim(provider.getBaseUrl()), "/"), "/chat/completions");
		return isAnnotationModel(new JSONObject(), provider.getModelName(), base);
	}

	// No camera material, no answer in the text. A 200 response from a text-only relay proves nothing.
	String detectMedia(LlmProvider provider) {
		List<JSONObject> matches = new ArrayList<>();
		try { listModels(provider, false, false, matches); }
		catch (ServiceException noCatalogue) { /* Some deployments expose only chat/completions. */ }
		JSONObject entry = matches.isEmpty() ? new JSONObject() : matches.get(0);
		JSONObject arch = entry.get("architecture") instanceof JSONObject ? entry.getJSONObject("architecture") : new JSONObject();
		Object input = entry.get("input_modalities"), nested = arch.get("input_modalities");
		boolean video = allowsModality(input, "video") && allowsModality(nested, "video");
		boolean images = allowsModality(input, "image") && allowsModality(nested, "image");
		if ((!video && !images) || !allowsModality(entry.get("output_modalities"), "text")
				|| !allowsModality(arch.get("output_modalities"), "text")) return "NONE";
		List<byte[]> frames = new ArrayList<>();
		StringBuilder expected = new StringBuilder();
		java.util.Random random = java.util.concurrent.ThreadLocalRandom.current();
		try {
			for (int i = 0; i < 4; i++) {
				int digit;
				do { digit = random.nextInt(10); } while (expected.indexOf(Integer.toString(digit)) >= 0);
				expected.append(digit);
				frames.add(testDigit(digit));
			}
		} catch (IOException failed) { return "RETRY"; }
		String instruction = "Read the four different digits in chronological order. Reply with exactly four digits, no other text.";
		Integer timeout = provider.getTimeoutSeconds();
		try {
			provider.setTimeoutSeconds(Math.min(defaultInt(timeout, 120), 20));
			if (video) {
				try (VisionWindow sample = new VisionWindow()) {
					String body = videoBody(provider, instruction, sample.sample(frames));
					if (expected.toString().equals(complete(provider, body, "视觉能力", null).trim())) return "VIDEO";
				} catch (Exception refused) {
					if (!images) return "RETRY";
					if (Thread.currentThread().isInterrupted()) return "RETRY";
				}
			}
			if (images && expected.toString().equals(post(provider, instruction, frames).trim())) return "FRAMES";
			return "NONE";
		} catch (ServiceException unavailable) { return "RETRY"; }
		finally { provider.setTimeoutSeconds(timeout); }
	}

	static byte[] testDigit(int digit) throws IOException {
		BufferedImage image = new BufferedImage(192, 192, BufferedImage.TYPE_INT_RGB);
		Graphics2D g = image.createGraphics();
		try {
			g.setColor(Color.WHITE); g.fillRect(0, 0, 192, 192);
			g.setColor(Color.BLACK); g.setFont(new java.awt.Font("SansSerif", java.awt.Font.BOLD, 156));
			g.drawString(Integer.toString(digit), 42, 152);
		} finally { g.dispose(); }
		ByteArrayOutputStream bytes = new ByteArrayOutputStream();
		ImageIO.write(image, "jpg", bytes);
		return bytes.toByteArray();
	}

	private static boolean isTextModel(JSONObject model) {
		Object architecture = model.get("architecture");
		JSONObject details = architecture instanceof JSONObject ? (JSONObject)architecture : new JSONObject();
		return allowsModality(model.get("input_modalities"), "text") && allowsModality(model.get("output_modalities"), "text")
			&& allowsModality(details.get("input_modalities"), "text") && allowsModality(details.get("output_modalities"), "text");
	}

	static boolean isAnnotationModel(JSONObject model, String name, String base) {
		Object architecture = model.get("architecture");
		JSONObject metadata = architecture instanceof JSONObject ? (JSONObject) architecture : new JSONObject();
		Object input = model.get("input_modalities");
		Object architectureInput = metadata.get("input_modalities");
		if (!allowsModality(input, "image") || !allowsModality(architectureInput, "image")
			|| !allowsModality(model.get("output_modalities"), "text") || !allowsModality(metadata.get("output_modalities"), "text")) {
			return false;
		}
		// The OortCloud catalogue omits modalities. These exact relay models have accepted image input in VLS.
		return input != null || architectureInput != null || (OORTCLOUD_MODELS_BASE.equalsIgnoreCase(base)
			&& ("glm-5.3-flash".equalsIgnoreCase(name) || "glm-5.4".equalsIgnoreCase(name)
				|| "qwen3.6-flash".equalsIgnoreCase(name)));
	}

	private static boolean allowsModality(Object declared, String required) {
		if (declared == null) return true;
		return declared instanceof JSONArray && ((JSONArray) declared).stream()
			.anyMatch(value -> value instanceof String && required.equalsIgnoreCase((String) value));
	}

	public VisionDecision review(LlmProvider provider, String prompt, List<byte[]> images) {
		if (provider == null || !Boolean.TRUE.equals(provider.getEnabled())) {
			throw new ServiceException("大模型配置不存在或已禁用");
		}
		String response = post(provider, prompt, images);
		return parseDecision(response);
	}

	/** Connectivity tests may use a free-form prompt, while formal reviews stay strict JSON. */
	public VisionDecision test(LlmProvider provider, String prompt, List<byte[]> images) {
		if (provider == null || !Boolean.TRUE.equals(provider.getEnabled())) {
			throw new ServiceException("大模型配置不存在或已禁用");
		}
		return parseTestResponse(post(provider, prompt, images));
	}

	/** Short uploaded clips only. Never forward a user-supplied URL or camera address. */
	public VisionDecision testVideo(LlmProvider provider, String prompt, byte[] video) {
		return parseTestResponse(complete(provider, videoRequest(provider, prompt, video), "短视频测试", null));
	}

	public VisionDecision reviewRecording(LlmProvider provider, String prompt, InputStream input, double center, boolean video) {
		try (VisionWindow window = new VisionWindow()) {
			try {
				window.recorded(input, center);
			} catch (Exception invalid) {
				throw new ServiceException("告警录像读取或解码失败，请检查证据及视频处理环境");
			}
			return video ? reviewVideo(provider, prompt, window.clip()) : review(provider, prompt, window.frames());
		} catch (IOException failure) {
			throw new ServiceException("无法读取复核录像");
		}
	}

	public VisionDecision reviewVideo(LlmProvider provider, String prompt, byte[] video) {
		if (!Boolean.TRUE.equals(provider.getEnabled())) throw new ServiceException("视觉模型已禁用");
		return parseDecision(complete(provider, videoRequest(provider, prompt, video), "短视频分析", null));
	}

	private static final String LIVE_VIDEO = "内置视觉持续检测";

	/** Only the built-in live service has been verified with constrained JSON output. */
	public VisionDecision reviewLiveVideo(LlmProvider provider, String prompt, byte[] video) {
		if (!provider.isVisionProvider()) return reviewVideo(provider, prompt, video);
		if (!Boolean.TRUE.equals(provider.getEnabled())) throw new ServiceException("视觉模型已禁用");
		JSONObject body = JSONUtil.parseObj(videoRequest(provider, prompt, video));
		JSONObject fields = new JSONObject()
			.set("reason", new JSONObject().set("type", "string"))
			.set("decision", new JSONObject().set("type", "string")
				.set("enum", new String[]{"不满足", "满足", "证据不足"}))
			.set("confidence", new JSONObject().set("type", "number").set("minimum", 0).set("maximum", 1));
		JSONObject schema = new JSONObject().set("type", "object").set("properties", fields)
			.set("required", new String[]{"reason", "decision", "confidence"}).set("additionalProperties", false);
		body.set("response_format", new JSONObject().set("type", "json_schema")
			.set("json_schema", new JSONObject().set("name", "vision_decision").set("strict", true).set("schema", schema)));
		String raw;
		try {
			raw = complete(provider, body.toString(), LIVE_VIDEO, null);
		} catch (ServiceException failure) {
			if (Integer.valueOf(504).equals(failure.getCode()))
				throw new LiveVisionFailure("内置视觉服务响应超时", true);
			if (Integer.valueOf(502).equals(failure.getCode()))
				throw new LiveVisionFailure("内置视觉服务通信失败或响应无效", true);
			if (StringUtils.startsWith(failure.getMessage(), LIVE_VIDEO))
				throw new LiveVisionFailure("内置视觉模型未返回完整判断", true);
			throw failure;
		}
		try {
			return parseDecision(raw, true);
		} catch (ServiceException invalid) {
			// Do not expose arbitrary model output, even in background worker logs.
			throw new LiveVisionFailure("内置视觉模型返回的判断格式无效", true);
		}
	}

	public static final class LiveVisionFailure extends RuntimeException {
		public final boolean retryable;

		private LiveVisionFailure(String reason, boolean retryable) {
			super(reason);
			this.retryable = retryable;
		}

		static LiveVisionFailure http(int status) {
			return new LiveVisionFailure("内置视觉服务返回 HTTP " + status,
				status == 408 || status == 429 || status >= 500 || status < 0);
		}
	}

	private String videoRequest(LlmProvider provider, String prompt, byte[] video) {
		if (provider.isVisionProvider() && !Boolean.TRUE.equals(provider.getAuthorized()))
			throw new ServiceException("请先授权内置视觉模型");
		if (!"VIDEO".equals(VisionCapabilities.mode(provider))) throw new ServiceException("该模型不支持短视频");
		return videoBody(provider, prompt, video);
	}

	private String videoBody(LlmProvider provider, String prompt, byte[] video) {
		if (video == null || video.length == 0 || video.length > MAX_TEST_VIDEO_BYTES)
			throw new ServiceException("请上传不超过 8 MiB 的 MP4 视频");
		new SampleMediaInspector().inspect("test.mp4", video);
		JSONObject body = JSONUtil.parseObj(requestBody(provider.getModelName(),
			StringUtils.defaultIfBlank(prompt, "请用中文简要描述视频中的可见内容和变化。"), Collections.emptyList()));
		JSONArray content = body.getJSONArray("messages").getJSONObject(0).getJSONArray("content");
		content.add(new JSONObject().set("type", "video_url").set("video_url",
			new JSONObject().set("url", "data:video/mp4;base64," + Base64.getEncoder().encodeToString(video))));
		return body.toString();
	}

	/** Sends original pixels for dataset geometry and returns the provider's raw text. */
	String annotate(LlmProvider provider, String model, String prompt, byte[] image) {
		if (image == null || image.length == 0 || image.length > MAX_ANNOTATION_IMAGE_BYTES) {
			throw new ServiceException("智能标注图片为空或超过 8 MiB");
		}
		if (StringUtils.isBlank(prompt) || prompt.length() > 32768) {
			throw new ServiceException("智能标注提示词为空或超过处理限制");
		}
		String mimeType = annotationMimeType(image);
		return complete(provider, requestBody(model, prompt, Collections.singletonList(image), mimeType), "智能标注", null);
	}

	String analyzeVideoWindow(LlmProvider provider, String model, String instructions, String input, List<byte[]> frames) {
		JSONObject body = JSONUtil.parseObj(requestBody(model, input, frames, "image/jpeg"));
		body.getJSONArray("messages").add(0, new JSONObject().set("role", "system").set("content", instructions));
		body.set("max_tokens", 2048);
		if (StringUtils.startsWithIgnoreCase(model, "glm-5.")) body.set("reasoning_effort", "low");
		return complete(provider, body.toString(), "视频广场看图", null);
	}

	void generateScene(LlmProvider provider, String model, String instructions, String input, Consumer<String> delta) {
		JSONArray messages = new JSONArray();
		messages.add(new JSONObject().set("role", "system").set("content", instructions));
		messages.add(new JSONObject().set("role", "user").set("content", input));
		JSONObject body = new JSONObject().set("model", model).set("messages", messages)
			.set("stream", true).set("max_tokens", SCENE_TOKENS);
		// GLM-5.3 always reasons. Its total output allowance includes reasoning and visible code.
		if (StringUtils.equalsAnyIgnoreCase(model, "glm-5.3", "glm-5.3-flash", "glm-5.3-flashx")) {
			body.set("max_tokens", GLM_SCENE_TOKENS).set("reasoning_effort", "low");
		} else if (StringUtils.equalsAnyIgnoreCase(model, "glm-4.6", "glm-4.7", "glm-5", "glm-5.1", "glm-5.2")) {
			body.set("max_tokens", GLM_SCENE_TOKENS).set("thinking", new JSONObject().set("type", "disabled"));
		}
		String buffered;
		try {
			buffered = complete(provider, body.toString(), "视图生成", delta);
		} catch (ServiceException rejected) {
			// A rich 3D page needs more room than 8K tokens, but some upstream models cap the request lower.
			// HTTP 400 arrives before any generation, so one smaller retry costs no quota.
			if (!Integer.valueOf(400).equals(rejected.getCode()) || body.getInt("max_tokens") <= SAFE_SCENE_TOKENS) throw rejected;
			body.set("max_tokens", SAFE_SCENE_TOKENS);
			buffered = complete(provider, body.toString(), "视图生成", delta);
		}
		if (buffered != null) delta.accept(buffered);
	}

	String generateAlgorithmDraft(LlmProvider provider, String instructions, String input) {
		if (StringUtils.isBlank(provider.getModelName())) throw new ServiceException("请先在大模型管理中选择模型");
		JSONArray messages = new JSONArray();
		messages.add(new JSONObject().set("role", "system").set("content", instructions));
		messages.add(new JSONObject().set("role", "user").set("content", input));
		JSONObject body = new JSONObject().set("model", provider.getModelName()).set("messages", messages)
			.set("stream", false).set("max_tokens", 8192);
		if (StringUtils.equalsAnyIgnoreCase(provider.getModelName(), "glm-5.3", "glm-5.3-flash", "glm-5.3-flashx")) {
			body.set("reasoning_effort", "low");
		}
		return complete(provider, body.toString(), "算法草稿生成", null);
	}

	private String complete(LlmProvider provider, String payload, String operation, Consumer<String> delta) {
		return complete(provider, payload, operation, delta, false);
	}

	/** Only tool call arguments are consumed. Model-authored answers never become business facts. */
    static final String TOOL_PLAN_LENGTH_LIMIT = "业务问答模型输出达到长度上限，本轮未执行操作。";

	String planBusinessQuery(LlmProvider provider, String instructions, String input, String functionSchema) {
		return planBusinessQuery(provider, instructions, input, functionSchema, false, false);
	}

	String planBusinessQuery(LlmProvider provider, String instructions, String input, String functionSchema,
			boolean extendedPlanning, boolean highEffort) {
		if (StringUtils.isBlank(provider.getModelName())) throw new ServiceException("请先在大模型管理中选择模型");
		JSONArray messages = new JSONArray();
		messages.add(new JSONObject().set("role", "system").set("content", instructions));
		messages.add(new JSONObject().set("role", "user").set("content", input));
		JSONObject body = new JSONObject().set("model", provider.getModelName()).set("messages", messages)
			.set("stream", false).set("max_tokens", extendedPlanning ? 8192 : 2048);
		if (extendedPlanning && highEffort) body.set("reasoning_effort", "high");
		JSONArray tools = new JSONArray();
		tools.add(JSONUtil.parseObj(functionSchema));
		body.set("tools", tools);
		return complete(provider, body.toString(), "业务问答", null, true);
	}

	private final java.util.concurrent.Semaphore visionSlots = new java.util.concurrent.Semaphore(2, true);

	private String complete(LlmProvider provider, String payload, String operation, Consumer<String> delta, boolean toolPlan) {
		if (!provider.isVisionProvider()) return send(provider, payload, operation, delta, toolPlan);
		try {
			if (!visionSlots.tryAcquire(30, java.util.concurrent.TimeUnit.SECONDS)) throw new ServiceException("视觉模型繁忙，请稍后重试");
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			throw new ServiceException("视觉模型请求已取消");
		}
		try { return send(provider, payload, operation, delta, toolPlan); }
		finally { visionSlots.release(); }
	}

	private String send(LlmProvider provider, String payload, String operation, Consumer<String> delta, boolean toolPlan) {
		HttpURLConnection connection = null;
		boolean live = provider.isVisionProvider() && LIVE_VIDEO.equals(operation);
		int status = -1;
		String phase = "建立连接";
		long started = System.nanoTime();
		int timeoutMillis = Math.max(5, Math.min(defaultInt(provider.getTimeoutSeconds(), 120), 600)) * 1000;
		try {
			String apiKey = resolveApiKey(provider);
			if (StringUtils.isBlank(apiKey)) throw new ServiceException("大模型 API Key 未配置");
			if (provider.isVisionProvider()) {
				JSONObject request = JSONUtil.parseObj(payload);
				if (!provider.getModelName().equals(request.getStr("model"))) throw new ServiceException("内置视觉模型不匹配");
				request.set("max_tokens", Math.min(request.getInt("max_tokens", 1024), SAFE_SCENE_TOKENS));
				request.remove("reasoning_effort");
				payload = request.toString();
			}
			byte[] body = payload.getBytes(StandardCharsets.UTF_8);
			connection = (HttpURLConnection) new URL(completionsUrl(provider.getBaseUrl())).openConnection();
			connection.setInstanceFollowRedirects(false);
			// Fail fast on an unreachable internal endpoint. The inference read budget remains independent.
			connection.setConnectTimeout(live ? Math.min(4000, timeoutMillis) : timeoutMillis);
			connection.setReadTimeout(timeoutMillis);
			connection.setRequestMethod("POST");
			connection.setDoOutput(true);
			// Streaming mode keeps HttpURLConnection from replaying a paid POST.
			connection.setFixedLengthStreamingMode(body.length);
			// Clip spacing can straddle the vision server's keep-alive timeout. A streaming POST
			// cannot safely be replayed on a stale socket. Scope this to the built-in service.
			if (provider.isVisionProvider()) connection.setRequestProperty("Connection", "close");
			connection.setRequestProperty("Content-Type", "application/json");
			connection.setRequestProperty("Authorization", "Bearer " + apiKey);
			try (OutputStream output = connection.getOutputStream()) {
				phase = "发送请求";
				output.write(body);
			}
			phase = "等待响应";
			status = connection.getResponseCode();
			if (live && status < 0) throw new java.io.EOFException();
			if (toolPlan) exposeRelayRequestId(connection.getHeaderField("X-Oneapi-Request-Id"));
			if (status < 200 || status >= 300) {
				if (provider.isVisionProvider()) {
					if (LIVE_VIDEO.equals(operation)) throw LiveVisionFailure.http(status);
					String tip = status == 401 ? "请联系管理员检查服务密钥" :
						(status == 413 || status == 400 ? "请缩短输入或减小图片后重新提交" : "请稍后再试");
					throw new ServiceException("内置视觉服务返回 HTTP " + status + "，" + tip, 502);
				}
				if (toolPlan && (status >= 500 || status == 429)) {
					String reason = status == 429 ? "OortCloud 模型请求受限" : "OortCloud 模型服务暂时不可用";
					if (status == 503 && noAvailableModel(connection)) {
						exposeResponseHeader("X-VLS-Assistant-Recovery", "model-settings");
                        throw new ServiceException("OortCloud 暂时无法为当前租户所选模型提供服务，本次未执行新的 VLS 操作。请稍后重试，或在大模型管理中检查可用模型。", status);
                    }
                    throw new ServiceException(reason + "，本次未执行新的 VLS 操作。请稍后重试。", status);
				}
				if (delta != null && status == 429) {
					throw new ServiceException("OortCloud 返回 HTTP 429，请稍后重试或在视频广场切换模型", status);
				}
				String message = operation + "模型接口返回 HTTP " + status;
				if (status >= 500) message += "，上游执行情况未知";
				throw new ServiceException(message, status);
			}
			if (delta != null && StringUtils.containsIgnoreCase(connection.getContentType(), "text/event-stream")) {
				readSceneStream(connection.getInputStream(), delta);
				return null;
			}
			phase = "读取响应";
			String response = readModelResponse(connection.getInputStream());
			phase = "解析响应";
			JSONArray choices = JSONUtil.parseObj(response).getJSONArray("choices");
			if (choices == null || choices.size() != 1) throw new ServiceException(operation + "模型响应缺少单条结果");
			JSONObject choice = choices.getJSONObject(0);
			String finishReason = choice.getStr("finish_reason");
			if (delta != null) {
				checkSceneFinishReason(finishReason);
			} else if ("length".equals(finishReason) || "content_filter".equals(finishReason)) {
				if (toolPlan && "length".equals(finishReason)) throw new ServiceException(TOOL_PLAN_LENGTH_LIMIT, 422);
				throw new ServiceException(operation + ("length".equals(finishReason) ? "模型输出达到长度上限，内容已截断" : "模型输出被过滤"));
			}
			if (toolPlan) {
				JSONObject message = choice.getJSONObject("message");
				if (message == null) throw new ServiceException("业务问答模型响应缺少消息");
				Object calls = message.get("tool_calls");
				if (calls == null && "stop".equals(finishReason)) return "[]";
				if (!(calls instanceof JSONArray)) throw new ServiceException("业务问答模型未返回有效工具调用");
				return calls.toString();
			}
			Object content = choice.getByPath("message.content");
			if (!(content instanceof String) || StringUtils.isBlank((String) content)
				|| ((String) content).length() > MAX_ANNOTATION_CONTENT_CHARS) {
				throw new ServiceException(operation + "模型未返回有效文本或输出超过处理限制");
			}
			return (String) content;
		} catch (ServiceException | LiveVisionFailure | UncheckedIOException | VideoSquareScenePatch.Mismatch exception) {
			// A closed preview connection or an unusable edit cancels upstream work without another response.
			throw exception;
		} catch (SocketTimeoutException exception) {
			if (live) throw liveFailure(phase, status, started, exception, "内置视觉服务" + phase + "超时");
			if (provider.isVisionProvider()) throw new ServiceException("内置视觉服务响应超时", 504);
			if (toolPlan) throw new ServiceException("等待 OortCloud 模型回复超时，本次未执行新的 VLS 操作。请稍后重试。", 504);
			throw new ServiceException(operation + "模型请求超时，上游执行情况未知");
		} catch (Exception exception) {
			if (live) {
				boolean format = exception instanceof com.fasterxml.jackson.core.JsonProcessingException || "解析响应".equals(phase);
				String reason = format ? "内置视觉服务响应格式无效" : exception instanceof IOException
					? "内置视觉服务连接异常（" + phase + "）" : "内置视觉请求处理异常";
				throw liveFailure(phase, status, started, exception, reason);
			}
			if (provider.isVisionProvider()) throw new ServiceException("内置视觉服务通信失败或响应无效", 502);
			if (toolPlan) throw new ServiceException("未能读取 OortCloud 模型回复，本次未执行新的 VLS 操作。请稍后重试。", 502);
			throw new ServiceException(operation + "模型通信失败或返回格式无效，上游执行情况未知");
		} finally {
			if (connection != null) connection.disconnect();
		}
	}

	private static LiveVisionFailure liveFailure(String phase, int status, long started, Exception cause, String reason) {
		// Exception text and response bodies may include camera material, endpoint URLs or secrets.
		log.warn("Built-in vision phase={} status={} elapsedMs={} error={}", phase, status,
			java.util.concurrent.TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started), cause.getClass().getSimpleName());
		return new LiveVisionFailure(reason, true);
	}

	/** Correlate this assistant response with its relay request without retaining prompts or credentials. */
    // Only the relay's structured code is relevant. Never surface its free-text diagnostics.
    private static boolean noAvailableModel(HttpURLConnection connection) {
        try (InputStream in = connection.getErrorStream()) {
            if (in == null) return false;
            byte[] bytes = new byte[2049];
            int length = 0;
            while (length < bytes.length) {
                int count = in.read(bytes, length, bytes.length - length);
                if (count <= 0) break;
                length += count;
            }
            if (length == 0 || length == bytes.length) return false;
            com.fasterxml.jackson.databind.JsonNode body = VlsAssistantQuery.JSON.readTree(bytes, 0, length);
            return body != null && "model_not_found".equals(body.path("error").path("code").asText());
        } catch (Exception ignored) {
            return false;
        }
    }

	static void exposeRelayRequestId(String id) {
		if (id == null || !id.matches("[0-9]{23}[A-Za-z0-9]{16}")) return;
		exposeResponseHeader("X-VLS-Model-Request-Id", id);
	}

	private static void exposeResponseHeader(String name, String value) {
		RequestAttributes attributes = RequestContextHolder.getRequestAttributes();
		if (!(attributes instanceof ServletRequestAttributes)) return;
		javax.servlet.http.HttpServletResponse response = ((ServletRequestAttributes) attributes).getResponse();
		if (response != null && !response.isCommitted()) response.setHeader(name, value);
	}

	private void readSceneStream(InputStream stream, Consumer<String> delta) throws IOException {
		boolean stopped = false;
		try (BufferedReader reader = new BufferedReader(new InputStreamReader(
			new BoundedInputStream(stream, MAX_SCENE_STREAM_BYTES), StandardCharsets.UTF_8))) {
			String line;
			while ((line = reader.readLine()) != null) {
				if (!line.startsWith("data:")) continue;
				String data = line.substring(5).trim();
				if ("[DONE]".equals(data)) return;
				if (data.isEmpty()) continue;
				JsonNodeChunk chunk = new JsonNodeChunk(JSONUtil.parseObj(data));
				if (chunk.text != null) delta.accept(chunk.text);
				if (chunk.stopped) stopped = true;
			}
		}
		if (!stopped) throw new ServiceException("视图生成数据流中断，请重新生成");
	}

	private static void checkSceneFinishReason(String reason) {
		if (StringUtils.isBlank(reason) || "null".equals(reason) || "stop".equals(reason)) return;
		switch (reason) {
			case "length":
				throw new ServiceException("页面尚未生成完整，模型已达到输出长度上限。请分步描述需求或选择支持较长输出的模型", 422);
			case "content_filter":
			case "sensitive":
				throw new ServiceException("模型服务已过滤本次生成内容，请调整描述后重试", 422);
			case "model_context_window_exceeded":
				throw new ServiceException("当前页面与描述超出模型上下文长度，请精简描述或切换到长上下文模型", 422);
			case "network_error":
				throw new ServiceException("模型服务的连接中断，请稍后重试", 502);
			default:
				throw new ServiceException("模型提前结束，未返回完整页面，请重新生成或切换模型", 422);
		}
	}

	private static class JsonNodeChunk {
		private String text;
		private boolean stopped;

		JsonNodeChunk(JSONObject data) {
			JSONArray choices = data.getJSONArray("choices");
			if (data.containsKey("error") || choices == null) throw new ServiceException("视图生成模型未能完成请求");
			if (choices.isEmpty()) return; // optional usage-only chunk
			JSONObject choice = choices.getJSONObject(0);
			String reason = choice.getStr("finish_reason");
			checkSceneFinishReason(reason);
			stopped = "stop".equals(reason);
			Object content = choice.getByPath("delta.content");
			if (content instanceof String) text = (String) content;
		}
	}

	String readModelResponse(InputStream stream) throws IOException {
		try (InputStream input = stream; ByteArrayOutputStream output = new ByteArrayOutputStream()) {
			byte[] buffer = new byte[8192];
			int count;
			while ((count = input.read(buffer)) != -1) {
				if (output.size() + count > MAX_ANNOTATION_RESPONSE_BYTES) {
					throw new ServiceException("模型响应超过处理限制");
				}
				output.write(buffer, 0, count);
			}
			String response = new String(output.toByteArray(), StandardCharsets.UTF_8);
			try (JsonParser parser = ANNOTATION_JSON.createParser(response)) {
				if (parser.nextToken() != JsonToken.START_OBJECT) throw new ServiceException("模型响应格式无效");
				int depth = 1;
				JsonToken token;
				while ((token = parser.nextToken()) != null) {
					if (depth == 0) throw new ServiceException("模型响应格式无效");
					if (token.isStructStart() && ++depth > 64) throw new ServiceException("模型响应的嵌套层级超过限制");
					if (token.isStructEnd()) depth--;
				}
			}
			return response;
		}
	}

	private String annotationMimeType(byte[] image) {
		String detected = imageMimeType(image);
		if (!"image/jpeg".equals(detected)) return detected;
		if (image.length >= 3 && (image[0] & 0xff) == 0xff && (image[1] & 0xff) == 0xd8 && (image[2] & 0xff) == 0xff) {
			return detected;
		}
		throw new ServiceException("智能标注仅支持 JPEG、PNG 或 WebP 图片");
	}

	private String post(LlmProvider provider, String prompt, List<byte[]> images) {
		return complete(provider, requestBody(provider.getModelName(), prompt, images), "视觉复核", null);
	}

	String resolveApiKey(LlmProvider provider) {
		return StringUtils.isBlank(provider.getApiKeyCiphertext())
			? null : apiKeyCipher.decrypt(provider.getApiKeyCiphertext());
	}

	String requestBody(String model, String prompt, List<byte[]> images) {
		return requestBody(model, prompt, images, null);
	}

	private String requestBody(String model, String prompt, List<byte[]> images, String originalImageMimeType) {
		JSONArray content = new JSONArray();
		JSONObject text = new JSONObject();
		text.set("type", "text");
		text.set("text", prompt);
		content.add(text);
		for (byte[] image : images == null ? new ArrayList<byte[]>() : images) {
			EncodedImage encodedImage = originalImageMimeType == null ? encodeImage(image) : new EncodedImage(originalImageMimeType, image);
			JSONObject imageUrl = new JSONObject();
			imageUrl.set("url", "data:" + encodedImage.getMimeType() + ";base64,"
				+ Base64.getEncoder().encodeToString(encodedImage.getBytes()));
			imageUrl.set("detail", originalImageMimeType == null ? "low" : "high");
			JSONObject imageContent = new JSONObject();
			imageContent.set("type", "image_url");
			imageContent.set("image_url", imageUrl);
			content.add(imageContent);
		}
		JSONObject message = new JSONObject();
		message.set("role", "user");
		message.set("content", content);
		JSONObject body = new JSONObject();
		body.set("model", model);
		body.set("temperature", 0);
		body.set("stream", false);
		if (originalImageMimeType != null) body.set("max_tokens", 16384);
		JSONArray messages = new JSONArray();
		messages.add(message);
		body.set("messages", messages);
		return body.toString();
	}

	VisionDecision parseDecision(String raw) {
		return parseDecision(raw, false);
	}

	private VisionDecision parseDecision(String raw, boolean liveCondition) {
		try {
			String json = stripCodeFence(raw);
			JSONObject value = JSONUtil.parseObj(json);
			String decision = StringUtils.lowerCase(value.getStr("decision"));
			// Only the built-in live schema asks about the condition in Chinese.
			// Never infer a verdict from the confidence, free text or a substring of 不满足.
			if (liveCondition) {
				if ("满足".equals(decision)) decision = "confirmed";
				else if ("不满足".equals(decision)) decision = "rejected";
				else if ("证据不足".equals(decision)) decision = "uncertain";
				else throw new ServiceException("内置视觉模型未明确回答告警条件");
			}
			if (!"confirmed".equals(decision) && !"rejected".equals(decision)
				&& !"uncertain".equals(decision)) {
				throw new ServiceException("大模型 decision 必须是 confirmed、rejected 或 uncertain");
			}
			BigDecimal confidence = value.getBigDecimal("confidence");
			if (confidence == null || confidence.compareTo(BigDecimal.ZERO) < 0
				|| confidence.compareTo(BigDecimal.ONE) > 0) {
				throw new ServiceException("大模型 confidence 必须在 0 到 1 之间");
			}
			VisionDecision result = new VisionDecision();
			result.setDecision(decision.toUpperCase());
			result.setConfidence(confidence);
			if (!(value.get("reason") instanceof String) || StringUtils.isBlank(value.getStr("reason")))
				throw new ServiceException("大模型未提供判定依据");
			result.setReason(abbreviate(value.getStr("reason"), 1000));
			result.setRawResponse(abbreviate(raw, 60000));
			return result;
		} catch (ServiceException exception) {
			throw exception;
		} catch (Exception exception) {
			throw new ServiceException("大模型未返回合法 JSON：" + exception.getMessage());
		}
	}

	VisionDecision parseTestResponse(String raw) {
		try {
			return parseDecision(raw);
		} catch (ServiceException ignored) {
			VisionDecision result = new VisionDecision();
			result.setDecision("CONNECTED");
			result.setReason(abbreviate(raw, 1000));
			result.setRawResponse(abbreviate(raw, 60000));
			return result;
		}
	}

	private String completionsUrl(String baseUrl) {
		String value = StringUtils.removeEnd(StringUtils.trim(baseUrl), "/");
		return value.endsWith("/chat/completions") ? value : value + "/chat/completions";
	}

	private String stripCodeFence(String raw) {
		String value = StringUtils.trimToEmpty(raw);
		if (value.startsWith("```")) {
			int firstLine = value.indexOf('\n');
			int lastFence = value.lastIndexOf("```");
			if (firstLine >= 0 && lastFence > firstLine) {
				return value.substring(firstLine + 1, lastFence).trim();
			}
		}
		return value;
	}

	private int defaultInt(Integer value, int fallback) {
		return value == null ? fallback : value;
	}

	private EncodedImage encodeImage(byte[] image) {
		String mimeType = imageMimeType(image);
		if (!"image/png".equals(mimeType)) {
			return new EncodedImage(mimeType, image);
		}
		// Some OpenAI-compatible gateways hang while decoding palette PNGs, so send a normalized RGB image.
		try {
			BufferedImage source = ImageIO.read(new ByteArrayInputStream(image));
			if (source == null) {
				throw new ServiceException("无法解析 PNG 图片");
			}
			BufferedImage rgb = new BufferedImage(source.getWidth(), source.getHeight(),
				BufferedImage.TYPE_INT_RGB);
			Graphics2D graphics = rgb.createGraphics();
			try {
				graphics.setColor(Color.WHITE);
				graphics.fillRect(0, 0, rgb.getWidth(), rgb.getHeight());
				graphics.drawImage(source, 0, 0, null);
			} finally {
				graphics.dispose();
			}
			ByteArrayOutputStream output = new ByteArrayOutputStream();
			if (!ImageIO.write(rgb, "jpg", output)) {
				throw new ServiceException("无法转换 PNG 图片");
			}
			return new EncodedImage("image/jpeg", output.toByteArray());
		} catch (ServiceException exception) {
			throw exception;
		} catch (Exception exception) {
			throw new ServiceException("PNG 图片转换失败：" + exception.getMessage());
		}
	}

	private String imageMimeType(byte[] image) {
		if (image != null && image.length >= 12) {
			if ((image[0] & 0xff) == 0x89 && image[1] == 'P' && image[2] == 'N' && image[3] == 'G') {
				return "image/png";
			}
			if (image[0] == 'R' && image[1] == 'I' && image[2] == 'F' && image[3] == 'F'
				&& image[8] == 'W' && image[9] == 'E' && image[10] == 'B' && image[11] == 'P') {
				return "image/webp";
			}
		}
		return "image/jpeg";
	}

	private static String abbreviate(String value, int max) {
		return StringUtils.abbreviate(StringUtils.defaultString(value), max);
	}

	private static class EncodedImage {
		private final String mimeType;
		private final byte[] bytes;

		EncodedImage(String mimeType, byte[] bytes) {
			this.mimeType = mimeType;
			this.bytes = bytes;
		}

		String getMimeType() {
			return mimeType;
		}

		byte[] getBytes() {
			return bytes;
		}
	}

	@Data
	public static class VisionDecision {
		private String decision;
		private BigDecimal confidence;
		private String reason;
		private String rawResponse;
	}
}
