package com.ruoyi.vlstream.test.vlstream.service;

import com.fasterxml.jackson.databind.node.ArrayNode;
import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.vlstream.test.vlstream.pojo.entity.LlmProvider;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import java.util.Collections;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@Tag("dev")
class AssistantTurnPlannerTest {
    private final LlmSystemProviderService providers = mock(LlmSystemProviderService.class);
    private final OpenAiVisionClient model = mock(OpenAiVisionClient.class);
    private final AssistantTurnPlanner planner = new AssistantTurnPlanner(model, providers);
    private final LlmProvider provider = new LlmProvider();

    private AssistantTurnPlanner.Input question() {
        AssistantTurnPlanner.Input input = new AssistantTurnPlanner.Input();
        input.setQuestion("你能干什么？");
        input.setExamples(Collections.singletonList("查看今日告警"));
        return input;
    }

    @Test void modelChoosesOnlyFromTheOfferedWorkflowCatalog() {
        when(providers.requireAuthorized()).thenReturn(provider);
        AssistantTurnPlanner.Input input=question();
        input.setQuestion("先帮我摸摸底，现有图片够不够开训");
        input.setWorkflowTools(Collections.singletonList("检查数据集能否训练"));
        for(String selected:new String[]{"检查数据集能否训练","任意执行"}) {
            ArrayNode calls=VlsAssistantQuery.JSON.createArrayNode();
            calls.addObject().putObject("function").put("name","route_turn").put("arguments",
                "{\"kind\":\"select_workflow\",\"workflowTool\":\""+selected+"\"}");
            when(model.planBusinessQuery(eq(provider),contains("完整语义"),anyString(),contains("检查数据集能否训练"))).thenReturn(calls.toString());
            if(input.getWorkflowTools().contains(selected)) assertEquals(Collections.singletonMap("workflowTool",selected),planner.plan(input));
            else assertThrows(ServiceException.class,()->planner.plan(input));
        }
    }

    @Test void catalogDirectionsReturnOnlyKnownDestinations() {
        when(providers.requireAuthorized()).thenReturn(provider);
        for (String[] item : new String[][]{{"管理物模型的地方在哪儿？","open_thing_model_catalog","thingModel"},
                {"能带我去配协议解析的地方吗？","open_parser_catalog","parser"}}) {
            AssistantTurnPlanner.Input input = question();
            input.setQuestion(item[0]);
            ArrayNode calls = VlsAssistantQuery.JSON.createArrayNode();
            calls.addObject().putObject("function").put("name","route_turn").put("arguments","{\"kind\":\""+item[1]+"\"}");
            when(model.planBusinessQuery(eq(provider),contains("仅给入口"),anyString(),contains(item[1]))).thenReturn(calls.toString());
            assertEquals(Collections.singletonMap("catalogDestination",item[2]),planner.plan(input));
        }
    }

    @Test void reviewOrdinalRequiresThePreviousReviewListAndNeverExecutesADecision() {
        AssistantTurnPlanner.Input input = question();
        input.setQuestion("第二项结果呢？");
        when(providers.requireAuthorized()).thenReturn(provider);
        ArrayNode calls = VlsAssistantQuery.JSON.createArrayNode();
        calls.addObject().putObject("function").put("name","route_turn").put("arguments","{\"kind\":\"review_result\",\"ordinal\":2}");
        when(model.planBusinessQuery(eq(provider),anyString(),anyString(),anyString())).thenReturn(calls.toString());
        assertThrows(ServiceException.class, () -> planner.plan(input));
        input.setPreviousReviewList(true);
        assertEquals(Collections.singletonMap("reviewResultOrdinal","2"),planner.plan(input));
    }

    @Test void applicantsCanReadTheirOwnRequestsWithoutEnteringOwnerApproval() {
        AssistantTurnPlanner.Input input = question();
        input.setQuestion("我之前提交的设备共享申请批下来了吗？");
        when(providers.requireAuthorized()).thenReturn(provider);
        ArrayNode calls = VlsAssistantQuery.JSON.createArrayNode();
        calls.addObject().putObject("function").put("name","route_turn")
            .put("arguments","{\"kind\":\"my_share_requests\"}");
        when(model.planBusinessQuery(eq(provider), contains("申请人"), anyString(), contains("my_share_requests")))
            .thenReturn(calls.toString());
        assertEquals("my_share_requests",planner.plan(input).get("kind"));
    }

