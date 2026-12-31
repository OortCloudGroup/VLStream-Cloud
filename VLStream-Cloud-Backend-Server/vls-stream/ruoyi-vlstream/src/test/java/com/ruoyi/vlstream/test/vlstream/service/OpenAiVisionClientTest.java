/* SPDX-License-Identifier: MIT */
package com.ruoyi.vlstream.test.vlstream.service;

import cn.hutool.json.JSONObject;
import cn.hutool.json.JSONUtil;
import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.vlstream.test.vlstream.config.VlsLlmReviewProperties;
import com.ruoyi.vlstream.test.vlstream.pojo.entity.LlmProvider;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Collections;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@Tag("dev")
class OpenAiVisionClientTest {
	@Test
	void exposesOnlyTheCurrentRequestsRelayIdentifier() {
		org.springframework.mock.web.MockHttpServletResponse response = new org.springframework.mock.web.MockHttpServletResponse();
		org.springframework.web.context.request.RequestContextHolder.setRequestAttributes(
			new org.springframework.web.context.request.ServletRequestAttributes(new org.springframework.mock.web.MockHttpServletRequest(), response));
		try {
			for (String value : new String[] {null, "Bearer dummy", "dummy\r\nInjected: header"}) {
				OpenAiVisionClient.exposeRelayRequestId(value);
				org.junit.jupiter.api.Assertions.assertNull(response.getHeader("X-VLS-Model-Request-Id"));
			}
			String id = "20261203094000123456789decafbadABcd1234";
			OpenAiVisionClient.exposeRelayRequestId(id);
			assertEquals(id, response.getHeader("X-VLS-Model-Request-Id"));
		} finally {
			org.springframework.web.context.request.RequestContextHolder.resetRequestAttributes();
		}
	}

	private final LlmApiKeyCipher apiKeyCipher = mock(LlmApiKeyCipher.class);
	private final VlsLlmReviewProperties properties = new VlsLlmReviewProperties();
	private final OpenAiVisionClient client = new OpenAiVisionClient(apiKeyCipher);

