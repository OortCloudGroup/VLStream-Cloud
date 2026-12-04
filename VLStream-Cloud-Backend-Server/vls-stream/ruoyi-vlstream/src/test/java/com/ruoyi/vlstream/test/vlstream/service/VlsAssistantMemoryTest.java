package com.ruoyi.vlstream.test.vlstream.service;

import com.ruoyi.common.exception.ServiceException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.ruoyi.vlstream.test.vlstream.controller.VlsAssistantMemoryController;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@Tag("dev")
class VlsAssistantMemoryTest {
    private VlsAssistantMemory.Turn turn(String question, String tool, String... ids) {
        VlsAssistantMemory.Turn result = new VlsAssistantMemory.Turn();
        result.setQuestion(question);
        result.setRequestId(UUID.randomUUID().toString());
        result.setTools(Collections.singletonList(tool));
        result.setReferences(Collections.singletonMap(tool, Arrays.asList(ids)));
        return result;
    }

    @Test
    void retrievesRelevantOldQuestionAcrossOtherTopicsAndKeepsOrder() {
        List<VlsAssistantMemory.Turn> turns = new ArrayList<>();
        turns.add(turn("列出北门设备", "device_list", "dev-12", "dev-10"));
        for (int i = 0; i < 12; i++) turns.add(turn("昨天的告警" + i, "event_stats"));
        List<String> context = VlsAssistantMemory.select(turns, "北门离线摄像头有多少台？");
        assertEquals(Collections.singletonList("列出北门设备"), context);
        assertEquals("dev-10", VlsAssistantMemory.resolve(turns, "device_list", 2, turns.get(0).getRequestId()));
    }

    @Test
    void preservesRecentAntecedentsForReferencesButSkipsUnrelatedQuestionsAndCapsCharacters() {
        List<VlsAssistantMemory.Turn> turns = Arrays.asList(turn("列出设备","device_list"),
            turn("哪些是离线的？","device_list"),turn("保存模型「测试」",""));
        assertTrue(VlsAssistantMemory.select(turns, "盘点未处理工单").isEmpty());
        assertEquals(Arrays.asList("哪些是离线的？","保存模型「测试」"), VlsAssistantMemory.select(turns, "那些呢？"));
        List<VlsAssistantMemory.Turn> longQuestions = new ArrayList<>();
        for (int i=0; i<4; i++) longQuestions.add(turn("查询设备" + String.join("", Collections.nCopies(900, "北")) + i, "device_list"));
        List<String> selected = VlsAssistantMemory.select(longQuestions, "北门设备");
        assertEquals(1, selected.size());
        assertTrue(selected.get(0).endsWith("3"));
    }

    @Test
    void nativeQuestionHasNoBusinessReferencesAndCannotConferAuthority() {
        assertTrue(VlsAssistantMemory.safeNativeQuestion("查询模型详情 #2127968876439384065"));
        assertTrue(VlsAssistantMemory.safeNativeQuestion("为数据集「夜巡」生成训练包"));
        for (String input : Arrays.asList("确认启动训练","123456789","第二项","夜巡","给设备写入密码 abc",
            "从 https://example.org/media 导入数据","查看设备 user:abc@host.example.org","查询模型 token=abc","继续办理"))
            assertFalse(VlsAssistantMemory.safeNativeQuestion(input), input);
        VlsAssistantMemory.Turn item = new VlsAssistantMemory.Turn();
        item.setQuestion("查看设备列表");
        item.setOrigin("USER_QUESTION");
        item.setRequestId(UUID.randomUUID().toString());
        assertThrows(ServiceException.class, () -> VlsAssistantMemory.resolve(Collections.singletonList(item), "device_list", 1, item.getRequestId()));
    }

    @Test
    void onlyTrustedGuidesCanKeepPlainNounLedQuestions() {
        String spoken = "大模型的标注里还有哪些候选等着审，想看看";
        assertTrue(VlsAssistantMemory.safeGuidedQuestion(spoken));
        assertTrue(VlsAssistantMemory.safeGuidedQuestion("GPU 训练任务进行到哪了"));
        assertFalse(VlsAssistantMemory.safeNativeQuestion(spoken));
        for (String sensitive : Arrays.asList("账户李明的模型任务有哪些", "邮箱是abc@example.org，看看训练任务", "请查用户ID abc 的模型",
            "模型给 hjk1 看看", "帮我查 Alice 的训练", "模型 sk-abcd12", "ML标签的签名是 ABCDEFGHIJKLMNOPQRSTUVWXYZ",
            "看看模型 abc.test/a", "查询设备所在网段10.0.0.1", "模型在[2001:db8::1]，看看",
            "大模型标注任务的密码为 ab", "看看模型标签的这个手机号", "训练 13800001111", "查看训练「仅本人可见」")) {
            assertFalse(VlsAssistantMemory.safeGuidedQuestion(sensitive), sensitive);
        }
        assertFalse(VlsAssistantMemory.safeNativeQuestion("查看账号李明的训练"));
        assertFalse(VlsAssistantMemory.safeNativeQuestion("查看 abc@example.org 的设备"));
    }

