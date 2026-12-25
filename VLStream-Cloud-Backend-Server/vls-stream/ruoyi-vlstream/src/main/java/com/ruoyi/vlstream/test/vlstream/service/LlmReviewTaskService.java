/* SPDX-License-Identifier: MIT */
package com.ruoyi.vlstream.test.vlstream.service;

import cn.hutool.core.util.IdUtil;
import cn.hutool.json.JSONObject;
import cn.hutool.json.JSONUtil;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.common.helper.LoginHelper;
import com.ruoyi.common.helper.TenantContextHolder;
import com.ruoyi.vlstream.test.vlstream.config.VlsLlmReviewProperties;
import com.ruoyi.vlstream.test.vlstream.mapper.AlgorithmLlmReviewConfigMapper;
import com.ruoyi.vlstream.test.vlstream.mapper.LlmProviderMapper;
import com.ruoyi.vlstream.test.vlstream.mapper.LlmReviewTaskMapper;
import com.ruoyi.vlstream.test.vlstream.pojo.dto.ActiveSafetyEventReport;
import com.ruoyi.vlstream.test.vlstream.pojo.dto.ActiveSafetyEventReportResult;
import com.ruoyi.vlstream.test.vlstream.pojo.entity.AlgorithmLlmReviewConfig;
import com.ruoyi.vlstream.test.vlstream.pojo.entity.DeviceInfo;
import com.ruoyi.vlstream.test.vlstream.pojo.entity.DeviceMediaUpload;
import com.ruoyi.vlstream.test.vlstream.pojo.entity.LlmProvider;
import com.ruoyi.vlstream.test.vlstream.pojo.entity.LlmReviewTask;
import com.ruoyi.vlstream.test.vlstream.cloudai.CloudAiReviewPublisher;
import com.ruoyi.vlstream.test.vlstream.pojo.entity.EventManagement;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import javax.imageio.ImageIO;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;

/** Creates, processes, lists, and manually resolves LLM review tasks. */
@Slf4j
@Service
@RequiredArgsConstructor
public class LlmReviewTaskService {
	static final String PROVIDER_TEST_PROMPT = "这是视觉大模型连通性测试。请识别这一张图片，只返回JSON："
		+ "{\"decision\":\"confirmed|rejected|uncertain\",\"confidence\":0.0,"
		+ "\"reason\":\"简短说明识别到的画面内容或无法识别的原因\"}";

	private final VlsLlmReviewProperties properties;
	private final AlgorithmLlmReviewConfigMapper configMapper;
	private final LlmProviderMapper providerMapper;
	private final LlmSystemProviderService systemProviderService;
	private final LlmReviewTaskMapper taskMapper;
	private final DeviceMediaUploadService mediaUploadService;
	private final OpenAiVisionClient visionClient;
	private final ActiveSafetyEventReportService activeSafetyEventReportService;
	private final LlmReviewManagementService managementService;
	private final LlmReviewScopes scopes;
	private final CloudAiReviewPublisher cloudPublisher;
	private final VlsEventReportApplicationService reporting;

	/** Review a persisted event without creating another formal event or enabling future reviews. */
	@Transactional(rollbackFor = Exception.class)
	public LlmReviewTask reviewExistingEvent(String eventId) {
		return reviewExistingEvent(eventId, null);
	}

	@Transactional(rollbackFor = Exception.class)
	public LlmReviewTask reviewExistingEvent(String eventId, String expected) {
		ReviewInput input = inspectExistingEvent(eventId);
		if (input.existing != null) return input.existing;
		if (expected != null && !expected.equals(input.fingerprint())) {
			throw new ServiceException("事件类型、图片或视觉复核配置已变化，请重新核对后确认。", 409);
		}
		return insertTask(input.event, input.config, input.provider.getId(), input.algorithmId(), eventId);
	}

	@lombok.RequiredArgsConstructor
	static class ReviewInput {
		final JSONObject event;
		final AlgorithmLlmReviewConfig config;
		final LlmProvider provider;
		final LlmReviewTask existing;

		Long algorithmId() {
			JSONObject payload = event.getJSONObject("mqttPayload");
			return payload == null ? null : parseLong(payload.getStr("algorithmId"));
		}