    @Test void localVisionPostsOnlyTheServiceKeyAndRequiresFinalContent() throws Exception {
        com.sun.net.httpserver.HttpServer server = com.sun.net.httpserver.HttpServer.create(
            new java.net.InetSocketAddress("127.0.0.1", 0), 0);
        java.util.concurrent.atomic.AtomicReference<String> authorization = new java.util.concurrent.atomic.AtomicReference<>();
        java.util.concurrent.atomic.AtomicReference<JSONObject> request = new java.util.concurrent.atomic.AtomicReference<>();
        java.util.concurrent.atomic.AtomicReference<String> answer = new java.util.concurrent.atomic.AtomicReference<>(
            "{\"decision\":\"confirmed\",\"confidence\":0.97,\"reason\":\"可见目标\"}");
        server.createContext("/v1/chat/completions", exchange -> {
            authorization.set(exchange.getRequestHeaders().getFirst("Authorization"));
            request.set(JSONUtil.parseObj(cn.hutool.core.io.IoUtil.read(exchange.getRequestBody(), StandardCharsets.UTF_8)));
            JSONObject msg = new JSONObject().set("content", answer.get()).set("reasoning_content", "private");
            byte[] body = new JSONObject().set("choices", Collections.singletonList(new JSONObject().set("message", msg)))
                .toString().getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, body.length);
            try (java.io.OutputStream output = exchange.getResponseBody()) { output.write(body); }
        });
        server.start();
        try {
            LlmProvider provider = new LlmProvider();
            provider.setVisionProvider(true);
            provider.setAuthorized(true);
            provider.setEnabled(true);
            provider.setApiKeyCiphertext("local");
            provider.setModelName("Qwen3-VL-4B-Instruct");
            provider.setBaseUrl("http://127.0.0.1:" + server.getAddress().getPort() + "/v1");
            when(apiKeyCipher.decrypt("local")).thenReturn("vision-test-key");
            assertEquals(Collections.singletonList(provider.getModelName()), client.listAnnotationModels(provider));
            ByteArrayOutputStream image = new ByteArrayOutputStream();
            ImageIO.write(new BufferedImage(32, 32, BufferedImage.TYPE_INT_RGB), "jpg", image);
            byte[] jpg = image.toByteArray();
            OpenAiVisionClient.VisionDecision result = client.review(provider, "check", Arrays.asList(jpg, jpg));
            assertEquals("CONFIRMED", result.getDecision());
            assertFalse(result.getRawResponse().contains("private"));
            assertEquals("Bearer vision-test-key", authorization.get());
            assertEquals(provider.getModelName(), request.get().getStr("model"));
            assertEquals(3, request.get().getJSONArray("messages").getJSONObject(0).getJSONArray("content").size());
            assertFalse(request.get().containsKey("response_format"));
            assertEquals(1024, request.get().getInt("max_tokens").intValue());
            byte[] clip = videoFixture();
            answer.set("{\"reason\":\"可见人员\",\"decision\":\"满足\",\"confidence\":0.97}");
            assertEquals("CONFIRMED", client.reviewLiveVideo(provider, "watch", clip).getDecision());
            JSONObject format = request.get().getJSONObject("response_format");
            assertEquals("json_schema", format.getStr("type"));
            JSONObject schema = format.getJSONObject("json_schema").getJSONObject("schema");
            assertEquals(3, schema.getJSONArray("required").size());
            assertEquals(Arrays.asList("不满足", "满足", "证据不足"),
                schema.getJSONObject("properties").getJSONObject("decision").getJSONArray("enum").toList(String.class));
            answer.set("{\"reason\":\"未检测到人员\",\"decision\":\"不满足\",\"confidence\":1}");
            assertEquals("REJECTED", client.reviewLiveVideo(provider, "watch", clip).getDecision());
            answer.set("{\"reason\":\"遮挡\",\"decision\":\"证据不足\",\"confidence\":1}");
            assertEquals("UNCERTAIN", client.reviewLiveVideo(provider, "watch", clip).getDecision());
            assertThrows(ServiceException.class, () -> client.parseDecision(answer.get()));
            answer.set("{\"reason\":\"画面清晰\",\"decision\":\"confirmed\",\"confidence\":1}");
            assertThrows(OpenAiVisionClient.LiveVisionFailure.class, () -> client.reviewLiveVideo(provider, "watch", clip));
            client.testVideo(provider, "describe", clip);
            assertFalse(request.get().containsKey("response_format"));
            answer.set("private-invalid-response");
            OpenAiVisionClient.LiveVisionFailure invalid = assertThrows(OpenAiVisionClient.LiveVisionFailure.class,
                () -> client.reviewLiveVideo(provider, "watch", clip));
            assertTrue(invalid.retryable);
            assertFalse(invalid.getMessage().contains("private"));
            answer.set("");
            assertThrows(ServiceException.class, () -> client.test(provider, "test", Collections.singletonList(jpg)));
            assertThrows(ServiceException.class, () -> client.testVideo(provider, "test", jpg));
        } finally { server.stop(0); }
    }

    // Minimal MP4 container accepted by the same video track validator as a real clip.
    private static byte[] videoFixture() {
        return java.nio.ByteBuffer.allocate(69)
            .putInt(16).put("ftyp".getBytes(StandardCharsets.US_ASCII)).putLong(0)
            .putInt(44).put("moov".getBytes(StandardCharsets.US_ASCII))
            .putInt(36).put("trak".getBytes(StandardCharsets.US_ASCII))
            .putInt(28).put("mdia".getBytes(StandardCharsets.US_ASCII))
            .putInt(20).put("hdlr".getBytes(StandardCharsets.US_ASCII)).putLong(0)
            .put("vide".getBytes(StandardCharsets.US_ASCII))
            .putInt(9).put("mdat".getBytes(StandardCharsets.US_ASCII)).put((byte) 1).array();
    }

    @Test void liveClipsDoNotReuseAnExpiringConnectionOrReplayAPost() throws Exception {
        com.sun.net.httpserver.HttpServer server = com.sun.net.httpserver.HttpServer.create(
            new java.net.InetSocketAddress("127.0.0.1", 0), 0);
        java.util.Set<Integer> ports = java.util.concurrent.ConcurrentHashMap.newKeySet();
        java.util.concurrent.atomic.AtomicInteger requests = new java.util.concurrent.atomic.AtomicInteger();
        server.createContext("/v1/chat/completions", exchange -> {
            int call = requests.incrementAndGet();
            cn.hutool.core.io.IoUtil.read(exchange.getRequestBody());
            // Simulate the peer closing a previous connection as the next clip is sent.
            if (!ports.add(exchange.getRemoteAddress().getPort()) || call == 3) {
                exchange.close();
                return;
            }
            exchange.getResponseHeaders().set("Keep-Alive", "timeout=5, max=100");
            String content = "{\"reason\":\"无人\",\"decision\":\"不满足\",\"confidence\":1}";
            byte[] response = (call == 4 ? "{invalid-private-response" :
                new JSONObject().set("choices", Collections.singletonList(new JSONObject()
                    .set("message", new JSONObject().set("content", content)))).toString()).getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, response.length);
            try (java.io.OutputStream out = exchange.getResponseBody()) { out.write(response); }
        });
        server.start();
        try {
            LlmProvider provider = new LlmProvider();
            provider.setVisionProvider(true);
            provider.setAuthorized(true);
            provider.setEnabled(true);
            provider.setApiKeyCiphertext("local");
            provider.setModelName("Qwen3-VL-4B-Instruct");
            provider.setBaseUrl("http://127.0.0.1:" + server.getAddress().getPort() + "/v1");
            when(apiKeyCipher.decrypt("local")).thenReturn("vision-test-key");
            for (int i = 0; i < 2; i++) {
                assertEquals("REJECTED", client.reviewLiveVideo(provider, "watch", videoFixture()).getDecision());
            }
            assertEquals(2, ports.size());
            OpenAiVisionClient.LiveVisionFailure closed = assertThrows(OpenAiVisionClient.LiveVisionFailure.class,
                () -> client.reviewLiveVideo(provider, "watch", videoFixture()));
            assertTrue(closed.retryable);
            assertTrue(closed.getMessage().contains("连接"));
            assertEquals(3, requests.get());
            OpenAiVisionClient.LiveVisionFailure invalid = assertThrows(OpenAiVisionClient.LiveVisionFailure.class,
                () -> client.reviewLiveVideo(provider, "watch", videoFixture()));
            assertTrue(invalid.getMessage().contains("响应格式"));
            assertFalse(invalid.getMessage().contains("private"));
            assertEquals(4, requests.get());
        } finally { server.stop(0); }
    }

	@Test
	void liveVideoRetriesOnlyTransientStatusCodes() {
		for (int code : new int[]{400, 401, 403, 413, 422})
			assertFalse(OpenAiVisionClient.LiveVisionFailure.http(code).retryable);
		for (int code : new int[]{408, 429, 502, 503, 504})
			assertTrue(OpenAiVisionClient.LiveVisionFailure.http(code).retryable);
	}

	@Test
	void readsRealCataloguePathWithStoredKeyAndDeduplicatesModels() throws Exception {
		com.sun.net.httpserver.HttpServer server = com.sun.net.httpserver.HttpServer.create(
			new java.net.InetSocketAddress("127.0.0.1", 0), 0);
		java.util.concurrent.atomic.AtomicReference<String> authorization = new java.util.concurrent.atomic.AtomicReference<>();
		server.createContext("/v1/models", exchange -> {
			authorization.set(exchange.getRequestHeaders().getFirst("Authorization"));
			byte[] body = "{\"data\":[{\"id\":\"vision-a\"},{\"id\":\"vision-b\"},{\"id\":\"vision-a\"}]}".getBytes(StandardCharsets.UTF_8);
			exchange.sendResponseHeaders(200, body.length);
			try (java.io.OutputStream output = exchange.getResponseBody()) { output.write(body); }
		});
		server.start();
		try {
			LlmProvider provider = new LlmProvider();
			provider.setEnabled(true);
			provider.setApiKeyCiphertext("ciphertext");
			when(apiKeyCipher.decrypt("ciphertext")).thenReturn("fixture-key");
			for (String suffix : new String[] {"/v1", "/v1/chat/completions"}) {
				provider.setBaseUrl("http://127.0.0.1:" + server.getAddress().getPort() + suffix);
				assertEquals(java.util.Arrays.asList("vision-a", "vision-b"), client.listModels(provider));
				assertEquals("Bearer fixture-key", authorization.get());
			}
			provider.setEnabled(false);
			assertThrows(ServiceException.class, () -> client.listModels(provider));
		} finally { server.stop(0); }
	}

	@Test
	void annotationCatalogueRequiresImageInputAndAllowsTextOutput() throws Exception {
		com.sun.net.httpserver.HttpServer server = com.sun.net.httpserver.HttpServer.create(
			new java.net.InetSocketAddress("127.0.0.1", 0), 0);
		server.createContext("/v1/models", exchange -> {
			String catalogue = "{\"data\":["
				+ "{\"id\":\"vision-a\",\"input_modalities\":[\"text\",\"image\"]},"
				+ "{\"id\":\"vision-b\",\"architecture\":{\"input_modalities\":[\"image\"],\"output_modalities\":[\"text\"]}},"
				+ "{\"id\":\"text-only\",\"input_modalities\":[\"text\"],\"output_modalities\":[\"text\"]},"
				+ "{\"id\":\"image-generator\",\"input_modalities\":[\"image\"],\"output_modalities\":[\"image\"]},"
				+ "{\"id\":\"vision-unverified\",\"supported_endpoint_types\":[\"openai\"]},"
				+ "{\"id\":\"contradiction\",\"input_modalities\":[\"image\"],\"architecture\":{\"input_modalities\":[\"text\"]}}]}";
			byte[] body = catalogue.getBytes(StandardCharsets.UTF_8);
			exchange.sendResponseHeaders(200, body.length);
			try (java.io.OutputStream output = exchange.getResponseBody()) { output.write(body); }
		});
		server.start();
		try {
			LlmProvider provider = new LlmProvider();
			provider.setEnabled(true);
			provider.setApiKeyCiphertext("ciphertext");
			provider.setBaseUrl("http://127.0.0.1:" + server.getAddress().getPort() + "/v1");
			when(apiKeyCipher.decrypt("ciphertext")).thenReturn("fixture-key");
			assertEquals(Arrays.asList("vision-a", "vision-b"), client.listAnnotationModels(provider));
			assertEquals(Arrays.asList("vision-a", "vision-b", "text-only", "image-generator", "vision-unverified", "contradiction"),
				client.listModels(provider));
		} finally { server.stop(0); }
	}

	@Test
	void recognisesVerifiedOortCloudModelsWithoutGuessingFromNames() {
		String relay = "https://workup.oortcloudsmart.com:2443/bus/apaas-newapi/v1";
		JSONObject unmarked = JSONUtil.parseObj("{\"supported_endpoint_types\":[\"openai\"]}");
		assertTrue(OpenAiVisionClient.isAnnotationModel(unmarked, "glm-5.3-Flash", relay));
		assertTrue(OpenAiVisionClient.isAnnotationModel(unmarked, "glm-5.4", relay));
		assertTrue(OpenAiVisionClient.isAnnotationModel(unmarked, "qwen3.6-flash", relay));
		assertFalse(OpenAiVisionClient.isAnnotationModel(unmarked, "glm-5.3-Flash-v2", relay));
		assertFalse(OpenAiVisionClient.isAnnotationModel(unmarked, "glm-5.3-Flash", "https://other-provider.example/v1"));
		assertFalse(OpenAiVisionClient.isAnnotationModel(JSONUtil.parseObj("{\"input_modalities\":[\"text\"]}"), "glm-5.3-Flash", relay));
		assertFalse(OpenAiVisionClient.isAnnotationModel(JSONUtil.parseObj("{\"input_modalities\":[\"text\"]}"), "glm-5.4", relay));
	}

	@Test
	void defaultsToCompanyRelayAndVisionModel() {
		assertEquals("https://workup.oortcloudsmart.com:2443/bus/apaas-newapi/v1/chat/completions",
			properties.getBaseUrl());
		assertEquals("qwen3.6-flash", properties.getModelName());
	}

	@Test
	void decryptsPersistedProviderKey() {
		LlmProvider provider = new LlmProvider();
		provider.setApiKeyCiphertext("ciphertext");
		when(apiKeyCipher.decrypt("ciphertext")).thenReturn("provider-key");

		assertEquals("provider-key", client.resolveApiKey(provider));
	}

	@Test
	void parsesStrictDecisionJsonInsideCodeFence() {
		OpenAiVisionClient.VisionDecision result = client.parseDecision(
			"```json\n{\"decision\":\"confirmed\",\"confidence\":0.91,\"reason\":\"存在目标\"}\n```");

		assertEquals("CONFIRMED", result.getDecision());
		assertEquals(0, new BigDecimal("0.91").compareTo(result.getConfidence()));
		assertEquals("存在目标", result.getReason());
	}

	@Test
	void rejectsDecisionOutsideSupportedValues() {
		assertThrows(ServiceException.class, () -> client.parseDecision(
			"{\"decision\":\"maybe\",\"confidence\":0.8,\"reason\":\"unknown\"}"));
	}

	@Test
	void acceptsPlainTextForConnectivityTestWithoutRelaxingFormalReview() {
		OpenAiVisionClient.VisionDecision result = client.parseTestResponse("图片中是默认占位图。 ");

		assertEquals("CONNECTED", result.getDecision());
		assertEquals("图片中是默认占位图。 ", result.getReason());
		assertThrows(ServiceException.class, () -> client.parseDecision("图片中是默认占位图。 "));
	}

	@Test
	void createsOpenAiCompatibleMultimodalRequest() {
		String body = client.requestBody("vision-model", "review", Collections.singletonList(
			"image".getBytes(StandardCharsets.UTF_8)));
		JSONObject json = JSONUtil.parseObj(body);

		assertEquals("vision-model", json.getStr("model"));
		assertEquals(Boolean.FALSE, json.getBool("stream"));
		assertEquals("review", json.getByPath("messages[0].content[0].text"));
		assertTrue(String.valueOf(json.getByPath("messages[0].content[1].image_url.url"))
			.startsWith("data:image/jpeg;base64,"));
		assertEquals("low", json.getByPath("messages[0].content[1].image_url.detail"));
	}

	@Test
	void convertsIndexedPngToRgbJpegBeforeSending() throws Exception {
		BufferedImage indexed = new BufferedImage(4, 4, BufferedImage.TYPE_BYTE_INDEXED);
		ByteArrayOutputStream png = new ByteArrayOutputStream();
		ImageIO.write(indexed, "png", png);

		String body = client.requestBody("vision-model", "review",
			Collections.singletonList(png.toByteArray()));
		JSONObject json = JSONUtil.parseObj(body);

		assertTrue(String.valueOf(json.getByPath("messages[0].content[1].image_url.url"))
			.startsWith("data:image/jpeg;base64,"));
	}
}