    @Test void adviceAboutReportedEventsUsesTheServerDeploymentMode() {
        when(providers.requireAuthorized()).thenReturn(provider);
        checkAdvice("multi","外部处置平台流转");
        checkAdvice("single","由 VLS 工单流程处理");
        checkAdvice("unrecognized","部署模式未确认");
    }

    private void checkAdvice(String mode,String businessFact) {
        org.springframework.test.util.ReflectionTestUtils.setField(planner,"tenantMode",mode);
        AssistantTurnPlanner.Input input=question();
        input.setQuestion("告警转成工单后，我到哪里处理？请只说明。");
        ArrayNode calls=VlsAssistantQuery.JSON.createArrayNode();
        calls.addObject().putObject("function").put("name","route_turn")
            .put("arguments","{\"kind\":\"reply\",\"message\":\"请查看所属环境的工单流程。\"}");
        when(model.planBusinessQuery(eq(provider),contains(businessFact),anyString(),anyString())).thenReturn(calls.toString());
        assertEquals(Collections.singletonMap("answer","请查看所属环境的工单流程。"),planner.plan(input));
        verify(model).planBusinessQuery(eq(provider),contains(businessFact),anyString(),anyString());
    }

    @Test void readOnlyReviewCheckRequiresTheFullLiteralEventReference() {
        when(providers.requireAuthorized()).thenReturn(provider);
        AssistantTurnPlanner.Input input=question();
        input.setQuestion("检查事件 camera-20261008-1 能否视觉复核。只检查条件，不提交。");
        ArrayNode calls=VlsAssistantQuery.JSON.createArrayNode();
        com.fasterxml.jackson.databind.node.ObjectNode fn=calls.addObject().putObject("function").put("name","route_turn");
        when(model.planBusinessQuery(eq(provider),anyString(),anyString(),contains("review_eligibility"))).thenAnswer(i->calls.toString());
        fn.put("arguments","{\"kind\":\"review_eligibility\",\"name\":\"camera-20261008-1\"}");
        assertEquals(Collections.singletonMap("checkReviewEvent","camera-20261008-1"),planner.plan(input));
        fn.put("arguments","{\"kind\":\"review_eligibility\",\"name\":\"camera-20261008\"}");
        assertThrows(ServiceException.class,()->planner.plan(input));
    }

    @Test void openQuestionGetsTheActualModelReply() {
        when(providers.requireAuthorized()).thenReturn(provider);
        ArrayNode calls = VlsAssistantQuery.JSON.createArrayNode();
        calls.addObject().putObject("function").put("name","route_turn")
            .put("arguments","{\"kind\":\"reply\",\"message\":\"我可以帮你查看今日告警。\"}");
        when(model.planBusinessQuery(eq(provider), anyString(), contains("查看今日告警"), contains("route_turn")))
            .thenReturn(calls.toString());
        assertEquals("我可以帮你查看今日告警。", planner.plan(question()).get("answer"));
    }

    @Test void modelOrdinalRequiresAnEventListAndAPositiveInteger() {
        when(providers.requireAuthorized()).thenReturn(provider);
        AssistantTurnPlanner.Input input = question();
        input.setQuestion("第二个当时发生了什么？");
        ArrayNode calls = VlsAssistantQuery.JSON.createArrayNode();
        com.fasterxml.jackson.databind.node.ObjectNode fn = calls.addObject().putObject("function").put("name", "route_turn");
        fn.put("arguments", "{\"kind\":\"event_detail\",\"ordinal\":2}");
        when(model.planBusinessQuery(eq(provider), anyString(), anyString(), contains("event_detail")))
            .thenAnswer(invocation -> calls.toString());
        assertThrows(ServiceException.class, () -> planner.plan(input));
        input.setPreviousEventList(true);
        assertEquals("2", planner.plan(input).get("eventDetailOrdinal"));
        fn.put("arguments", "{\"kind\":\"event_detail\",\"ordinal\":0}");
        assertThrows(ServiceException.class, () -> planner.plan(input));
    }

