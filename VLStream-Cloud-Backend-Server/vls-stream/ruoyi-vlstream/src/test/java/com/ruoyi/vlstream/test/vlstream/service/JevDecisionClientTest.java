package com.ruoyi.vlstream.test.vlstream.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.vlstream.test.vlstream.pojo.entity.LlmProvider;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@Tag("dev")
class JevDecisionClientTest {
    private final ObjectMapper json = new ObjectMapper();

    @Test void identifiesTheModelIdAndNormalizesOnlySystemOne() {
        for (String id : new String[]{"jev-1.14.0", "Jev-1.16.0", "jev-latest", "jev-preview", "typesafe-ai/jev", "typesafe/jev-1.14"})
            assertTrue(JevDecisionClient.isModel(id));
        for (String name : new String[]{"Jev决策式模型", "fast-jev", "jev-gpt", "gpt-4o", "jev-1x14x0", "unsafe/jev-1.14.0"})
            assertFalse(JevDecisionClient.isModel(name));
        assertEquals("https://jevmodel.org/v1", JevDecisionClient.apiBase("https://jevmodel.org/v1/systemone/"));
        assertEquals("https://api.typesafe.ai/v1", JevDecisionClient.apiBase("https://api.typesafe.ai/"));
        assertThrows(ServiceException.class, () -> JevDecisionClient.apiBase("https://example.org/v1/chat/completions"));
        assertThrows(ServiceException.class, () -> JevDecisionClient.apiBase("https://user@example.org/v1"));
        assertThrows(ServiceException.class, () -> JevDecisionClient.apiBase("https://example.org/v1?path=test"));
    }

    @Test void sendsTheActualFrameByReferenceAndAllPreviousDecisions() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        AtomicReference<JsonNode> received = new AtomicReference<>();
        server.createContext("/v1/systemone", exchange -> {
            try {
                if (!"POST".equals(exchange.getRequestMethod()) || !"Bearer test-only".equals(exchange.getRequestHeaders().getFirst("Authorization"))
                        || !"/v1/systemone".equals(exchange.getRequestURI().getPath())) {
                    exchange.sendResponseHeaders(400, -1);
                    return;
                }
                received.set(json.readTree(exchange.getRequestBody()));
                byte[] body = "{\"model\":\"jev-1.14.0\",\"answers\":{\"hit\":{\"type\":\"noul\",\"noul\":0.98}}}".getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(200, body.length);
                exchange.getResponseBody().write(body);
            } finally { exchange.close(); }
        });
        server.start();
        try {
            LlmProvider provider = new LlmProvider();
            provider.setBaseUrl("http://127.0.0.1:" + server.getAddress().getPort() + "/v1/systemone");
            provider.setModelName("jev-1.14.0");
            provider.setEnabled(true);
            provider.setApiKeyCiphertext("encrypted");
            LlmApiKeyCipher cipher = mock(LlmApiKeyCipher.class);
            when(cipher.decrypt("encrypted")).thenReturn("test-only");
            JevDecisionClient service = new JevDecisionClient(new OpenAiVisionClient(cipher), json);
            assertEquals(new BigDecimal("0.98"), service.test(provider, "红色正方形").getConfidence());
            JsonNode body = received.get();
            assertEquals("noul", body.at("/questions/hit/type").asText());
            assertTrue(body.at("/questions/hit/instructions").asText().contains("红色正方形"));
            assertTrue(body.at("/state/previous/0/hit").asBoolean());
            JsonNode asset = body.path("assets").path(body.at("/state/currentFrame").asText());
            assertEquals("jpg", asset.path("format").asText());
            byte[] image = Base64.getDecoder().decode(asset.path("data_base64").asText());
            BufferedImage sample = ImageIO.read(new ByteArrayInputStream(image));
            assertTrue(sample.getWidth() >= 256 && sample.getHeight() >= 256);
            assertTrue((sample.getRGB(sample.getWidth()/2, sample.getHeight()/2) & 0xFF) < 10);
            JsonNode all = json.readTree("[{\"kind\":\"SMALL\",\"hit\":false},{\"kind\":\"VISION\",\"hit\":true}]");
            service.decide(provider, "有人经过", image, all);
            assertEquals(all, received.get().at("/state/previous"));
            assertFalse(received.get().toString().contains("test-only"));
            service.decide(provider, "首步决策", image, json.createArrayNode());
            assertEquals(0, received.get().at("/state/previous").size());
            assertEquals(1, received.get().path("assets").size());
        } finally { server.stop(0); }
    }

    @Test void constrainsBothImageSidesEvenForSmallFiles() throws Exception {
        for (int[] size : new int[][]{{320, 240}, {1920, 1080}, {120, 3000}, {3000, 128}, {720, 1280}}) {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            ImageIO.write(new BufferedImage(size[0], size[1], BufferedImage.TYPE_INT_RGB), "jpeg", bytes);
            byte[] source = bytes.toByteArray();
            byte[] prepared = JevDecisionClient.prepareImage(source);
            BufferedImage result = ImageIO.read(new ByteArrayInputStream(prepared));
            assertTrue(Math.min(result.getWidth(), result.getHeight()) >= 256);
            assertTrue(Math.max(result.getWidth(), result.getHeight()) <= 1568);
            if (size[0] == 720) assertSame(source, prepared);
        }
        assertThrows(ServiceException.class, () -> JevDecisionClient.prepareImage(new byte[]{0, 1, 2}));
    }

    @Test void rejectsWrongModelMalformedOrOutOfRangeResults() throws Exception {
        JsonNode reply = json.readTree("{\"model\":\"jev-1.14.0\",\"answers\":{\"hit\":{\"type\":\"noul\",\"noul\":0.21}}}");
        assertEquals("REJECTED", JevDecisionClient.parse("jev-latest", reply).getDecision());
        assertThrows(ServiceException.class, () -> JevDecisionClient.parse("jev-1.13.0", reply));
        for (String value : new String[]{"null", "\"0.9\"", "-0.1", "1.01", "true", "{}"}) {
            JsonNode invalid = json.readTree(reply.toString().replace("0.21", value));
            assertThrows(ServiceException.class, () -> JevDecisionClient.parse("jev-1.14.0", invalid));
        }
        assertThrows(ServiceException.class, () -> JevDecisionClient.parse("jev", json.readTree("{}")));
    }
}
