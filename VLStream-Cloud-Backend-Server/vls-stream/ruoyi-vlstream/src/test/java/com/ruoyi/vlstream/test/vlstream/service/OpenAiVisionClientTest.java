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