    @Test void reviewEligibilityByOrdinalRequiresTheDisplayedEventList() {
        when(providers.requireAuthorized()).thenReturn(provider);
        AssistantTurnPlanner.Input input = question();
        input.setQuestion("第二条具备视觉复核的条件吗？先别提交");
        ArrayNode calls = VlsAssistantQuery.JSON.createArrayNode();
        com.fasterxml.jackson.databind.node.ObjectNode fn = calls.addObject().putObject("function").put("name", "route_turn");
        fn.put("arguments", "{\"kind\":\"event_review_check\",\"ordinal\":2}");
        when(model.planBusinessQuery(eq(provider), anyString(), anyString(), anyString())).thenAnswer(i -> calls.toString());
        assertThrows(ServiceException.class, () -> planner.plan(input));
        input.setPreviousEventList(true);
        assertEquals("2", planner.plan(input).get("eventReviewCheckOrdinal"));
        fn.put("arguments", "{\"kind\":\"event_review_check\",\"ordinal\":0}");
        assertThrows(ServiceException.class, () -> planner.plan(input));
    }

    @Test void inferredDatasetTypeIsKeptOnlyWhenTheUserExplicitlyRequestsIt() {
        when(providers.requireAuthorized()).thenReturn(provider);
        AssistantTurnPlanner.Input input = question();
        ArrayNode calls = VlsAssistantQuery.JSON.createArrayNode();
        calls.addObject().putObject("function").put("name","route_turn")
            .put("arguments","{\"kind\":\"ask_dataset_name\",\"annotationType\":\"语义分割\"}");
        when(model.planBusinessQuery(eq(provider),anyString(),anyString(),contains("annotationType"))).thenReturn(calls.toString());
        input.setQuestion("新建语义分割数据集");
        assertEquals("语义分割",planner.plan(input).get("annotationType"));
        input.setQuestion("新建一个数据集");
        assertNull(planner.plan(input).get("annotationType"));
        input.setQuestion("建个数据集，不要语义分割");
        assertNull(planner.plan(input).get("annotationType"));
    }

    @Test void retriesOnlyLengthTruncationAndDoesNotExecuteAPartialPlan() {
        when(providers.requireAuthorized()).thenReturn(provider);
        when(model.planBusinessQuery(eq(provider),anyString(),anyString(),anyString()))
            .thenThrow(new ServiceException(OpenAiVisionClient.TOOL_PLAN_LENGTH_LIMIT,422))
            .thenThrow(new ServiceException("模型输出被过滤"));
        ArrayNode calls=VlsAssistantQuery.JSON.createArrayNode();
        calls.addObject().putObject("function").put("name","route_turn").put("arguments","{\"kind\":\"reply\",\"message\":\"可以帮你查询告警\"}");
        when(model.planBusinessQuery(eq(provider),anyString(),anyString(),anyString(),eq(true),eq(false))).thenReturn(calls.toString());
        assertEquals("可以帮你查询告警",planner.plan(question()).get("answer"));
        assertThrows(ServiceException.class,()->planner.plan(question()));
        verify(model,times(1)).planBusinessQuery(eq(provider),anyString(),anyString(),anyString(),eq(true),eq(false));
    }

    @Test void absentPlanDoesNotFallThroughToBusinessExecution() {
        when(providers.requireAuthorized()).thenReturn(provider);
        when(model.planBusinessQuery(eq(provider), anyString(), anyString(), anyString())).thenReturn("[]");
        assertThrows(ServiceException.class, () -> planner.plan(question()));
    }

    @Test void capabilityQuestionWhileNamingUsesVisibleExamplesAndCannotCreateAnything() {
        when(providers.requireAuthorized()).thenReturn(provider);
        for (String pending : new String[]{"dataset_name","category_name"}) {
            AssistantTurnPlanner.Input input=question();
            input.setPendingField(pending);
            ArrayNode calls=VlsAssistantQuery.JSON.createArrayNode();
            com.fasterxml.jackson.databind.node.ObjectNode fn=calls.addObject().putObject("function");
            fn.put("name","interpret_"+pending).put("arguments","{\"name\":\"\",\"message\":\"可以查看今日告警。\"}");
            when(model.planBusinessQuery(eq(provider),anyString(),contains("查看今日告警"),contains("message"),eq(true),eq(false))).thenAnswer(i -> calls.toString());
            assertEquals(Collections.singletonMap("answer","可以查看今日告警。"),planner.plan(input));
            fn.put("arguments","{\"name\":\"你能干什么\",\"message\":\"可以查看今日告警。\"}");
            assertThrows(ServiceException.class,()->planner.plan(input));
        }
    }

