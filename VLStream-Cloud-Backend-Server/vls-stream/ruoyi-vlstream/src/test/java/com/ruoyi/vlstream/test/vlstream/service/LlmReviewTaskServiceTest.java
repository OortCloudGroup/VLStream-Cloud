/* SPDX-License-Identifier: MIT */
package com.ruoyi.vlstream.test.vlstream.service;

import com.ruoyi.vlstream.test.vlstream.cloudai.CloudAiReviewPublisher;
import com.ruoyi.vlstream.test.vlstream.pojo.entity.EventManagement;
import cn.hutool.json.JSONObject;
import cn.hutool.json.JSONUtil;
import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.common.helper.TenantContextHolder;
import com.ruoyi.vlstream.test.vlstream.config.VlsLlmReviewProperties;
import com.ruoyi.vlstream.test.vlstream.mapper.AlgorithmLlmReviewConfigMapper;
import com.ruoyi.vlstream.test.vlstream.mapper.LlmProviderMapper;
import com.ruoyi.vlstream.test.vlstream.mapper.LlmReviewTaskMapper;
import com.ruoyi.vlstream.test.vlstream.pojo.entity.AlgorithmLlmReviewConfig;
import com.ruoyi.vlstream.test.vlstream.pojo.entity.DeviceInfo;
import com.ruoyi.vlstream.test.vlstream.pojo.entity.DeviceMediaUpload;
import com.ruoyi.vlstream.test.vlstream.pojo.entity.LlmProvider;
import com.ruoyi.vlstream.test.vlstream.pojo.entity.LlmReviewTask;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.math.BigDecimal;
import java.util.Date;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.nullable;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

@Tag("dev")
class LlmReviewTaskServiceTest {

	@AfterEach
	void clearTenant() { TenantContextHolder.clear(); }

	@Test void checkingDoesNotQueueAReviewAndChangedConfigurationRequiresAnotherConfirmation() {
		Fixture f = new Fixture(true);
		f.existingEvent();
		String id = "camera-20261116-4";
		String stamp = f.service.inspectExistingEvent(id).fingerprint();
		verify(f.taskMapper, never()).insertIgnore(any());
		verifyNoInteractions(f.visionClient);
		f.systemProvider.setModelName("another-model");
		assertThrows(ServiceException.class, () -> f.service.reviewExistingEvent(id, stamp));
		verify(f.taskMapper, never()).insertIgnore(any());
		assertEquals("PENDING", f.service.reviewExistingEvent(id, f.service.inspectExistingEvent(id).fingerprint()).getReviewStatus());
	}

	@Test
	void reportedTypeReachesVisionWithoutARegisteredAlgorithm() {
		String[] ids = {null, "firmware-model-A", "987654321"};
		String[] labels = {"未戴安全帽", "人员", "烟雾"};
		for (int i = 0; i < ids.length; i++) {
			Fixture f = new Fixture(true);
			JSONObject event = f.existingEvent();
			JSONObject payload = event.getJSONObject("mqttPayload");
			payload.set("algorithmId", ids[i]);
			payload.set("eventType", labels[i] + "_detected");
			LlmReviewTask task = f.service.reviewExistingEvent("camera-20261116-4");
			assertEquals(i == 2 ? Long.valueOf(ids[i]) : null, task.getAlgorithmId());
			when(f.media.readBoundImage(eq("media-1"), eq("000000"), eq("CAM-1"), eq("message-1"), anyInt()))
				.thenReturn(new byte[]{1});
			OpenAiVisionClient.VisionDecision decision = new OpenAiVisionClient.VisionDecision();
			decision.setDecision("UNCERTAIN"); decision.setConfidence(new BigDecimal("0.4"));
			when(f.visionClient.review(any(), anyString(), anyList())).thenReturn(decision);
			f.stubFinish();
			f.service.processClaimed(task, "worker");
			ArgumentCaptor<String> prompt = ArgumentCaptor.forClass(String.class);
			verify(f.visionClient).review(eq(f.systemProvider), prompt.capture(), anyList());
			assertTrue(prompt.getValue().contains("「" + labels[i] + "」"));
			assertFalse(prompt.getValue().contains("_detected"));
			if (ids[i] != null) assertFalse(prompt.getValue().contains(ids[i]));
			verifyNoInteractions(f.configMapper);
		}
	}