		String fingerprint() {
			return org.apache.commons.codec.digest.DigestUtils.sha256Hex(JSONUtil.toJsonStr(java.util.Arrays.asList(
				event.getStr("tenantId"), event.getStr("deviceId"), event.getStr("sourceMessageId"),
				event.getStr("deviceEventId"), event.getStr("mediaId"), provider.getId(),
				provider.getModelName(), provider.getBaseUrl(), provider.getApiKeyCiphertext(), renderPrompt(config.getPromptTemplate(), event), config.getDecisionThreshold(),
				config.getMaxRetries(), config.getFailureStrategy(), config.getImageMode())));
		}
	}

	/** Reuse the same tenant, device, attachment and provider checks for a preview and submission. */
	ReviewInput inspectExistingEvent(String eventId) {
		String tenantId = TenantContextHolder.getTenantId();
		if (StringUtils.isAnyBlank(eventId, tenantId)) throw new ServiceException("事件编号或可信租户不能为空");
		JSONObject event = activeSafetyEventReportService.loadReviewSource(eventId, tenantId);
		if (event == null || !tenantId.equals(event.getStr("tenantId"))) throw new ServiceException("事件不存在或无权访问");
        JSONObject payload = event.getJSONObject("mqttPayload");
        if (payload != null && "AUDIO_MONITOR".equals(payload.getStr("source"))) {
            throw new ServiceException("音频事件不支持视觉大模型复核");
        }
        if (!Boolean.TRUE.equals(properties.getEnabled())) throw new ServiceException("当前环境的大模型复核服务未启用");
		if (StringUtils.isAnyBlank(event.getStr("sourceMessageId"), event.getStr("deviceEventId"), event.getStr("deviceId"))) {
			throw new ServiceException("当前事件缺少设备上报信息，无法发起大模型复核");
		}
		LlmReviewTask existing = existingTask(event);
		if (existing != null) return new ReviewInput(event, null, null, existing);
		if (StringUtils.isBlank(reviewType(event))) throw new ServiceException("当前事件缺少上报的事件类型，无法进行视觉复核");
		AlgorithmLlmReviewConfig config = managementService.getEventReviewConfig();
		LlmProvider provider = providerForUse(config.getProviderId(), true);
		List<String> candidates = new ArrayList<String>();
		candidates.add(event.getStr("mediaId"));
		cn.hutool.json.JSONArray media = payload == null ? null : payload.getJSONArray("media");
		if (media != null) {
			for (int index = 0; index < media.size(); index++) candidates.add(attachmentId(media.get(index)));
		}
		DeviceMediaUpload image = null;
		for (String mediaId : candidates) {
			DeviceMediaUpload upload = StringUtils.isBlank(mediaId) ? null : mediaUploadService.getByMediaId(mediaId);
			if (upload != null && tenantId.equals(upload.getTenantId())
				&& event.getStr("deviceId").equals(upload.getDeviceId())
				&& event.getStr("sourceMessageId").equals(upload.getBoundEventMessageId())
				&& "BOUND".equals(upload.getUploadStatus()) && DeviceMediaUploadService.isSupportedImageType(upload.getContentType())) {
				image = upload;
				break;
			}
		}
		if (image == null) throw new ServiceException("当前事件缺少本环境已绑定的抓拍图片，无法进行视觉复核");
		event.set("mediaId", image.getMediaId());
		return new ReviewInput(event, config, provider, null);
	}

	private LlmReviewTask existingTask(JSONObject event) {
		return taskMapper.selectOne(new LambdaQueryWrapper<LlmReviewTask>()
			.eq(LlmReviewTask::getTenantId, event.getStr("tenantId"))
			.eq(LlmReviewTask::getDeviceId, event.getStr("deviceId"))
			.eq(LlmReviewTask::getDeviceEventId, event.getStr("deviceEventId")).last("limit 1"));
	}

