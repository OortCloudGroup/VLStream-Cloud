package com.ruoyi.vlstream.test.vlstream.service;
import cn.hutool.json.JSONObject;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
@Tag("dev")
class ModelDeployReplyMqttMessageHandlerTest {
    @Test void hardwareProcessingIsNotTerminalEvenWhenFirmwareSetsItsGenericError() {
        ModelDispatchTaskService tasks = mock(ModelDispatchTaskService.class);
        ModelDeployReplyMqttMessageHandler handler = new ModelDeployReplyMqttMessageHandler(tasks);
        JSONObject data = new JSONObject().set("requestId", "request-1");
        JSONObject reply = new JSONObject().set("code", 102).set("errCode", 50003)
            .set("sourceMsgId", "message-1").set("bizData", data).set("msg", "已收到模型部署指令");
        JSONObject envelope = new JSONObject().set("deviceId", "CAM-A").set("payload", reply);
        for (String phase : new String[]{"RECEIVED", "DOWNLOADING", "DOWNLOADED", "VERIFYING", "DEPLOYING"}) {
            data.set("status", phase);
            handler.handle(envelope, "{}");
            verify(tasks).applyHardwareReply("message-1", "request-1", "CAM-A", phase, null, null, "已收到模型部署指令", "{}");
        }
        data.set("status", "SUCCESS");
        handler.handle(envelope, "{}");
        verify(tasks).applyHardwareReply(any(), any(), any(), eq("FAILED"), any(), any(), any(), any());
        data.set("status", "RECEIVED");
        reply.set("errCode", 403);
        handler.handle(envelope, "{}");
        verify(tasks, times(2)).applyHardwareReply(any(), any(), any(), eq("FAILED"), any(), any(), any(), any());
    }

    @Test void errorEnvelopeCannotClaimSuccessfulDeployment() {
        ModelDispatchTaskService tasks = mock(ModelDispatchTaskService.class);
        ModelDeployReplyMqttMessageHandler handler = new ModelDeployReplyMqttMessageHandler(tasks);
        for (Integer code : new Integer[]{null, 500, 200}) {
            JSONObject envelope = new JSONObject().set("deviceId", "CAM-A").set("payload", new JSONObject()
                .set("sourceMsgId", "message-1").set("code", code).set("errCode", 0).set("msg", "fixture")
                .set("bizData", new JSONObject().set("requestId", "request-1").set("status", "SUCCESS").set("fileSha256", "a").set("classFileSha256", "b")));
            handler.handle(envelope, "{}");
            verify(tasks).applyHardwareReply(eq("message-1"), eq("request-1"), eq("CAM-A"), eq(Integer.valueOf(200).equals(code) ? "SUCCESS" : "FAILED"), eq("a"), eq("b"), eq("fixture"), eq("{}"));
            clearInvocations(tasks);
            if (Integer.valueOf(200).equals(code)) {
                envelope.getJSONObject("payload").set("errCode", 123); handler.handle(envelope, "{}");
                verify(tasks).applyHardwareReply(any(), any(), any(), eq("FAILED"), any(), any(), any(), any());
            }
        }
    }
}