	@Test
	void queuedLegacyPolicyStillUsesReportedTypeAndUnclearReportsGoToManualReview() {
		Fixture f = new Fixture(true);
		JSONObject event = f.existingEvent();
		LlmReviewTask task = f.service.reviewExistingEvent("camera-20261116-4");
		JSONObject config = JSONUtil.parseObj(task.getConfigSnapshotJson());
		config.remove("reviewPrompt");
		config.set("promptTemplate", "检查抓拍清晰度");
		task.setConfigSnapshotJson(config.toString());
		event.set("eventType", "struct:unknown");
		event.getJSONObject("mqttPayload").set("type", "人员_detected");
		task.setEventPayloadJson(event.toString());
		when(f.media.readBoundImage(eq("media-1"), eq("000000"), eq("CAM-1"), eq("message-1"), anyInt()))
			.thenReturn(new byte[]{1});
		OpenAiVisionClient.VisionDecision decision = new OpenAiVisionClient.VisionDecision();
		decision.setDecision("UNCERTAIN"); decision.setConfidence(BigDecimal.ZERO);
		when(f.visionClient.review(any(), anyString(), anyList())).thenReturn(decision);
		f.stubFinish();
		f.service.processClaimed(task, "worker");
		ArgumentCaptor<String> prompt = ArgumentCaptor.forClass(String.class);
		verify(f.visionClient).review(any(), prompt.capture(), anyList());
		assertTrue(prompt.getValue().contains("「人员」"));
		assertTrue(prompt.getValue().contains("检查抓拍清晰度"));

		event.remove("mqttPayload");
		task.setEventPayloadJson(event.toString());
		f.service.processClaimed(task, "worker");
		verifyNoMoreInteractions(f.visionClient);
		verify(f.taskMapper).finishAttempt(eq(task.getId()), eq("000000"), eq("worker"), eq("MANUAL_REVIEW"), eq(1),
			any(), isNull(), isNull(), isNull(),
			isNull(), eq("缺少上报的事件类型，请人工核实"), eq("camera-20261116-4"), any());
	}

	@Test
	void previewTracksEventTypeAndAcceptsLegacyEventsWithNoMqttPayload() {
		Fixture f = new Fixture(true);
		JSONObject event = f.existingEvent();
		event.remove("mqttPayload");
		String id = "camera-20261116-4";
		String before = f.service.inspectExistingEvent(id).fingerprint();
		event.set("eventType", "未戴安全帽_detected");
		assertThrows(ServiceException.class, () -> f.service.reviewExistingEvent(id, before));
		assertEquals("PENDING", f.service.reviewExistingEvent(id, f.service.inspectExistingEvent(id).fingerprint()).getReviewStatus());
		event.set("eventType", "struct:unknown");
		assertTrue(assertThrows(ServiceException.class, () -> f.service.reviewExistingEvent(id)).getMessage().contains("事件类型"));
	}

	@Test
	void submitsExistingEventUsingTenantDefaultsAndBoundImage() {
		Fixture fixture = new Fixture(true);
		fixture.existingEvent();
		LlmReviewTask task = fixture.service.reviewExistingEvent("camera-20261116-4");
		assertEquals("camera-20261116-4", task.getFormalEventId());
		assertEquals("media-1", task.getMediaId());
		assertEquals("PENDING", task.getReviewStatus());
		assertEquals(LlmReviewManagementService.DEFAULT_PROMPT, JSONUtil.parseObj(task.getConfigSnapshotJson()).getStr("promptTemplate"));
		verify(fixture.sink, never()).report(any());
	}

	@Test
    void skipsUnsupportedPrimaryAndUsesBoundSupportedAttachment() {
        Fixture fixture = new Fixture(true);
        JSONObject event = fixture.existingEvent();
        DeviceMediaUpload image = fixture.media.getByMediaId("media-1");
        DeviceMediaUpload primary = fixture.upload();
        primary.setContentType("application/octet-stream"); primary.setTenantId(image.getTenantId());
        primary.setDeviceId(image.getDeviceId()); primary.setBoundEventMessageId(image.getBoundEventMessageId());
        primary.setUploadStatus("BOUND"); primary.setMediaId("unknown");
        when(fixture.media.getByMediaId("unknown")).thenReturn(primary);
        event.set("mediaId", "unknown");
        event.getJSONObject("mqttPayload").set("media", new cn.hutool.json.JSONArray());
        assertThrows(ServiceException.class, () -> fixture.service.reviewExistingEvent("camera-20261116-4"));
        verify(fixture.taskMapper, never()).insertIgnore(any());
        event.getJSONObject("mqttPayload").getJSONArray("media").add("invalid attachment");
        event.getJSONObject("mqttPayload").getJSONArray("media").add(new JSONObject().set("mediaId",42));
        assertThrows(ServiceException.class, () -> fixture.service.reviewExistingEvent("camera-20261116-4"));
        event.getJSONObject("mqttPayload").getJSONArray("media").add(new JSONObject().set("mediaId","media-1"));
        assertEquals("media-1", fixture.service.reviewExistingEvent("camera-20261116-4").getMediaId());
    }

	@Test
	void repeatedSubmissionReturnsExistingTask() {
		Fixture fixture = new Fixture(true);
		fixture.existingEvent();
		LlmReviewTask existing = new LlmReviewTask(); existing.setId(99L);
		when(fixture.taskMapper.selectOne(any())).thenReturn(existing);
		assertEquals(existing, fixture.service.reviewExistingEvent("camera-20261116-4"));
		verify(fixture.taskMapper, never()).insertIgnore(any());
	}

	@Test
	void concurrentSubmissionReturnsTaskFromCurrentRead() {
		Fixture fixture = new Fixture(true);
		fixture.existingEvent();
		LlmReviewTask existing = new LlmReviewTask(); existing.setId(99L);
		when(fixture.taskMapper.insertIgnore(any())).thenReturn(0);
		when(fixture.taskMapper.findExistingForUpdate("000000", "CAM-1", "event-1")).thenReturn(existing);
		assertEquals(existing, fixture.service.reviewExistingEvent("camera-20261116-4"));
	}