	/** Return true when the event was routed into the optional review gate. */
	@Transactional(rollbackFor = Exception.class)
	public boolean enqueueIfRequired(JSONObject envelope, DeviceInfo device, DeviceMediaUpload upload,
									 String eventId, String eventType, String description, Date eventTime) {
		if (!Boolean.TRUE.equals(properties.getEnabled())
			|| !VlsMqttProtocol.STRUCT_EVENT.equals(envelope.getStr("subBizType"))) {
			return false;
		}
		JSONObject mqttPayload = envelope.getJSONObject("payload");
		String rawAlgorithmId = mqttPayload == null ? null : mqttPayload.getStr("algorithmId");
		Long algorithmId = parseLong(rawAlgorithmId);
		AlgorithmLlmReviewConfig config = algorithmId == null ? null : configMapper.selectOne(
			new LambdaQueryWrapper<AlgorithmLlmReviewConfig>()
				.eq(AlgorithmLlmReviewConfig::getAlgorithmId, algorithmId)
				.eq(AlgorithmLlmReviewConfig::getEnabled, true).last("limit 1"));
		if (config == null) {
			if (!scopes.matchesDevice(device)) {
				// A retransmission after a rule is switched off still belongs to its original task.
				return existingTask(new JSONObject().set("tenantId", device.getTenantId())
					.set("deviceId", device.getDeviceId()).set("deviceEventId", eventId)) != null;
			}
			config = managementService.getEventReviewConfig();
		}
		if (upload == null) {
			throw new ServiceException("当前事件要求图片复核，但媒体属于其他环境，无法在本机读取");
		}
		if (DeviceMediaUploadService.isVideoType(upload.getContentType())) {
			throw new ServiceException("当前事件要求图片复核，请同时上报抓拍图片和视频");
		}
		if (!DeviceMediaUploadService.isSupportedImageType(upload.getContentType())) throw new ServiceException("抓拍图片类型不受支持，请上传 JPEG、PNG 或 WebP");
		if (config.getProviderId() == null) throw new ServiceException("当前事件已开启复核，请先配置视觉大模型");

		JSONObject event = new JSONObject();
		event.set("sourceMessageId", envelope.getStr("messageId"));
		event.set("deviceEventId", eventId);
		event.set("deviceId", device.getDeviceId());
		event.set("deviceName", device.getDeviceName());
		event.set("deviceTag", device.getTag());
		event.set("eventType", eventType);
		event.set("description", description);
		event.set("eventTime", eventTime.getTime());
		event.set("mediaId", upload.getMediaId());
		event.set("address", device.getAddress());
		event.set("longitude", device.getLongitude());
		event.set("latitude", device.getLatitude());
		event.set("mqttPayload", mqttPayload);
		event.set("tenantId", device.getTenantId());
		insertTask(event, config, config.getProviderId(), algorithmId, null);
		return true;
	}

	public boolean enqueueSceneIfRequired(String sceneId, EventManagement report, DeviceInfo device, String originalImage,
										  String confidence) {
		if (!Boolean.TRUE.equals(properties.getEnabled()) || !scopes.enabled(device.getTenantId(), "SCENE:" + sceneId)) return false;
		AlgorithmLlmReviewConfig config = managementService.getEventReviewConfig();
		JSONObject event = new JSONObject()
			.set("sceneReview", true).set("sceneId", sceneId).set("tenantId", device.getTenantId())
			.set("sourceMessageId", report.getMqttMessageId()).set("deviceEventId", report.getDeviceEventId())
			.set("deviceId", device.getDeviceId()).set("deviceName", device.getDeviceName()).set("address", device.getAddress())
			.set("eventType", report.getEventType()).set("description", report.getEventDesc())
			.set("eventTime", report.getReportTime().getTime()).set("mediaId", originalImage)
			.set("cloudEventData", report.getEventData())
			.set("mqttPayload", new JSONObject().set("type", report.getEventType()).set("worth", confidence));
		LlmReviewTask created = insertTask(event, config, config.getProviderId(), null, null);
		if (!report.getMqttMessageId().equals(created.getSourceMessageId())
				|| !sceneId.equals(safeJson(created.getEventPayloadJson()).getStr("sceneId"))) {
			throw new ServiceException("云端告警标识已被其他复核任务占用");
		}
		return true;
	}

