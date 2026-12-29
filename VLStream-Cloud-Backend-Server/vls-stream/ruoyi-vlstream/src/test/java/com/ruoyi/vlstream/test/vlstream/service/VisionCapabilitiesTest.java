/* SPDX-License-Identifier: MIT */
package com.ruoyi.vlstream.test.vlstream.service;

import com.ruoyi.vlstream.test.vlstream.pojo.entity.LlmProvider;
import cn.hutool.json.JSONArray;
import cn.hutool.json.JSONUtil;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@Tag("dev")
class VisionCapabilitiesTest {
    @Test void cachedResultsBelongOnlyToTheVerifiedDeployment() {
        LlmProvider p = new LlmProvider();
        p.setId(3L); p.setBaseUrl("https://relay.invalid/v1"); p.setModelName("glm-5.4"); p.setApiKeyCiphertext("a");
        assertFalse(VisionCapabilities.supported(VisionCapabilities.mode(p)));
        p.setVisualInput("VIDEO"); p.setVisualSignature(VisionCapabilities.signature(p));
        assertEquals("VIDEO", VisionCapabilities.mode(p));
        p.setApiKeyCiphertext("b");
        assertEquals("UNKNOWN", VisionCapabilities.mode(p));
        p.setApiKeyCiphertext("a"); p.setModelName("text");
        assertEquals("UNKNOWN", VisionCapabilities.mode(p));
        p.setVisualInput("FRAMES"); p.setVisualSignature(VisionCapabilities.signature(p));
        assertEquals("FRAMES", VisionCapabilities.mode(p));
        p.setVisualInput("NONE");
        assertFalse(VisionCapabilities.supported(VisionCapabilities.mode(p)));
        assertFalse(VisionCapabilities.supported("PENDING"));
        p.setVisionProvider(true);
        assertEquals("VIDEO", VisionCapabilities.mode(p));
    }

    @Test void syntheticProbeVerifiesFourImagesWithoutMistakingPlainTextForVision() throws Exception {
        LlmApiKeyCipher cipher = mock(LlmApiKeyCipher.class);
        when(cipher.decrypt("cipher")).thenReturn("local-test");
        OpenAiVisionClient client = new OpenAiVisionClient(cipher);
        LlmProvider p = new LlmProvider();
        p.setEnabled(true);
        p.setApiKeyCiphertext("cipher");
        Map<String, String> digits = new HashMap<>();
        for (int i = 0; i < 10; i++)
            digits.put("data:image/jpeg;base64," + Base64.getEncoder().encodeToString(OpenAiVisionClient.testDigit(i)), String.valueOf(i));
        AtomicInteger posts = new AtomicInteger();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/models", http -> send(http, 200, "{\"data\":["
            + "{\"id\":\"text\",\"input_modalities\":[\"text\"]},"
            + "{\"id\":\"pretend\",\"input_modalities\":[\"image\"]}]}"));
        server.createContext("/v1/chat/completions", http -> {
            posts.incrementAndGet();
            cn.hutool.json.JSONObject request = JSONUtil.parseObj(
                cn.hutool.core.io.IoUtil.read(http.getRequestBody(), StandardCharsets.UTF_8));
            JSONArray content = request.getJSONArray("messages").getJSONObject(0).getJSONArray("content");
            if ("video_url".equals(content.getJSONObject(1).getStr("type"))) {
                send(http, 400, "{}");
                return;
            }
            StringBuilder answer = new StringBuilder();
            for (int i = 1; i < content.size(); i++)
                answer.append(digits.get(content.getJSONObject(i).getJSONObject("image_url").getStr("url")));
            String value = "pretend".equals(request.getStr("model")) ? "I can see images" : answer.toString();
            send(http, 200, "{\"choices\":[{\"message\":{\"content\":\"" + value + "\"}}]}");
        });
        server.start();
        try {
            p.setBaseUrl("http://127.0.0.1:" + server.getAddress().getPort() + "/v1");
            p.setModelName("text");
            assertEquals("NONE", client.detectMedia(p));
            assertEquals(0, posts.get());
            p.setModelName("pretend");
            assertEquals("NONE", client.detectMedia(p));
            assertEquals(1, posts.get());
            p.setModelName("unknown");
            assertEquals("FRAMES", client.detectMedia(p));
            assertNull(p.getTimeoutSeconds());
            if (System.getenv("VLS_VISION_PYTHON") != null) assertEquals(3, posts.get());
        } finally { server.stop(0); }
    }

    private static void send(HttpExchange http, int code, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        http.sendResponseHeaders(code, bytes.length);
        try (java.io.OutputStream out = http.getResponseBody()) { out.write(bytes); }
    }
}