	@Test
	void rejectsForeignTenantAndForeignDeviceMedia() {
		Fixture fixture = new Fixture(true);
		JSONObject event = fixture.existingEvent();
		event.set("tenantId", "other");
		assertThrows(ServiceException.class, () -> fixture.service.reviewExistingEvent("camera-20261116-4"));
		event.set("tenantId", "000000");
		DeviceMediaUpload foreign = fixture.upload(); foreign.setTenantId("other"); foreign.setDeviceId("CAM-1");
		when(fixture.media.getByMediaId("media-1")).thenReturn(foreign);
		assertThrows(ServiceException.class, () -> fixture.service.reviewExistingEvent("camera-20261116-4"));
		verify(fixture.taskMapper, never()).insertIgnore(any());
	}

	@Test
	void rejectsMissingImageAndOriginalDeviceMetadata() {
		Fixture fixture = new Fixture(true);
		JSONObject event = fixture.existingEvent();
		when(fixture.media.getByMediaId("media-1")).thenReturn(null);
		assertThrows(ServiceException.class, () -> fixture.service.reviewExistingEvent("camera-20261116-4"));
		event.remove("sourceMessageId");
		assertThrows(ServiceException.class, () -> fixture.service.reviewExistingEvent("camera-20261116-4"));
		verify(fixture.taskMapper, never()).insertIgnore(any());
	}

	@Test
	void completedReviewKeepsExistingFormalEventForBothDecisions() throws Exception {
		for (String verdict : new String[]{"CONFIRMED", "REJECTED"}) {
			Fixture fixture = new Fixture(true); fixture.existingEvent();
			LlmReviewTask task = fixture.service.reviewExistingEvent("camera-20261116-4");
			OpenAiVisionClient.VisionDecision decision = new OpenAiVisionClient.VisionDecision();
			decision.setDecision(verdict); decision.setConfidence(new BigDecimal("0.95"));
			when(fixture.media.readBoundImage(eq("media-1"), eq("000000"), eq("CAM-1"), eq("message-1"), anyInt())).thenReturn(new byte[]{1});
			when(fixture.visionClient.review(any(), anyString(), anyList())).thenReturn(decision);
			when(fixture.taskMapper.finishAttempt(any(), anyString(), anyString(), anyString(), anyInt(), any(),
				nullable(String.class), nullable(BigDecimal.class), nullable(String.class), nullable(String.class),
				nullable(String.class), nullable(String.class), any())).thenReturn(1);
			fixture.service.processClaimed(task, "worker");
			verify(fixture.sink, never()).report(any());
			verify(fixture.taskMapper).finishAttempt(eq(task.getId()), eq("000000"), eq("worker"), eq(verdict), eq(1), any(),
				eq(verdict), any(), nullable(String.class), nullable(String.class), nullable(String.class), eq("camera-20261116-4"), any());
		}
	}

	@Test
	void keepsExistingFlowWhenGlobalReviewSwitchIsOff() {
		Fixture fixture = new Fixture(false);

		boolean queued = fixture.service.enqueueIfRequired(fixture.envelope(), fixture.device(),
			fixture.upload(), "event-1", "person_detected", "检测到人员", new Date());

		assertFalse(queued);
		verify(fixture.taskMapper, never()).insertIgnore(any());
	}

    @Test void stringIdsRemainIntactAndDeviceExclusionWinsOverAlgorithmEvenWithoutAnImage() {
        Fixture f = new Fixture(true);
        JSONObject event = f.envelope();
        String id = "builtin-helmet-detection";
        event.getJSONObject("payload").set("algorithmId", id);
        AlgorithmLlmReviewConfig defaults = new AlgorithmLlmReviewConfig();
        defaults.setProviderId(22L);
        when(f.management.getEventReviewConfig()).thenReturn(defaults);
        when(f.scopes.match(any(), eq(false), eq(id))).thenReturn(new LlmReviewScopes.Settings("DEVICE:CAM-1", 22L, "只看门内"));
        assertTrue(f.service.enqueueIfRequired(event, f.device(), f.upload(), "a", "未戴安全帽", "", new Date()));
        ArgumentCaptor<LlmReviewTask> captor = ArgumentCaptor.forClass(LlmReviewTask.class);
        verify(f.taskMapper).insertIgnore(captor.capture());
        assertEquals(id, JSONUtil.parseObj(captor.getValue().getConfigSnapshotJson()).getStr("deviceModelId"));
        verifyNoInteractions(f.configMapper);
        event.getJSONObject("payload").set("algorithmId", "11").set("modelId", "other");
        when(f.configMapper.selectOne(any())).thenReturn(defaults);
        when(f.scopes.match(any(), eq(true), eq("other"))).thenReturn(new LlmReviewScopes.Settings("DEVICE:CAM-1", null, null, true));
        assertFalse(f.service.enqueueIfRequired(event, f.device(), null, "b", "人员检测", "", new Date()));
        when(f.taskMapper.selectOne(any())).thenReturn(captor.getValue());
        assertTrue(f.service.enqueueIfRequired(event, f.device(), null, "a", "人员检测", "", new Date()));
        verify(f.taskMapper).insertIgnore(any());
    }