	private LlmReviewTask insertTask(JSONObject event, AlgorithmLlmReviewConfig config,
			Long providerId, Long algorithmId, String formalEventId) {
		JSONObject snapshot = new JSONObject();
		snapshot.set("promptTemplate", config.getPromptTemplate());
		snapshot.set("reviewPrompt", renderPrompt(config.getPromptTemplate(), event));
		snapshot.set("decisionThreshold", config.getDecisionThreshold());
		snapshot.set("maxRetries", config.getMaxRetries());
		snapshot.set("failureStrategy", config.getFailureStrategy());
		snapshot.set("imageMode", config.getImageMode());

		Date now = new Date();
		LlmReviewTask task = new LlmReviewTask();
		task.setId(IdUtil.getSnowflakeNextId());
		task.setTenantId(event.getStr("tenantId"));
		task.setEventSink(reporting.eventSink());
		task.setSourceMessageId(event.getStr("sourceMessageId"));
		task.setDeviceEventId(event.getStr("deviceEventId"));
		task.setDeviceId(event.getStr("deviceId"));
		task.setAlgorithmId(algorithmId);
		task.setProviderId(providerId);
		task.setMediaId(event.getStr("mediaId"));
		task.setFormalEventId(formalEventId);
		task.setEventPayloadJson(event.toString());
		task.setConfigSnapshotJson(snapshot.toString());
		task.setReviewStatus("PENDING");
		task.setAttemptCount(0);
		task.setNextRetryTime(now);
		task.setCreateTime(now);
		task.setUpdateTime(now);
		if (taskMapper.insertIgnore(task) == 1) return task;
		LlmReviewTask existing = taskMapper.findExistingForUpdate(event.getStr("tenantId"),
			event.getStr("deviceId"), event.getStr("deviceEventId"));
		if (existing == null) throw new ServiceException("复核任务创建失败，请重试");
		return existing;
	}

	public IPage<LlmReviewTask> page(int current, int size, String status, Long algorithmId) {
		String tenant = TenantContextHolder.getTenantId();
		if (StringUtils.isBlank(tenant)) throw new ServiceException("缺少可信租户上下文", 403);
		return taskMapper.selectPage(new Page<LlmReviewTask>(Math.max(1, current), Math.max(1, Math.min(size, 100))),
			new LambdaQueryWrapper<LlmReviewTask>()
				.eq(LlmReviewTask::getTenantId, tenant)
				.eq(StringUtils.isNotBlank(status), LlmReviewTask::getReviewStatus, status)
				.eq(algorithmId != null, LlmReviewTask::getAlgorithmId, algorithmId)
				.orderByDesc(LlmReviewTask::getCreateTime));
	}

	public LlmReviewTask detail(Long id) {
		LlmReviewTask task = taskMapper.selectById(id);
		if (task == null) {
			throw new ServiceException("复核任务不存在");
		}
		return task;
	}

	public OpenAiVisionClient.VisionDecision testProvider(Long providerId, String prompt, byte[] image) {
		LlmProvider provider = providerForUse(providerId, true);
		List<byte[]> images = new ArrayList<byte[]>();
		images.add(image);
		return visionClient.test(provider, StringUtils.defaultIfBlank(prompt,
			PROVIDER_TEST_PROMPT), images);
	}

