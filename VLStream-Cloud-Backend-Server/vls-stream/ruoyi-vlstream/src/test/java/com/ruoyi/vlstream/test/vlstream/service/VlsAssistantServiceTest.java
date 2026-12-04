package com.ruoyi.vlstream.test.vlstream.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.vlstream.test.vlstream.pojo.entity.LlmProvider;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Collections;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@Tag("dev")
class VlsAssistantServiceTest {
    @Test void directDirectoryQuestionsUseTheOriginalDataSourceWithoutRequiringAModel() {
        when(tools.execute("session_identity", "all")).thenReturn("当前账号");
        when(tools.execute("cloud_task_list", "all")).thenReturn("当前任务 3");
        when(tools.execute("review_task_list", "all")).thenReturn("当前复核 1");
        assertEquals("当前账号", assistant.query(request("我是谁？")).getAnswer());
        assertEquals("当前任务 3", assistant.query(request("列出我的智能编排任务")).getAnswer());
        assertEquals("当前复核 1", assistant.query(request("查看视觉复核队列")).getAnswer());
        verifyNoInteractions(providers, client);
    }
    private final VlsAssistantDataTools tools = mock(VlsAssistantDataTools.class);
    private final LlmSystemProviderService providers = mock(LlmSystemProviderService.class);
    private final OpenAiVisionClient client = mock(OpenAiVisionClient.class);
    private final LlmProvider provider = new LlmProvider();
    private final VlsAssistantService assistant = new VlsAssistantService(tools, providers, client);

    @Test
    void floatingLauncherExamplesUseTheVisibleDeviceStatusWithoutAModel() {
        when(tools.execute("device_stats", "online")).thenReturn("在线 4 台");
        when(tools.execute("device_stats", "offline")).thenReturn("离线 3 台");
        when(tools.execute("training_stats", "all")).thenReturn("训练任务 2 项");
        when(tools.execute("authorized_menu_list", "all")).thenReturn("工作台");
        assertEquals("在线 4 台", assistant.query(request("现在有多少台设备在线？")).getAnswer());
        assertEquals("在线 4 台", assistant.query(request("How many devices are online?")).getAnswer());
        assertEquals("离线 3 台", assistant.query(request("目前有几台摄像机处于离线状态？")).getAnswer());
        assertEquals("训练任务 2 项", assistant.query(request("How many training jobs are there?")).getAnswer());
        assertEquals("工作台", assistant.query(request("Which features can I access?")).getAnswer());
        verifyNoInteractions(providers, client);
    }

    @Test
    void questionsAndScopedFollowupsReadAgainWithoutNeedingAModel() {
        when(tools.execute("device_stats", "all")).thenReturn("8 台", "9 台");
        when(tools.execute("device_list", "offline")).thenReturn("设备 A");
        when(tools.execute("event_list", "today_offline")).thenReturn("今日 1 起");
        assertEquals("8 台", assistant.query(request("我有多少设备？")).getAnswer());
        assertEquals("9 台", assistant.query(request("我有多少设备？")).getAnswer());
        assertEquals("设备 A", assistant.query(request("其中哪些离线？", "我有多少设备？")).getAnswer());
        VlsAssistantService.Answer joined = assistant.query(request("这些设备今天报过哪些警？", "我有多少设备？", "其中哪些离线？"));
        assertEquals("今日 1 起", joined.getAnswer());
        assertEquals(2, joined.getSources().size());
        verifyNoInteractions(providers, client);
    }