    @Test void deviceModelOverridesAlgorithmButKeepsCriteriaAndSnapshotsOneTask() {
        Fixture f = new Fixture(true);
        AlgorithmLlmReviewConfig config = new AlgorithmLlmReviewConfig();
        config.setProviderId(22L);
        config.setEnabled(true);
        config.setPromptTemplate("检查头部");
        config.setDecisionThreshold(new BigDecimal("0.87"));
        when(f.configMapper.selectOne(any())).thenReturn(config);
        when(f.scopes.match(any(), eq(true), eq("11"))).thenReturn(new LlmReviewScopes.Settings("DEVICE:CAM-1", -1L, "排除反光"));
        LlmProvider local = new LlmProvider();
        local.setName("OortCloud Vision");
        local.setModelName("Qwen3-VL-4B-Instruct");
        local.setVisionProvider(true);
        local.setApiKeyCiphertext("private-ciphertext");
        when(f.systemProviderService.vision()).thenReturn(local);
        assertTrue(f.service.enqueueIfRequired(f.envelope(), f.device(), f.upload(), "event", "未戴安全帽", "", new Date()));
        ArgumentCaptor<LlmReviewTask> captor = ArgumentCaptor.forClass(LlmReviewTask.class);
        verify(f.taskMapper).insertIgnore(captor.capture());
        LlmReviewTask task = captor.getValue();
        JSONObject snapshot = JSONUtil.parseObj(task.getConfigSnapshotJson());
        assertEquals(-1L, task.getProviderId().longValue());
        assertEquals("Qwen3-VL-4B-Instruct", snapshot.getStr("modelName"));
        assertFalse(task.getConfigSnapshotJson().contains("private-ciphertext"));
        assertEquals(new BigDecimal("0.87"), snapshot.getBigDecimal("decisionThreshold"));
        String prompt = snapshot.getStr("reviewPrompt");
        for (String criterion : new String[]{"检查头部", "排除反光", "未戴安全帽", "uncertain"}) assertTrue(prompt.contains(criterion));
        when(f.systemProviderService.requireVision()).thenThrow(new ServiceException("revoked"));
        f.stubFinish();
        f.service.processClaimed(task, "worker");
        verifyNoInteractions(f.visionClient, f.sink);
        verify(f.taskMapper).finishAttempt(eq(task.getId()),eq("000000"),eq("worker"),eq("RETRY"),eq(1),any(),
            isNull(),isNull(),isNull(),isNull(),eq("revoked"),isNull(),any());
    }


    @Test void deviceReviewPrefersBoundRecordingAndAppliesLocalDecisionParameters() {
        for (boolean video : new boolean[]{true, false}) {
            Fixture f = new Fixture(true);
            f.existingEvent();
            JSONObject envelope = f.envelope();
            f.attachVideo(envelope.getJSONObject("payload"), "message-1");
            AlgorithmLlmReviewConfig config = new AlgorithmLlmReviewConfig();
            config.setEnabled(true);
            config.setProviderId(22L);
            config.setDecisionThreshold(new BigDecimal("0.8"));
            config.setMaxRetries(2);
            when(f.configMapper.selectOne(any())).thenReturn(config);
            when(f.scopes.match(any(), eq(true), eq("11"))).thenReturn(
                new LlmReviewScopes.Settings("DEVICE:CAM-1", null, null, false, new BigDecimal("0.93"), 0));
            f.systemProvider.setVisualSignature(VisionCapabilities.signature(f.systemProvider));
            f.systemProvider.setVisualInput(video ? "VIDEO" : "FRAMES");
            assertTrue(f.service.enqueueIfRequired(envelope, f.device(), f.upload(), "event", "未戴安全帽", "", new Date()));
            ArgumentCaptor<LlmReviewTask> captor = ArgumentCaptor.forClass(LlmReviewTask.class);
            verify(f.taskMapper).insertIgnore(captor.capture());
            LlmReviewTask task = captor.getValue();
            assertEquals("media-1", task.getMediaId());
            JSONObject policy = JSONUtil.parseObj(task.getConfigSnapshotJson());
            assertEquals(video ? "VIDEO" : "FRAMES", policy.getStr("evidenceMode"));
            assertEquals(new BigDecimal("0.93"), policy.getBigDecimal("decisionThreshold"));
            assertEquals(0, policy.getInt("maxRetries").intValue());
            java.io.InputStream stream = new java.io.ByteArrayInputStream(new byte[]{1});
            when(f.media.readBoundVideo("video-1", "000000", "CAM-1", "message-1")).thenReturn(stream);
            OpenAiVisionClient.VisionDecision result = new OpenAiVisionClient.VisionDecision();
            result.setDecision("CONFIRMED"); result.setConfidence(new BigDecimal("0.91"));
            when(f.visionClient.reviewRecording(eq(f.systemProvider), anyString(), eq(stream), eq(-1d), eq(video)))
                .thenReturn(result);
            f.stubFinish();
            f.service.processClaimed(task, "worker");
            verify(f.taskMapper).finishAttempt(eq(task.getId()), eq("000000"), eq("worker"), eq("MANUAL_REVIEW"),
                eq(1), any(), eq("CONFIRMED"), eq(result.getConfidence()), any(), any(), isNull(), isNull(), any());
            verify(f.visionClient, never()).review(any(), anyString(), anyList());
            verify(f.sink, never()).report(any());
        }
    }