	public void processClaimed(LlmReviewTask task, String workerId) {
		int attempt = defaultInt(task.getAttemptCount(), 0) + 1;
		Date now = new Date();
		try {
			JSONObject event = JSONUtil.parseObj(task.getEventPayloadJson());
			if (StringUtils.isBlank(reviewType(event))) {
				finish(task, workerId, "MANUAL_REVIEW", attempt, now, null, null, null, null,
					"缺少上报的事件类型，请人工核实", task.getFormalEventId(), now);
				return;
			}
			LlmProvider provider = providerForUse(task.getProviderId(), true);
			JSONObject config = JSONUtil.parseObj(task.getConfigSnapshotJson());
			byte[] fullImage = mediaUploadService.readBoundImage(task.getMediaId(), task.getTenantId(), task.getDeviceId(), task.getSourceMessageId(),
				defaultInt(properties.getMaxImageBytes(), 10485760));
			List<byte[]> images = selectImages(fullImage, event.getJSONObject("mqttPayload"),
				config.getStr("imageMode"));
			String prompt = config.getStr("reviewPrompt");
			if (StringUtils.isBlank(prompt)) prompt = renderPrompt(config.getStr("promptTemplate"), event);
			OpenAiVisionClient.VisionDecision decision = visionClient.review(provider, prompt, images);
			BigDecimal threshold = config.getBigDecimal("decisionThreshold", new BigDecimal("0.8000"));
			String status = terminalStatus(decision, threshold);
			String formalEventId = task.getFormalEventId();
			if ("CONFIRMED".equals(status) && StringUtils.isBlank(formalEventId)) {
				if (event.getBool("sceneReview", false)) {
					cloudPublisher.finishConfirmed(task, event, workerId, attempt, decision, now);
					return;
				}
				formalEventId = persistFormalEvent(task).getActiveSafetyEventId();
			}
			finish(task, workerId, status, attempt, now, decision.getDecision(), decision.getConfidence(),
				decision.getReason(), decision.getRawResponse(), null, formalEventId, now);
		} catch (Exception exception) {
			JSONObject config = safeJson(task.getConfigSnapshotJson());
			int maxRetries = config.getInt("maxRetries", 2);
			String status = attempt <= maxRetries ? "RETRY"
				: StringUtils.defaultIfBlank(config.getStr("failureStrategy"), "MANUAL_REVIEW");
			Date retryAt = new Date(now.getTime() + retryDelay(attempt));
			finish(task, workerId, status, attempt, retryAt, null, null, null, null,
				StringUtils.abbreviate(exception.getMessage(), 2000), task.getFormalEventId(), now);
			log.warn("大模型事件复核失败: taskId={}, tenantId={}, attempt={}, status={}, reason={}",
				task.getId(), task.getTenantId(), attempt, status, exception.getMessage());
		}
	}

	@Transactional(rollbackFor = Exception.class)
	public LlmReviewTask manualDecisionIfUnchanged(Long id, String expectedStatus, String decision) {
		String tenant = TenantContextHolder.getTenantId();
		if (StringUtils.isBlank(tenant)) throw new ServiceException("缺少可信租户");
		LlmReviewTask task = taskMapper.selectOne(new LambdaQueryWrapper<LlmReviewTask>()
			.eq(LlmReviewTask::getId, id).eq(LlmReviewTask::getTenantId, tenant).last("FOR UPDATE"));
		if (task == null || !StringUtils.equals(expectedStatus, task.getReviewStatus()))
			throw new ServiceException("复核任务状态已经变化，请重新核对后办理", 409);
		return manualDecision(id, decision);
	}

	@Transactional(rollbackFor = Exception.class)
	public LlmReviewTask manualDecision(Long id, String decision) {
		LlmReviewTask task = detail(id);
		if (task.getEventSink() != null && !task.getEventSink().equals(reporting.eventSink())) {
			throw new ServiceException("请在接收告警的运行模式下处理复核");
		}
		if (safeJson(task.getEventPayloadJson()).getBool("sceneReview", false)) {
			task = taskMapper.findExistingForUpdate(task.getTenantId(), task.getDeviceId(), task.getDeviceEventId());
		}
		String normalized = StringUtils.upperCase(StringUtils.trimToEmpty(decision));
		if (!"CONFIRMED".equals(normalized) && !"REJECTED".equals(normalized)) {
			throw new ServiceException("人工复核只能选择 CONFIRMED 或 REJECTED");
		}
		String formalEventId = task.getFormalEventId();
		if ("CONFIRMED".equals(normalized) && StringUtils.isBlank(formalEventId)) {
			formalEventId = persistFormalEvent(task).getActiveSafetyEventId();
		}
		task.setReviewStatus(normalized);
		task.setDecision(normalized);
		task.setReason("人工复核：" + ("CONFIRMED".equals(normalized) ? "确认事件" : "确认误报"));
		task.setFormalEventId(formalEventId);
		task.setReviewedBy(currentUserId());
		task.setReviewedAt(new Date());
		task.setLockedBy(null);
		task.setLockedAt(null);
		task.setUpdateTime(new Date());
		taskMapper.updateById(task);
		return task;
	}

