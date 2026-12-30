/*
 * SPDX-FileCopyrightText: 2021 RuoYi-Flowable-Plus
 * SPDX-FileCopyrightText: 2026 OortCloud (https://vls.oortcloudsmart.com/en/)
 * SPDX-License-Identifier: MIT
 * Created by: RuoYi-Flowable-Plus
 * Updated by: ChaoQun Lei
 */

package com.ruoyi.vlstream.test.vlstream.service;

import cn.hutool.json.JSONObject;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Component;

/** Applies hardware model deployment acknowledgements to durable dispatch tasks. */
@Slf4j
@Component
@RequiredArgsConstructor
public class ModelDeployReplyMqttMessageHandler implements VlsMqttMessageHandler {

	private final ModelDispatchTaskService taskService;

	@Override
	public boolean supports(String mainBizType, String subBizType) {
		return VlsMqttProtocol.AI_BIZ.equals(mainBizType)
			&& VlsMqttProtocol.MODEL_DEPLOY.equals(subBizType);
	}

	@Override
	public JSONObject handle(JSONObject envelope, String rawPayload) {
		JSONObject reply = envelope.getJSONObject("payload");
		JSONObject bizData = reply == null ? null : reply.getJSONObject("bizData");
		String sourceMsgId = reply == null ? null : reply.getStr("sourceMsgId");
		String requestId = bizData == null ? null : bizData.getStr("requestId");
		String deviceId = envelope.getStr("deviceId");
		String status = bizData == null ? null : bizData.getStr("status");
		if (reply != null && !accepted(reply.getInt("code"), reply.getInt("errCode"), status)) {
			status = "FAILED";
		}
		String fileSha256 = bizData == null ? null : bizData.getStr("fileSha256");
		String classFileSha256 = bizData == null ? null : bizData.getStr("classFileSha256");
		String message = reply == null ? null : reply.getStr("msg");
		String errDetail = reply == null ? null : reply.getStr("errDetail");
		if (StringUtils.isNotBlank(errDetail) && !StringUtils.equals(message, errDetail)) {
			message = StringUtils.defaultString(message) + ": " + errDetail;
		}
		if (StringUtils.isAnyBlank(sourceMsgId, requestId, deviceId, status)) {
			log.warn("Ignoring incomplete model dispatch reply: deviceId={}", deviceId);
			return null;
		}
		if (!taskService.applyHardwareReply(
			sourceMsgId, requestId, deviceId, status, fileSha256, classFileSha256, message, rawPayload)) {
			log.warn("Ignoring unmatched model dispatch reply: sourceMsgId={}, requestId={}, deviceId={}",
				sourceMsgId, requestId, deviceId);
		}
		return null;
	}

	private static boolean accepted(Integer code, Integer error, String status) {
		if (Integer.valueOf(200).equals(code)) {
			return error == null || error == 0;
		}
		// IPC firmware also puts its generic errCode 50003 on 102 progress replies.
		// Only an explicit, verified 200/SUCCESS may activate the attached review.
		return Integer.valueOf(102).equals(code) && (error == null || error == 0 || error == 50003)
			&& StringUtils.equalsAnyIgnoreCase(status, "RECEIVED", "DOWNLOADING", "DOWNLOADED", "VERIFYING", "DEPLOYING");
	}
}