    @Test void noRetriesGoesDirectlyToManualAndOtherReportsVideoNeverReplacesBoundPhoto() {
        Fixture f = new Fixture(true);
        f.existingEvent();
        JSONObject envelope = f.envelope();
        f.attachVideo(envelope.getJSONObject("payload"), "another-message");
        when(f.scopes.match(any(), eq(false), eq("11"))).thenReturn(
            new LlmReviewScopes.Settings("DEVICE:CAM-1", null, null, false, null, 0));
        assertTrue(f.service.enqueueIfRequired(envelope, f.device(), f.upload(), "event", "检测到人员", "", new Date()));
        ArgumentCaptor<LlmReviewTask> captor = ArgumentCaptor.forClass(LlmReviewTask.class);
        verify(f.taskMapper).insertIgnore(captor.capture());
        LlmReviewTask task = captor.getValue();
        assertEquals("IMAGE", JSONUtil.parseObj(task.getConfigSnapshotJson()).getStr("evidenceMode"));
        when(f.media.readBoundImage(eq("media-1"), eq("000000"), eq("CAM-1"), eq("message-1"), anyInt()))
            .thenReturn(new byte[]{1});
        when(f.visionClient.review(any(), anyString(), anyList())).thenThrow(new ServiceException("offline"));
        f.stubFinish();
        f.service.processClaimed(task, "worker");
        verify(f.taskMapper).finishAttempt(eq(task.getId()), eq("000000"), eq("worker"), eq("MANUAL_REVIEW"),
            eq(1), any(), isNull(), isNull(), isNull(), isNull(), eq("offline"), isNull(), any());
        verify(f.media, never()).readBoundVideo(anyString(), anyString(), anyString(), anyString());
    }

    @Test void manualReviewCanUseAVideoOnlyEvent() {
        Fixture f = new Fixture(true);
        JSONObject event = f.existingEvent();
        event.set("mediaId", "video-1");
        f.attachVideo(event.getJSONObject("mqttPayload"), "message-1");
        LlmReviewTask task = f.service.reviewExistingEvent("camera-20261116-4");
        assertEquals("video-1", task.getMediaId());
        JSONObject snapshot = JSONUtil.parseObj(task.getConfigSnapshotJson());
        assertTrue(snapshot.getBool("videoOnly"));
        assertEquals("FRAMES", snapshot.getStr("evidenceMode"));
    }

    @Test void deviceSupplementRetainsEventCriteriaWithoutAnAlgorithm() {
        Fixture f = new Fixture(true);
        f.existingEvent();
        when(f.scopes.match(any(), eq(false), nullable(String.class))).thenReturn(new LlmReviewScopes.Settings("DEVICE:CAM-1", null, "只看门内"));
        assertTrue(f.service.enqueueIfRequired(f.envelope(), f.device(), f.upload(), "event", "吸烟检测", "", new Date()));
        ArgumentCaptor<LlmReviewTask> captor = ArgumentCaptor.forClass(LlmReviewTask.class);
        verify(f.taskMapper).insertIgnore(captor.capture());
        LlmReviewTask task = captor.getValue();
        assertEquals(22L, task.getProviderId().longValue());
        String prompt = JSONUtil.parseObj(task.getConfigSnapshotJson()).getStr("reviewPrompt");
        assertTrue(prompt.contains("只看门内") && prompt.contains("电子烟"));
    }

    @Test void eventOnlyPromptReflectsVisibleEvidenceWithoutExamplesFromOtherAlgorithms() {
        Fixture f = new Fixture(true);
        JSONObject event = f.existingEvent();
        event.getJSONObject("mqttPayload").set("eventType", "烟雾_detected");
        String prompt = JSONUtil.parseObj(f.service.reviewExistingEvent("camera-20261116-4").getConfigSnapshotJson()).getStr("reviewPrompt");
        assertTrue(prompt.contains("水汽"));
        assertFalse(prompt.contains("安全帽"));
        assertFalse(prompt.contains("人员检测"));
        assertTrue(LlmReviewPrompts.suggest("安全帽", null).contains("佩戴"));
        assertTrue(LlmReviewPrompts.suggest("吸烟检测", null).contains("电子烟"));
        assertTrue(LlmReviewPrompts.suggest("区域人数统计", null).contains("重复计数"));
        assertTrue(LlmReviewPrompts.suggest("睡岗检测", null).contains("读写"));
        assertFalse(LlmReviewPrompts.suggest("跌倒检测", null).contains("吸烟"));
        assertTrue(LlmReviewPrompts.suggest("遗留物", null).contains("时长"));
        assertTrue(LlmReviewPrompts.suggest("其它", null).contains("其它"));
        assertFalse(LlmReviewPrompts.isDefault("只看指定区域"));
    }

	@Test
	void snapshotsEventWhenAlgorithmReviewIsEnabled() {
		Fixture fixture = new Fixture(true);
		AlgorithmLlmReviewConfig config = new AlgorithmLlmReviewConfig();
		config.setProviderId(22L);
		config.setEnabled(true);
		config.setPromptTemplate("检查 {{eventType}}");
		config.setDecisionThreshold(new BigDecimal("0.80"));
		config.setMaxRetries(2);
		config.setFailureStrategy("MANUAL_REVIEW");
		config.setImageMode("FULL_AND_CROP");
		when(fixture.configMapper.selectOne(any())).thenReturn(config);

		boolean queued = fixture.service.enqueueIfRequired(fixture.envelope(), fixture.device(),
			fixture.upload(), "event-1", "person_detected", "检测到人员", new Date(1000L));

		assertTrue(queued);
		ArgumentCaptor<LlmReviewTask> captor = ArgumentCaptor.forClass(LlmReviewTask.class);
		verify(fixture.taskMapper).insertIgnore(captor.capture());
		LlmReviewTask task = captor.getValue();
		assertEquals(Long.valueOf(11L), task.getAlgorithmId());
		assertEquals(Long.valueOf(22L), task.getProviderId());
		assertEquals("PENDING", task.getReviewStatus());
		assertEquals("person_detected", JSONUtil.parseObj(task.getEventPayloadJson()).getStr("eventType"));
	}