	private ActiveSafetyEventReportResult persistFormalEvent(LlmReviewTask task) {
		JSONObject event = JSONUtil.parseObj(task.getEventPayloadJson());
		if (event.getBool("sceneReview", false)) {
			return ActiveSafetyEventReportResult.builder().activeSafetyEventId(cloudPublisher.confirm(task, event)).build();
		}
		return activeSafetyEventReportService.report(ActiveSafetyEventReport.builder()
			.sourceMessageId(event.getStr("sourceMessageId"))
			.deviceEventId(event.getStr("deviceEventId"))
			.deviceId(event.getStr("deviceId"))
			.deviceName(event.getStr("deviceName"))
			.deviceTag(event.getStr("deviceTag"))
			.eventType(event.getStr("eventType"))
			.description(event.getStr("description"))
			.eventTime(new Date(event.getLong("eventTime")))
			.mediaId(event.getStr("mediaId"))
			.imageMediaIds(boundMediaIds(event.getJSONObject("mqttPayload"), false, task))
			.videoMediaIds(boundMediaIds(event.getJSONObject("mqttPayload"), true, task))
			.address(event.getStr("address"))
			.longitude(event.getBigDecimal("longitude"))
			.latitude(event.getBigDecimal("latitude"))
			.build());
	}

	private String attachmentId(Object entry) {
		if (!(entry instanceof JSONObject)) return null;
		Object id = ((JSONObject) entry).get("mediaId");
		return id instanceof String && StringUtils.isNotBlank((String) id) ? (String) id : null;
	}

	private List<String> boundMediaIds(JSONObject payload, boolean video, LlmReviewTask task) {
		List<String> ids = new ArrayList<String>();
		cn.hutool.json.JSONArray media = payload == null ? null : payload.getJSONArray("media");
		if (media == null || media.isEmpty()) {
			if (!video) ids.add(task.getMediaId());
			return ids;
		}
		for (int index = 0; index < media.size(); index++) {
			String mediaId = attachmentId(media.get(index));
			DeviceMediaUpload item = mediaId == null ? null : mediaUploadService.getByMediaId(mediaId);
			if (item == null || !task.getTenantId().equals(item.getTenantId()) || !"BOUND".equals(item.getUploadStatus())
				|| !task.getDeviceId().equals(item.getDeviceId())
				|| !task.getSourceMessageId().equals(item.getBoundEventMessageId())) {
				throw new ServiceException("复核事件媒体关联无效");
			}
			if (video ? DeviceMediaUploadService.isVideoType(item.getContentType()) : DeviceMediaUploadService.isSupportedImageType(item.getContentType())) ids.add(item.getMediaId());
		}
		return ids;
	}

	private List<byte[]> selectImages(byte[] full, JSONObject payload, String mode) throws Exception {
		List<byte[]> images = new ArrayList<byte[]>();
		if (!"CROP".equals(mode)) {
			images.add(full);
		}
		if (!"FULL".equals(mode)) {
			byte[] crop = crop(full, payload);
			if (crop != null) {
				images.add(crop);
			} else if (images.isEmpty()) {
				images.add(full);
			}
		}
		return images;
	}

	private byte[] crop(byte[] image, JSONObject payload) throws Exception {
		if (payload == null || !payload.containsKey("left") || !payload.containsKey("top")
			|| !payload.containsKey("right") || !payload.containsKey("bottom")) {
			return null;
		}
		BufferedImage source = ImageIO.read(new ByteArrayInputStream(image));
		if (source == null) {
			return null;
		}
		int left = Math.max(0, payload.getInt("left", 0));
		int top = Math.max(0, payload.getInt("top", 0));
		int right = Math.min(source.getWidth(), payload.getInt("right", source.getWidth()));
		int bottom = Math.min(source.getHeight(), payload.getInt("bottom", source.getHeight()));
		if (right <= left || bottom <= top) {
			return null;
		}
		BufferedImage rgb = new BufferedImage(right - left, bottom - top, BufferedImage.TYPE_INT_RGB);
		Graphics2D graphics = rgb.createGraphics();
		try {
			graphics.drawImage(source.getSubimage(left, top, right - left, bottom - top), 0, 0, null);
		} finally {
			graphics.dispose();
		}
		try (ByteArrayOutputStream output = new ByteArrayOutputStream()) {
			ImageIO.write(rgb, "jpg", output);
			return output.toByteArray();
		}
	}

