package com.ruoyi.vlstream.test.vlstream.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.vlstream.test.vlstream.pojo.entity.LlmProvider;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.util.Arrays;
import java.util.Collections;
import java.util.concurrent.atomic.AtomicReference;

import static com.ruoyi.vlstream.test.vlstream.service.VlsAssistantQuery.JSON;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@Tag("dev")
class VlsAssistantPagePlannerTest {
    private final AtomicReference<JsonNode> sent = new AtomicReference<>();
    private final AtomicReference<String> arguments = new AtomicReference<>();
    private final VlsAssistantPagePlanner.Input input = new VlsAssistantPagePlanner.Input();
    private HttpServer relay;
    private VlsAssistantPagePlanner planner;

    @BeforeEach
    void setUp() throws IOException {
        relay = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        relay.createContext("/v1/chat/completions", exchange -> {
            sent.set(JSON.readTree(exchange.getRequestBody()));
            ObjectNode response = JSON.createObjectNode();
            ObjectNode choice = response.putArray("choices").addObject().put("finish_reason", "tool_calls");
            choice.putObject("message").put("reasoning_content", "internal")
                .putArray("tool_calls").addObject().putObject("function")
                .put("name", "propose_page_step").put("arguments", arguments.get());
            byte[] body = JSON.writeValueAsBytes(response);
            exchange.sendResponseHeaders(200, body.length);
            try (OutputStream out = exchange.getResponseBody()) { out.write(body); }
        });
        relay.start();
        LlmProvider provider = new LlmProvider();
        provider.setApiKeyCiphertext("ciphertext");
        provider.setBaseUrl("http://127.0.0.1:" + relay.getAddress().getPort() + "/v1");
        provider.setModelName("selected");
        LlmSystemProviderService providers = mock(LlmSystemProviderService.class);
        when(providers.requireAuthorized()).thenReturn(provider);
        LlmApiKeyCipher cipher = mock(LlmApiKeyCipher.class);
        when(cipher.decrypt("ciphertext")).thenReturn("fixture");
        planner = new VlsAssistantPagePlanner(providers, new OpenAiVisionClient(cipher));
        input.setQuestion("创建巡检任务");
        input.setPage("任务");
        input.setButtons(Collections.singletonList("创建"));
        input.setFields(Collections.singletonList("区域"));
        input.setRequired(Collections.singletonList("区域"));
        input.setChoices(Collections.singletonMap("区域", Arrays.asList("东门", "西门")));
    }

    @AfterEach
    void stop() { relay.stop(0); }

    @Test
    void usesClarificationAsDataAndRejectsValuesFromPageHistoryAlone() {
        arguments.set(JSON.createObjectNode().put("kind", "ask").put("label", "巡检东门还是西门？").toString());
        assertEquals("ask", planner.plan(input).getKind());
        input.setHistory(Collections.singletonList("询问区域：东门还是西门？"));
        arguments.set(JSON.createObjectNode().put("kind", "fill").put("label", "区域").put("value", "东门").toString());
        assertNull(planner.plan(input));
        input.setReplies(Collections.singletonList("东门"));
        assertEquals("东门", planner.plan(input).getValue());
        input.setChoices(Collections.singletonMap("区域", Collections.singletonList("西门")));
        assertNull(planner.plan(input));
    }

    @Test
    void enhancedPlanningUsesSelectedModelAndOnlyRequestsAnAdvertisedEffort() {
        arguments.set(JSON.createObjectNode().put("kind", "stop").put("label", "等待设备回执").toString());
        input.setHighReasoningModels(Arrays.asList("selected", "other"));
        assertEquals("stop", planner.plan(input).getKind());
        assertFalse(sent.get().has("reasoning_effort"));
        assertEquals(2048, sent.get().path("max_tokens").asInt());
        input.setDeepReasoning(true);
        planner.plan(input);
        assertEquals("high", sent.get().path("reasoning_effort").asText());
        assertEquals("selected", sent.get().path("model").asText());
        assertFalse(sent.get().path("messages").toString().contains("other"));
        assertEquals(8192, sent.get().path("max_tokens").asInt());
        input.setHighReasoningModels(Collections.singletonList("other"));
        planner.plan(input);
        assertFalse(sent.get().has("reasoning_effort"));
    }

    @Test
    void requiresTheSuppliedRowIdentifierAndRejectsUnrelatedChoiceFields() {
        arguments.set(JSON.createObjectNode().put("kind", "click").put("label", "创建").put("row", "A区").toString());
        assertNull(planner.plan(input));
        input.setReplies(Collections.singletonList("对A区执行"));
        assertEquals("A区", planner.plan(input).getRow());
        input.setRequired(Collections.singletonList("不在页面"));
        sent.set(null);
        assertThrows(ServiceException.class, () -> planner.plan(input));
        assertNull(sent.get());
    }
}