    @Test
    void asksTheRealChatProtocolForToolsAndRendersOnlyBusinessEvidence() throws Exception {
        HttpServer gateway = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        AtomicReference<JsonNode> payload = new AtomicReference<>();
        gateway.createContext("/v1/chat/completions", exchange -> {
            payload.set(VlsAssistantQuery.JSON.readTree(exchange.getRequestBody()));
            ObjectNode response = VlsAssistantQuery.JSON.createObjectNode();
            ObjectNode choice = response.putArray("choices").addObject().put("finish_reason", "tool_calls");
            ObjectNode message = choice.putObject("message").put("role", "assistant").put("content", "invented 999");
            message.set("tool_calls", VlsAssistantQuery.JSON.readTree(calls(query("device_stats", "offline"), query("dataset_stats", "all"))));
            byte[] bytes = response.toString().getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        gateway.start();
        try {
            provider.setBaseUrl("http://127.0.0.1:" + gateway.getAddress().getPort() + "/v1");
            provider.setApiKeyCiphertext("encrypted-fixture");
            provider.setModelName("local-fixture");
            when(providers.requireAuthorized()).thenReturn(provider);
            LlmApiKeyCipher key = mock(LlmApiKeyCipher.class);
            when(key.decrypt("encrypted-fixture")).thenReturn("fixture");
            when(tools.execute("device_stats", "offline")).thenReturn("离线 2 台");
            when(tools.execute("dataset_stats", "all")).thenReturn("共 3 个数据集");
            VlsAssistantService service = new VlsAssistantService(tools, providers, new OpenAiVisionClient(key));
            VlsAssistantService.Answer answer = service.query(request("我想一起了解离线摄像头和数据集的数量"));
            assertEquals("离线 2 台\n\n共 3 个数据集", answer.getAnswer());
            assertEquals(Arrays.asList("device_stats", "dataset_stats"), answer.getTools());
            assertEquals("query_vls_data", payload.get().at("/tools/0/function/name").asText());
            assertFalse(payload.get().toString().contains("encrypted-fixture"));
        } finally {
            gateway.stop(0);
        }
    }

    @Test
    void declinesWhenThePlannerDropsExplicitTimeOrNameFilters() {
        plan(calls(query("device_stats", "all")));
        assertTrue(assistant.query(request("昨天有多少台设备在线？")).getTools().isEmpty());
        assertTrue(assistant.query(request("上个月共有多少台设备？")).getTools().isEmpty());
        assertTrue(assistant.query(request("名称包含大门的设备有多少台？")).getTools().isEmpty());
        assertTrue(assistant.query(request("A栋有多少台设备？")).getTools().isEmpty());
        assertTrue(assistant.query(request("设备和数据集各有多少？")).getTools().isEmpty());
        plan(calls(query("event_stats", "yesterday")));
        assertTrue(assistant.query(request("今天和昨天各有多少告警？")).getTools().isEmpty());
        verifyNoInteractions(tools);
    }

    @Test
    void rejectsUnrepresentableLocationNegationAndOmittedAdministrativeDomains() {
        plan(calls(query("event_list", "today_offline")));
        assertTrue(assistant.query(request("今天没有告警的离线设备有哪些？")).getTools().isEmpty());
        assertTrue(assistant.query(request("哪些离线设备今天没报过警？")).getTools().isEmpty());
        plan(calls(query("device_list", "offline").put("keyword", "杭州")));
        assertTrue(assistant.query(request("杭州的离线设备有哪些？")).getTools().isEmpty());
        plan(calls(query("device_stats", "online")));
        assertTrue(assistant.query(request("A区域在线摄像头有几个？")).getTools().isEmpty());
        plan(calls(query("user_count", "all")));
        assertTrue(assistant.query(request("用户和部门分别有多少？")).getTools().isEmpty());
        verifyNoInteractions(tools);
    }

    @Test
    void onboardingPurposeDoesNotAddEquipmentToCatalogRequest() {
        plan(calls(query("platform_thing_models","all"),query("platform_parsers","all")));
        when(tools.execute("platform_thing_models","all")).thenReturn("物模型目录");
        when(tools.execute("platform_parsers","all")).thenReturn("解析器目录");
        assertEquals(2,assistant.query(request("我准备接入一种新设备，帮我分别列出我在平台能力中心能看到的物模型和协议解析器。")).getTools().size());
        assertTrue(assistant.query(request("分别列出设备、物模型和协议解析器")).getTools().isEmpty());
        plan(calls(query("platform_parsers","all")));
        assertTrue(assistant.query(request("我准备接入一种新设备，帮我分别列出物模型和协议解析器")).getTools().isEmpty());
    }

    @Test
    void preservesLiteralNamesAuthorizedScopeAndPositiveEventExistence() {
        plan(calls(query("device_list", "offline").put("keyword", "杭州")));
        when(tools.execute("device_list", "offline", "杭州")).thenReturn("杭州一号");
        assertEquals("杭州一号", assistant.query(request("列出名称包含杭州的离线设备")).getAnswer());
        plan(calls(query("device_list", "offline")));
        when(tools.execute("device_list", "offline")).thenReturn("离线 2 台");
        assertEquals("离线 2 台", assistant.query(request("请帮我查一下当前租户下的离线设备")).getAnswer());
        plan(calls(query("event_stats", "today_offline")));
        when(tools.execute("event_stats", "today_offline")).thenReturn("今日 0 起");
        assertEquals("今日 0 起", assistant.query(request("这些离线设备今天有没有告警？")).getAnswer());
    }

    @Test
    void literalKeywordMustBeInTheQuestionOrConversation() {
        plan(calls(query("device_list", "online").put("keyword", "北门")));
        when(tools.execute("device_list", "online", "北门")).thenReturn("北门摄像机");
        assertEquals("北门摄像机", assistant.query(request("名称包含北门的在线设备有哪些？")).getAnswer());
        assertTrue(assistant.query(request("查名称包含东门的在线设备")).getTools().isEmpty());
        assertTrue(assistant.query(request("查名称包含东门的在线设备", "查名称包含北门的设备")).getTools().isEmpty());
    }

    @Test
    void refusesInvalidPlansBeforeRunningAnyQuery() {
        for (String raw : Arrays.asList(
            calls(query("device_stats", "all"), query("delete_device", "all")),
            calls(query("device_stats", "today")),
            calls(query("dataset_stats", "all").put("tenant", "other")),
            calls(query("event_list", "all").put("keyword", "北门")),
            calls(query("open_scene_editor", "bim"), query("user_count", "all")),
            "not json")) {
            plan(raw);
            assertThrows(ServiceException.class, () -> assistant.query(request("给我一份业务概览")));
        }
        verifyNoInteractions(tools);
    }

    @Test
    void scenesReturnOnlyUserInvokedEditorHandoff() {
        plan(calls(query("open_scene_editor", "bim")));
        VlsAssistantService.Answer reply = assistant.query(request("在园区三维图加一栋楼"));
        assertEquals("edit_scene", reply.getAction());
        assertEquals("bim", reply.getSceneMode());
        assertTrue(reply.getSources().isEmpty());
        verifyNoInteractions(tools);
    }

    @Test
    void colloquialRequestsCanSuggestOrderedWorkflowsWithoutExecutingThem() {
        plan(calls(query("guide_workflow", "导入本地文件"), query("guide_workflow", "生成训练包")));
        VlsAssistantService.Answer reply = assistant.query(request("我有一份图片压缩包，希望把这些样本准备好用来训练"));
        assertEquals("guide_workflow", reply.getAction());
        assertEquals(Arrays.asList("导入本地文件", "生成训练包"), reply.getWorkflowStarts());
        assertTrue(reply.getTools().isEmpty());
        verifyNoInteractions(tools);
        plan(calls(query("guide_workflow","直接扣费")));
        assertThrows(ServiceException.class, () -> assistant.query(request("帮我准备一下")));
    }

    @Test
    void datasetSuggestionsReturnNativeWorkflowStartsWithoutExecutingOperations() {
        for (String entry : Arrays.asList("视频切图", "查看视频切图记录", "重试导入任务", "抽检样本", "检查样本质量", "查看待审核样本",
                "查看大模型标注的待审候选", "查看智能标注待审候选")) {
            plan(calls(query("guide_workflow", entry)));
            VlsAssistantService.Answer answer = assistant.query(request("帮我处理一下这组素材"));
            assertEquals("guide_workflow", answer.getAction());
            assertEquals(Collections.singletonList(entry), answer.getWorkflowStarts());
            assertTrue(answer.getTools().isEmpty());
        }
        verifyNoInteractions(tools);
    }

    @Test
    void localModelImportAcceptsOnlyTheParameterFreeCatalogEntry() {
        String entry = "导入已有模型";
        assertTrue(VlsAssistantQuery.functionSchema().contains(entry));
        plan(calls(query("guide_workflow", entry)));
        VlsAssistantService.Answer reply = assistant.query(request("把手头的 PT 和类别文件放进模型库"));
        assertEquals("guide_workflow", reply.getAction());
        assertEquals(Collections.singletonList(entry), reply.getWorkflowStarts());
        assertTrue(reply.getTools().isEmpty());
        plan(calls(query("guide_workflow", entry).put("keyword", "classes.yaml")));
        assertThrows(ServiceException.class, () -> assistant.query(request("导入已有模型")));
        plan(calls(query("guide_workflow", "确认上传模型")));
        assertThrows(ServiceException.class, () -> assistant.query(request("导入已有模型")));
        verifyNoInteractions(tools);
    }

    @Test
    void partialFailureIdentifiesMissingSourceWithoutReturningExceptionsAsFacts() {
        plan(calls(query("event_stats", "today"), query("algorithm_stats", "all")));
        when(tools.execute("event_stats", "today")).thenThrow(new IllegalStateException("private upstream details"));
        when(tools.execute("algorithm_stats", "all")).thenReturn("共 3 个算法");
        VlsAssistantService.Answer result = assistant.query(request("今日告警和算法库存各有多少？"));
        assertEquals(Collections.singletonList("algorithm_stats"), result.getTools());
        assertTrue(result.getAnswer().contains("VLS 事件管理：这次未能取得完整数据"));
        assertFalse(result.getAnswer().contains("private"));
    }

    @Test
    void rejectsOversizedHistoryBeforePlanningAndPreservesPermissionDenial() {
        assertThrows(ServiceException.class, () -> assistant.query(request("测试", "1","2","3","4","5","6","7")));
        when(tools.execute("device_stats", "all")).thenThrow(new ServiceException("private detail", 403));
        ServiceException denied = assertThrows(ServiceException.class, () -> assistant.query(request("我有多少设备？")));
        assertEquals(Integer.valueOf(403), denied.getCode());
        assertFalse(denied.getMessage().contains("private"));
        verifyNoInteractions(client, providers);
    }

    @Test void unsupportedDurationDoesNotReturnAnEventCountOrClaimBusinessEvidence() {
        plan(calls(query("clarify_query","event_duration")));
        VlsAssistantService.Answer result=assistant.query(request("今天告警的平均处理时长是多少"));
        assertTrue(result.getAnswer().contains("办结时间"));
        assertTrue(result.getSources().isEmpty());
        assertTrue(result.getTools().isEmpty());
        verifyNoInteractions(tools);
        plan(calls(query("event_stats","today")));
        assertTrue(assistant.query(request("今天告警的平均处理时长是多少")).getTools().isEmpty());
        verifyNoInteractions(tools);
    }

    @Test void malformedQueryPlanCanRecoverBeforeReadingAnyData() {
        plan(calls(query("work_order_count", "awaiting_signature")));
        when(client.planBusinessQuery(eq(provider), contains("重新选择查询"), anyString(), anyString(), eq(true), eq(false)))
            .thenReturn(calls(query("work_order_count", "claimable")));
        when(tools.execute("work_order_count", "claimable")).thenReturn("我可签收的工单共 2 条。");
        VlsAssistantService.Request input = request("我有多少条待签收工单？");
        input.setModelPlannedQuery(true);
        assertEquals("我可签收的工单共 2 条。", assistant.query(input).getAnswer());
        verify(tools).execute("work_order_count","claimable");
        verifyNoMoreInteractions(tools);
    }

    private void plan(String raw) {
        when(providers.requireAuthorized()).thenReturn(provider);
        when(client.planBusinessQuery(eq(provider), anyString(), anyString(), anyString())).thenReturn(raw);
    }

    private static VlsAssistantService.Request request(String question, String... history) {
        VlsAssistantService.Request request = new VlsAssistantService.Request();
        request.setQuestion(question);
        request.setHistory(Arrays.asList(history));
        return request;
    }

    private static ObjectNode query(String name, String scope) {
        return VlsAssistantQuery.JSON.createObjectNode().put("tool", name).put("scope", scope);
    }

    private static String calls(ObjectNode... queries) {
        ObjectNode args = VlsAssistantQuery.JSON.createObjectNode();
        ArrayNode items = args.putArray("queries");
        for (ObjectNode query : queries) items.add(query);
        ArrayNode calls = VlsAssistantQuery.JSON.createArrayNode();
        calls.addObject().put("type", "function").putObject("function")
            .put("name", "query_vls_data").put("arguments", args.toString());
        return calls.toString();
    }
}