	private static String reviewType(JSONObject event) {
		JSONObject payload = event.getJSONObject("mqttPayload");
		return StringUtils.firstNonBlank(
			eventLabel(payload == null ? null : payload.getStr("eventType")),
			eventLabel(event.getStr("eventType")),
			eventLabel(payload == null ? null : payload.getStr("type")));
	}

	private static String eventLabel(String type) {
		String label = StringUtils.removeStartIgnoreCase(StringUtils.trimToEmpty(type), "struct:");
		label = StringUtils.removeEndIgnoreCase(label, "_detected").trim();
		return "unknown".equalsIgnoreCase(label) ? "" : label;
	}

	private static String renderPrompt(String customTemplate, JSONObject event) {
		JSONObject payload = event.getJSONObject("mqttPayload");
		String template = LlmReviewManagementService.DEFAULT_PROMPT;
		if (StringUtils.isNotBlank(customTemplate) && !template.equals(customTemplate)) {
			template += "\n仅用于补充同一上报事件的观察要点：\n" + customTemplate;
		}
		return template
			.replace("{{objectType}}", payload == null ? "" : StringUtils.defaultString(payload.getStr("type")))
			.replace("{{yoloConfidence}}", payload == null ? "" : StringUtils.defaultString(payload.getStr("worth")))
			.replace("{{deviceName}}", StringUtils.defaultString(event.getStr("deviceName")))
			.replace("{{eventType}}", StringUtils.defaultString(reviewType(event)));
	}

	private String terminalStatus(OpenAiVisionClient.VisionDecision decision, BigDecimal threshold) {
		if (decision.getConfidence().compareTo(threshold) < 0 || "UNCERTAIN".equals(decision.getDecision())) {
			return "MANUAL_REVIEW";
		}
		return "CONFIRMED".equals(decision.getDecision()) ? "CONFIRMED" : "REJECTED";
	}

	private void finish(LlmReviewTask task, String workerId, String status, int attempt, Date nextRetry,
						String decision, BigDecimal confidence, String reason, String rawResponse,
						String error, String formalEventId, Date now) {
		if (taskMapper.finishAttempt(task.getId(), task.getTenantId(), workerId, status, attempt,
			nextRetry, decision, confidence, reason, rawResponse, error, formalEventId, now) != 1) {
			throw new ServiceException("复核任务状态已被其他工作节点更新");
		}
	}

	private long retryDelay(int attempt) {
		long first = properties.getFirstRetryMillis() == null ? 10000L : properties.getFirstRetryMillis();
		long max = properties.getMaxRetryMillis() == null ? 60000L : properties.getMaxRetryMillis();
		return Math.min(max, first * (1L << Math.max(0, Math.min(attempt - 1, 10))));
	}

	private JSONObject safeJson(String value) {
		try {
			return JSONUtil.parseObj(value);
		} catch (Exception ignored) {
			return new JSONObject();
		}
	}

	private static Long parseLong(String value) {
		try {
			return StringUtils.isBlank(value) ? null : Long.valueOf(value);
		} catch (NumberFormatException ignored) {
			return null;
		}
	}

	private LlmProvider providerForUse(Long providerId, boolean failWhenUnavailable) {
		LlmProvider provider = providerId == null ? null : providerMapper.selectById(providerId);
		String reason = null;
		if (provider == null) {
			reason = "大模型配置不存在";
		} else if (!Boolean.TRUE.equals(provider.getEnabled())) {
			reason = "大模型配置已禁用";
		} else if (StringUtils.isBlank(provider.getApiKeyCiphertext())) {
			reason = "大模型 API Key 未配置";
		} else if (systemProviderService.isSystemProvider(provider)
			&& !systemProviderService.isAuthorized(provider)) {
			reason = "请先点击页面顶部“登录 OortCloud”完成授权";
		}
		if (reason != null && failWhenUnavailable) {
			throw new ServiceException(reason);
		}
		return reason == null ? provider : null;
	}

	private int defaultInt(Integer value, int fallback) {
		return value == null ? fallback : value;
	}

	private String currentUserId() {
		try {
			return LoginHelper.getUserId();
		} catch (Exception ignored) {
			return "system";
		}
	}
}