    @Test
    void sceneOnlyReviewsItsOwnDetectionsUsingOriginalFrameAndDefaults() {
        Fixture f = new Fixture(true);
        DeviceInfo device = f.device();
        EventManagement report = new EventManagement();
        report.setMqttMessageId("cloud-ai:e"); report.setDeviceEventId("e"); report.setReportTime(new Date());
        AlgorithmLlmReviewConfig config = new AlgorithmLlmReviewConfig(); config.setProviderId(22L);
        when(f.management.getEventReviewConfig()).thenReturn(config);
        when(f.scopes.settings("000000","SCENE:a")).thenReturn(new LlmReviewScopes.Settings("SCENE:a", null, null));
        assertFalse(f.service.enqueueSceneIfRequired("b",report,device,"original","0.93"));
        assertTrue(f.service.enqueueSceneIfRequired("a",report,device,"original","0.93"));
        ArgumentCaptor<LlmReviewTask> captured = ArgumentCaptor.forClass(LlmReviewTask.class);
        verify(f.taskMapper).insertIgnore(captured.capture());
        assertEquals("original",captured.getValue().getMediaId());
        assertEquals("a",JSONUtil.parseObj(captured.getValue().getEventPayloadJson()).getStr("sceneId"));
        assertEquals(null,captured.getValue().getFormalEventId());
    }

    @Test
    void deviceScopeAcceptsEventsWithoutAlgorithmAndKeepsRetransmissionsInReview() {
        Fixture f = new Fixture(true);
        JSONObject envelope = f.envelope();
        envelope.getJSONObject("payload").remove("algorithmId");
        when(f.scopes.match(any(), eq(false), nullable(String.class))).thenReturn(new LlmReviewScopes.Settings("DEVICE:CAM-1", null, null), null);
        AlgorithmLlmReviewConfig config = new AlgorithmLlmReviewConfig();
        config.setProviderId(22L);
        when(f.management.getEventReviewConfig()).thenReturn(config);
        assertTrue(f.service.enqueueIfRequired(envelope, f.device(), f.upload(), "e", "alarm", "", new Date()));
        when(f.taskMapper.selectOne(any())).thenReturn(new LlmReviewTask());
        assertTrue(f.service.enqueueIfRequired(envelope, f.device(), f.upload(), "e", "alarm", "", new Date()));
        verify(f.taskMapper).insertIgnore(any());
    }

	@Test
	void usesSingleImagePromptForProviderConnectivityTest() {
		Fixture fixture = new Fixture(true);

		fixture.service.testProvider(22L, "", new byte[]{1, 2, 3});

		verify(fixture.visionClient).test(eq(fixture.systemProvider),
			eq(LlmReviewTaskService.PROVIDER_TEST_PROMPT), anyList());
	}

	@Test
	void queuesRequiredReviewWhenTenantAuthorizationIsUnavailable() {
		Fixture fixture = new Fixture(true);
		AlgorithmLlmReviewConfig config = new AlgorithmLlmReviewConfig();
		config.setProviderId(22L);
		config.setEnabled(true);
		when(fixture.configMapper.selectOne(any())).thenReturn(config);
		when(fixture.systemProviderService.isAuthorized(fixture.systemProvider)).thenReturn(false);

		boolean queued = fixture.service.enqueueIfRequired(fixture.envelope(), fixture.device(),
			fixture.upload(), "event-1", "person_detected", "检测到人员", new Date());

		assertTrue(queued);
		verify(fixture.taskMapper).insertIgnore(any());
		verify(fixture.sink, never()).report(any());
	}

	@Test
	void foreignTenantAttachmentCannotBePublishedWithAnOtherwiseMatchingDeviceAndMessage() {
		Fixture f = new Fixture(true);
		LlmReviewTask task = new LlmReviewTask();
		task.setId(1L); task.setTenantId("000000"); task.setDeviceId("CAM-1"); task.setSourceMessageId("message-1");
		JSONObject payload = f.envelope().getJSONObject("payload");
		payload.set("media", new cn.hutool.json.JSONArray().put(new JSONObject().set("mediaId","media-1")));
		task.setEventPayloadJson(new JSONObject().set("eventTime",1L).set("mqttPayload",payload).toString());
		when(f.taskMapper.selectById(1L)).thenReturn(task);
		DeviceMediaUpload attachment = f.upload();
		attachment.setUploadStatus("BOUND"); attachment.setDeviceId("CAM-1");
		attachment.setBoundEventMessageId("message-1"); attachment.setTenantId("another-tenant");
		when(f.media.getByMediaId("media-1")).thenReturn(attachment);
		assertThrows(ServiceException.class, () -> f.service.manualDecision(1L,"CONFIRMED"));
		verify(f.sink,never()).report(any());
		verify(f.taskMapper,never()).updateById(any(LlmReviewTask.class));
	}