    @Test
    void onlyAValidatedGuideReceiptRecordsTheUserQuestion() {
        VlsAssistantService queries = mock(VlsAssistantService.class);
        VlsAssistantMemory memory = mock(VlsAssistantMemory.class);
        VlsAssistantEntryService entry = new VlsAssistantEntryService(queries, mock(VlsAssistantActionService.class), memory,
            mock(AssistantIncidentOperations.class), mock(AssistantSceneSwitch.class), mock(AssistantDeviceDirectory.class));
        VlsAssistantService.Request request = new VlsAssistantService.Request();
        request.setConversationId(UUID.randomUUID().toString());
        request.setRequestId(UUID.randomUUID().toString());
        request.setQuestion("大模型的标注里还有哪些候选等着审，想看看");
        VlsAssistantService.Answer guide = new VlsAssistantService.Answer("请选择入口", Collections.emptySet(), null,
            Collections.emptyList(), "guide_workflow", null, false, null);
        guide.setWorkflowStarts(Collections.singletonList("查看大模型标注的待审候选"));
        when(queries.query(request)).thenReturn(guide);
        assertTrue(entry.query(request).getWorkflowMemoryHandled());
        verify(memory).rememberGuidedQuestion(request.getConversationId(), request.getQuestion(), request.getRequestId());

        guide.setWorkflowStarts(Collections.singletonList("确认执行"));
        entry.query(request);
        when(queries.query(request)).thenThrow(new ServiceException("模型不可用"));
        assertThrows(ServiceException.class, () -> entry.query(request));
        verify(memory, times(1)).rememberGuidedQuestion(anyString(), anyString(), anyString());
    }

    @Test
    void memoryEndpointRejectsExtraClientFieldsBeforeSavingAnyQuestion() throws Exception {
        VlsAssistantMemory memory = mock(VlsAssistantMemory.class);
        VlsAssistantMemoryController controller = new VlsAssistantMemoryController(memory);
        ObjectMapper json = new ObjectMapper();
        for (String key : Arrays.asList("tools", "references", "answer", "origin", "result", "authorized")) {
            assertThrows(ServiceException.class, () -> controller.recordQuestion("conversation",
                json.createObjectNode().put("question","查询模型详情").put("requestId","request").put(key,"forged"),
                new MockHttpServletResponse()));
        }
        verifyNoInteractions(memory);
    }

    @Test
    void usesTheListThisTabActuallySawAndRejectsMissingOrdinalEvenWhenAnOlderListHasIt() {
        List<VlsAssistantMemory.Turn> turns = Arrays.asList(turn("有哪些数据集？","dataset_list","first","second"),
            turn("目前有哪些数据集？", "dataset_list"));
        assertEquals("first", VlsAssistantMemory.resolve(turns, "dataset_list", 1, turns.get(0).getRequestId()));
        assertThrows(ServiceException.class, () -> VlsAssistantMemory.resolve(turns, "dataset_list", 1, turns.get(1).getRequestId()));
        assertThrows(ServiceException.class, () -> VlsAssistantMemory.resolve(turns, "device_list", 2, turns.get(0).getRequestId()));
        assertThrows(ServiceException.class, () -> VlsAssistantMemory.resolve(turns, "dataset_list", 1, null));
    }

    @Test
    void sameRequestIdWithDifferentResultCannotBeUsedForAWritingAction() {
        VlsAssistantMemory.Turn first = turn("有哪些数据集？","dataset_list","11","22");
        VlsAssistantMemory.Turn retry = turn("有哪些数据集？","dataset_list","22","11");
        retry.setRequestId(first.getRequestId());
        assertThrows(ServiceException.class, () -> VlsAssistantMemory.resolve(Arrays.asList(first,retry),
            "dataset_list", 2, first.getRequestId()));
    }

    @Test
    void twoSameTypeListsInOneAnswerAreAmbiguous() {
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(new MockHttpServletRequest()));
        try {
            VlsAssistantMemory.capture("device_list", Arrays.asList("b","a"));
            assertEquals(Arrays.asList("b","a"), VlsAssistantMemory.captured().get("device_list"));
            VlsAssistantMemory.capture("device_list", Collections.singletonList("c"));
            assertTrue(VlsAssistantMemory.captured().get("device_list").isEmpty());
        } finally {
            RequestContextHolder.resetRequestAttributes();
        }
    }
    @Test void continuedDeviceListAcceptsOnlyItsDisplayedAbsoluteOrdinals() {
        VlsAssistantMemory.Turn item=turn("下一页","device_list","stable-target");
        java.util.Map<String,List<String>> refs=new java.util.HashMap<>(item.getReferences());
        refs.put("device_page",Arrays.asList("all","","20","21","digest"));
        item.setReferences(refs);
        List<VlsAssistantMemory.Turn> turns=Collections.singletonList(item);
        assertEquals("stable-target",VlsAssistantMemory.resolve(turns,"device_list",21,item.getRequestId()));
        assertThrows(ServiceException.class,()->VlsAssistantMemory.resolve(turns,"device_list",1,item.getRequestId()));
        assertThrows(ServiceException.class,()->VlsAssistantMemory.resolve(turns,"device_list",22,item.getRequestId()));
    }
}