    @Test void displayRelayListBreaksButKeepLiteralBackslashesInNames() {
        assertEquals("可用功能\n1. 查询\n2. 打开\n继续", AssistantTurnPlanner.readableReply("可用功能\\n\\n1. 查询\\n2. 打开\\n\\n继续"));
        assertEquals("C:\\night\\notes", AssistantTurnPlanner.readableReply("C:\\night\\notes"));
    }
    @Test void completedFieldUsesOnlyTheNameInTheCurrentReply() {
        AssistantTurnPlanner.Input input=question();
        input.setPendingField("category_name");
        input.setQuestion("就叫夜巡");
        when(providers.requireAuthorized()).thenReturn(provider);
        ArrayNode calls=VlsAssistantQuery.JSON.createArrayNode();
        calls.addObject().putObject("function").put("name","interpret_category_name")
            .put("arguments","{\"kind\":\"supply_category_name\",\"name\":\"夜巡\"}");
        when(model.planBusinessQuery(eq(provider),anyString(),contains("就叫夜巡"),contains("interpret_category_name"),eq(true),eq(false)))
            .thenReturn(calls.toString());
        assertEquals("夜巡",planner.plan(input).get("categoryName"));
    }
    @Test void aReferencedDatasetNeedsTheExactCandidateAndCurrentType() {
        when(providers.requireAuthorized()).thenReturn(provider);
        AssistantTurnPlanner.Input input = question();
        input.setPreviousDatasetName("车间演示");
        input.setQuestion("就用上条名字创建目标检测数据集");
        ArrayNode calls = VlsAssistantQuery.JSON.createArrayNode();
        com.fasterxml.jackson.databind.node.ObjectNode fn = calls.addObject().putObject("function").put("name","route_turn");
        com.fasterxml.jackson.databind.node.ObjectNode args = VlsAssistantQuery.JSON.createObjectNode()
            .put("kind","use_previous_dataset_name").put("name","车间演示").put("annotationType","目标检测");
        when(model.planBusinessQuery(eq(provider),anyString(),anyString(),contains("use_previous_dataset_name")))
            .thenAnswer(call -> {fn.put("arguments",args.toString()); return calls.toString();});
        assertEquals("车间演示",planner.plan(input).get("name"));
        args.put("name","助手举的例子");
        assertNull(planner.plan(input).get("name"));
        args.put("name","车间演示");
        input.setQuestion("先别创建目标检测数据集");
        assertNull(planner.plan(input).get("name"));
        input.setQuestion("查询上次提到的目标检测数据集");
        assertNull(planner.plan(input).get("name"));
        input.setQuestion("沿用名字，但类型待定");
        assertNull(planner.plan(input).get("name"));
    }

    @Test void contextualEditOnlyOffersADraftInASupportedVisibleView() {
        when(providers.requireAuthorized()).thenReturn(provider);
        AssistantTurnPlanner.Input input=question();
        input.setQuestion("保留园区，加一个二层剖面");
        input.setActiveSceneMode("bim");
        ArrayNode calls=VlsAssistantQuery.JSON.createArrayNode();
        calls.addObject().putObject("function").put("name","route_turn").put("arguments","{\"kind\":\"edit_visible_scene\"}");
        when(model.planBusinessQuery(eq(provider),anyString(),anyString(),anyString())).thenReturn(calls.toString());
        assertEquals("edit_visible_scene",planner.plan(input).get("kind"));
        input.setActiveSceneMode(null);
        assertThrows(ServiceException.class,()->planner.plan(input));
        input.setActiveSceneMode("map");
        assertThrows(ServiceException.class,()->planner.plan(input));
    }

    @Test void historicalTransferLookupRequiresAnOrderReference() {
        when(providers.requireAuthorized()).thenReturn(provider);
        AssistantTurnPlanner.Input input=question();
        input.setOrderHistoryCandidate("W1");
        ArrayNode calls=VlsAssistantQuery.JSON.createArrayNode();
        calls.addObject().putObject("function").put("name","route_turn").put("arguments","{\"kind\":\"order_transfer_history\"}");
        when(model.planBusinessQuery(eq(provider),anyString(),anyString(),anyString())).thenReturn(calls.toString());
        assertEquals("order_transfer_history",planner.plan(input).get("kind"));
        input.setOrderHistoryCandidate(null);
        assertThrows(ServiceException.class,()->planner.plan(input));
    }

    @Test void revokedAuthorizationMakesNoModelRequest() {
        when(providers.requireAuthorized()).thenThrow(new ServiceException("已撤销授权"));
        assertThrows(ServiceException.class, () -> planner.plan(question()));
        verifyNoInteractions(model);
    }
}