	@Test
	void automaticReviewCreatesFormalEventOnlyForConfirmedVerdict() throws Exception {
		for (String verdict : new String[]{"CONFIRMED", "REJECTED", "UNCERTAIN"}) {
			Fixture fixture = new Fixture(true);
			AlgorithmLlmReviewConfig config = new AlgorithmLlmReviewConfig();
			config.setProviderId(22L); config.setEnabled(true); config.setImageMode("FULL");
			config.setDecisionThreshold(new BigDecimal("0.80"));
			when(fixture.configMapper.selectOne(any())).thenReturn(config);
			assertTrue(fixture.service.enqueueIfRequired(fixture.envelope(), fixture.device(), fixture.upload(),
				"event-1", "person_detected", "检测到人员", new Date()));
			ArgumentCaptor<LlmReviewTask> created = ArgumentCaptor.forClass(LlmReviewTask.class);
			verify(fixture.taskMapper).insertIgnore(created.capture());
			LlmReviewTask task = created.getValue();
			assertEquals(null, task.getFormalEventId());
			OpenAiVisionClient.VisionDecision decision = new OpenAiVisionClient.VisionDecision();
			decision.setDecision(verdict); decision.setConfidence(new BigDecimal("0.95"));
			when(fixture.media.readBoundImage(eq("media-1"), eq("000000"), eq("CAM-1"), eq("message-1"), anyInt())).thenReturn(new byte[]{1});
			when(fixture.visionClient.review(any(), anyString(), anyList())).thenReturn(decision);
			when(fixture.sink.report(any())).thenReturn(com.ruoyi.vlstream.test.vlstream.pojo.dto.ActiveSafetyEventReportResult
				.builder().activeSafetyEventId("formal-new").build());
			fixture.stubFinish();
			fixture.service.processClaimed(task, "worker");
			if ("CONFIRMED".equals(verdict)) verify(fixture.sink).report(any());
			else verify(fixture.sink, never()).report(any());
			String status = "UNCERTAIN".equals(verdict) ? "MANUAL_REVIEW" : verdict;
			String formalId = "CONFIRMED".equals(verdict) ? "formal-new" : null;
			verify(fixture.taskMapper).finishAttempt(eq(task.getId()), eq("000000"), eq("worker"), eq(status), eq(1), any(),
				eq(verdict), any(), nullable(String.class), nullable(String.class), nullable(String.class), eq(formalId), any());
		}
	}

	@Test
	void unavailableProviderExhaustsRetriesIntoManualReviewInsteadOfFormalEvent() {
		Fixture fixture = new Fixture(true);
		AlgorithmLlmReviewConfig config = new AlgorithmLlmReviewConfig();
		config.setProviderId(22L); config.setEnabled(true); config.setMaxRetries(0);
		when(fixture.configMapper.selectOne(any())).thenReturn(config);
		when(fixture.systemProviderService.isAuthorized(fixture.systemProvider)).thenReturn(false);
		assertTrue(fixture.service.enqueueIfRequired(fixture.envelope(), fixture.device(), fixture.upload(),
			"event-1", "person_detected", "检测到人员", new Date()));
		ArgumentCaptor<LlmReviewTask> created = ArgumentCaptor.forClass(LlmReviewTask.class);
		verify(fixture.taskMapper).insertIgnore(created.capture());
		LlmReviewTask task = created.getValue();
		fixture.stubFinish();
		fixture.service.processClaimed(task, "worker");
		verify(fixture.taskMapper).finishAttempt(eq(task.getId()), eq("000000"), eq("worker"), eq("MANUAL_REVIEW"), eq(1), any(),
			nullable(String.class), nullable(BigDecimal.class), nullable(String.class), nullable(String.class), anyString(), eq(null), any());
		verify(fixture.sink, never()).report(any());
		verify(fixture.visionClient, never()).review(any(), anyString(), anyList());
	}

	@Test
	void workerDoesNotSendAnImageWhenItsOriginalReportBindingCannotBeVerified() {
		Fixture f = new Fixture(true);
		f.existingEvent();
		LlmReviewTask task = f.service.reviewExistingEvent("camera-20261116-4");
		task.setConfigSnapshotJson("{\"maxRetries\":0}");
		when(f.media.readBoundImage(eq("media-1"),eq("000000"),eq("CAM-1"),eq("message-1"),anyInt()))
			.thenThrow(new ServiceException("抓拍与原始上报不匹配"));
		f.stubFinish();
		f.service.processClaimed(task,"worker");
		verify(f.media).readBoundImage(eq("media-1"),eq("000000"),eq("CAM-1"),eq("message-1"),anyInt());
		verifyNoInteractions(f.visionClient);
		verify(f.sink,never()).report(any());
		verify(f.taskMapper).finishAttempt(eq(task.getId()),eq("000000"),eq("worker"),eq("MANUAL_REVIEW"),eq(1),any(),
			nullable(String.class),nullable(BigDecimal.class),nullable(String.class),nullable(String.class),anyString(),eq(task.getFormalEventId()),any());
	}

	@Test
	void doesNotBypassRequiredImageReviewForAnExternalEvent() {
		Fixture fixture = new Fixture(true);
		AlgorithmLlmReviewConfig config = new AlgorithmLlmReviewConfig();
		config.setProviderId(22L);
		config.setEnabled(true);
		when(fixture.configMapper.selectOne(any())).thenReturn(config);

		ServiceException error = assertThrows(ServiceException.class, () -> fixture.service.enqueueIfRequired(
			fixture.envelope(), fixture.device(), null, "event-1", "person_detected", "检测到人员", new Date()));

		assertEquals("当前事件要求视觉复核，未找到本机可读取的录像或抓拍", error.getMessage());
		verify(fixture.taskMapper, never()).insertIgnore(any());
	}

	private static class Fixture {
		private final AlgorithmLlmReviewConfigMapper configMapper = mock(AlgorithmLlmReviewConfigMapper.class);
		private final LlmReviewTaskMapper taskMapper = mock(LlmReviewTaskMapper.class);
		private final LlmProviderMapper providerMapper = mock(LlmProviderMapper.class);
		private final LlmSystemProviderService systemProviderService = mock(LlmSystemProviderService.class);
		private final OpenAiVisionClient visionClient = mock(OpenAiVisionClient.class);
		private final DeviceMediaUploadService media = mock(DeviceMediaUploadService.class);
		private final ActiveSafetyEventReportService sink = mock(ActiveSafetyEventReportService.class);
		private final LlmReviewManagementService management = mock(LlmReviewManagementService.class);
		private final LlmProvider systemProvider = new LlmProvider();
		private final LlmReviewScopes scopes = mock(LlmReviewScopes.class);
        private final LlmReviewTaskService service;

		Fixture(boolean enabled) {
			VlsLlmReviewProperties properties = new VlsLlmReviewProperties();
			properties.setEnabled(enabled);
			systemProvider.setId(22L);
			systemProvider.setName(LlmSystemProviderService.SYSTEM_PROVIDER_NAME);
			systemProvider.setEnabled(true);
			systemProvider.setApiKeyCiphertext("ciphertext");
			when(providerMapper.selectById(22L)).thenReturn(systemProvider);
			when(systemProviderService.isSystemProvider(systemProvider)).thenReturn(true);
			when(systemProviderService.isAuthorized(systemProvider)).thenReturn(true);
			when(taskMapper.insertIgnore(any())).thenReturn(1);
			service = new LlmReviewTaskService(properties, configMapper, providerMapper, systemProviderService,
				taskMapper, media, visionClient, sink, management, scopes, mock(CloudAiReviewPublisher.class), mock(VlsEventReportApplicationService.class));
		}

		JSONObject existingEvent() {
			TenantContextHolder.setTenantId("000000");
			JSONObject event = new JSONObject().set("tenantId", "000000").set("sourceMessageId", "message-1")
				.set("deviceEventId", "event-1").set("deviceId", "CAM-1").set("mediaId", "media-1")
				.set("eventType", "person_detected").set("mqttPayload", envelope().getJSONObject("payload"));
			when(sink.loadReviewSource("camera-20261116-4", "000000")).thenReturn(event);
			AlgorithmLlmReviewConfig config = new AlgorithmLlmReviewConfig();
			config.setProviderId(22L); config.setEnabled(false); config.setPromptTemplate(LlmReviewManagementService.DEFAULT_PROMPT);
			config.setImageMode("FULL_AND_CROP"); config.setDecisionThreshold(new BigDecimal("0.80"));
			when(management.getEventReviewConfig()).thenReturn(config);
			DeviceMediaUpload image = upload(); image.setTenantId("000000"); image.setDeviceId("CAM-1");
			image.setUploadStatus("BOUND"); image.setBoundEventMessageId("message-1"); image.setContentType("image/jpeg");
			when(media.getByMediaId("media-1")).thenReturn(image);
			return event;
		}

        void attachVideo(JSONObject payload, String messageId) {
            DeviceMediaUpload video = upload();
            video.setMediaId("video-1"); video.setContentType("video/mp4");
            video.setTenantId("000000"); video.setDeviceId("CAM-1");
            video.setUploadStatus("BOUND"); video.setBoundEventMessageId(messageId);
            when(media.getByMediaId("video-1")).thenReturn(video);
            payload.set("media", JSONUtil.parseArray("[{\"mediaId\":\"video-1\"}]"));
        }

		void stubFinish() {
			when(taskMapper.finishAttempt(any(), anyString(), anyString(), anyString(), anyInt(), any(),
				nullable(String.class), nullable(BigDecimal.class), nullable(String.class), nullable(String.class),
				nullable(String.class), nullable(String.class), any())).thenReturn(1);
		}

		JSONObject envelope() {
			return JSONUtil.parseObj("{\"messageId\":\"message-1\",\"subBizType\":\"struct\","
				+ "\"payload\":{\"algorithmId\":\"11\",\"type\":\"human\",\"worth\":0.9}}");
		}

		DeviceInfo device() {
			DeviceInfo device = new DeviceInfo();
			device.setDeviceId("CAM-1");
			device.setDeviceName("摄像机一");
			device.setTenantId("000000");
			return device;
		}

		DeviceMediaUpload upload() {
			DeviceMediaUpload upload = new DeviceMediaUpload();
			upload.setMediaId("media-1"); upload.setContentType("image/jpeg");
			return upload;
		}
	}
}
