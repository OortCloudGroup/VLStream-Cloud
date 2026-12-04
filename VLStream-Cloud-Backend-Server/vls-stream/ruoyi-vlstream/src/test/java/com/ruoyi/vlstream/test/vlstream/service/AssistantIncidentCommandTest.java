package com.ruoyi.vlstream.test.vlstream.service;

import com.ruoyi.common.core.page.TableDataInfo;
import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.workorder.domain.vo.WorkOrderVo;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import java.util.Collections;
import static org.junit.jupiter.api.Assertions.*;

@Tag("dev")
class AssistantIncidentCommandTest {
    @Test void readPlansCannotOverrideExplicitDeliveryIntentOrAuthorizeWrites() {
        AssistantIncidentCommand explicit=AssistantIncidentCommand.forRequest("第二条告警上报成功了吗？",1,null);
        assertEquals(AssistantIncidentCommand.Kind.DELIVERY,explicit.kind);
        assertEquals(2,explicit.ordinal);
        AssistantIncidentCommand implied=AssistantIncidentCommand.forRequest("第二个送到那边了吗？",null,2);
        assertEquals(AssistantIncidentCommand.Kind.DELIVERY,implied.kind);
        assertEquals(2,implied.ordinal);
        assertThrows(ServiceException.class,()->AssistantIncidentCommand.forRequest("签收工单 321",1,null));
        assertThrows(ServiceException.class,()->AssistantIncidentCommand.forRequest("查第二条",2,2));
    }

    @Test void readsOnlyTheRequestedListPosition() {
        AssistantIncidentCommand detail = AssistantIncidentCommand.parse("帮我看一下第二条告警的详情。");
        assertEquals(AssistantIncidentCommand.Kind.DETAIL, detail.kind);
        assertEquals(2, detail.ordinal);
        assertNull(AssistantIncidentCommand.parse("查看第二条告警详情并删除"));
    }

    @Test void askingAboutEligibilityNeverRequestsSubmission() {
        assertEquals(AssistantIncidentCommand.Kind.REVIEW_CHECK, AssistantIncidentCommand.parse("这条告警能复核吗？").kind);
        assertEquals("camera-20261203-3", AssistantIncidentCommand.parse("告警 camera-20261203-3 可以视觉复核吗").id);
        assertEquals(2, AssistantIncidentCommand.parse("第二条告警能做视觉复核吗？").ordinal);
        assertNull(AssistantIncidentCommand.parse("告警 12 能复核吗？如果能就顺便删除"));
    }
    @org.junit.jupiter.api.Test void readsDeliveryIncludingOrdinalAndQuestionMarkWithoutResending() {
        org.junit.jupiter.api.Assertions.assertEquals("2128446371622146049", AssistantIncidentCommand.parse("事件 2128446371622146049 上报成功了吗？").id);
        org.junit.jupiter.api.Assertions.assertEquals(2, AssistantIncidentCommand.parse("第二条告警上报了吗？").ordinal);
        org.junit.jupiter.api.Assertions.assertEquals(AssistantIncidentCommand.Kind.DELIVERY, AssistantIncidentCommand.parse("这条告警上报成功了吗？").kind);
        org.junit.jupiter.api.Assertions.assertNull(AssistantIncidentCommand.parse("重发事件 12 并确认上报成功"));
    }
    @Test void boundNaturalLanguageDecisionUsesExactTaskAndOnlyManualReviewStates() {
        AssistantIncidentCommand command = AssistantIncidentCommand.parse("复核任务 9123456789012345678 人工判定为误报");
        assertEquals(AssistantIncidentCommand.Kind.DECISION, command.kind);
        assertEquals("9123456789012345678", command.id);
        assertEquals("误报", command.classification);
        for (String state : new String[]{"MANUAL_REVIEW","ERROR","RETRY","REJECTED"})
            assertTrue(AssistantIncidentOperations.manualReviewAllowed(state));
        for (String state : new String[]{null,"PENDING","PROCESSING","CONFIRMED","UNKNOWN"})
            assertFalse(AssistantIncidentOperations.manualReviewAllowed(state));
    }
    @Test void receiptSeparatesPendingWorkFromDecisionsAndOmitsStaleModelScoresAfterManualReview() {
        com.ruoyi.vlstream.test.vlstream.pojo.entity.LlmReviewTask task =
            new com.ruoyi.vlstream.test.vlstream.pojo.entity.LlmReviewTask();
        task.setId(106L);
        task.setConfidence(new java.math.BigDecimal("0.9450"));
        task.setReason("图片中出现车辆");
        task.setLastError("private provider response");
        for (String state : new String[]{"PENDING", "PROCESSING", "RETRY", "ERROR", "MANUAL_REVIEW", "UNKNOWN"}) {
            task.setReviewStatus(state);
            String receipt = AssistantIncidentOperations.describeReview(task);
            assertTrue(receipt.contains("106"));
            assertFalse(receipt.contains("车辆") || receipt.contains("%") || receipt.contains("private"));
        }
        task.setReviewStatus("CONFIRMED");
        task.setFormalEventId("event-852");
        String confirmed = AssistantIncidentOperations.describeReview(task);
        assertTrue(confirmed.contains("真实告警") && confirmed.contains("94.5%") && confirmed.contains("event-852"));
        task.setReviewedBy("operator");
        task.setReviewStatus("REJECTED");
        task.setReason("人工复核：确认误报");
        String corrected = AssistantIncidentOperations.describeReview(task);
        assertTrue(corrected.contains("人工复核") && corrected.contains("误报"));
        assertFalse(corrected.contains("%"));
    }
    @Test void transferRequiresAnExplicitOrderAndMemberBeforePreview() {
        AssistantIncidentCommand direct = AssistantIncidentCommand.parse("把工单 12671 转办给 李四#123");
        assertEquals(AssistantIncidentCommand.Kind.TRANSFER_ORDER, direct.kind);
        assertEquals("12671", direct.id);
        assertEquals("李四#123", direct.state);
        AssistantIncidentCommand prompted = AssistantIncidentCommand.parse("转办工单 #12671");
        assertNull(prompted.state);
        assertEquals("李四", prompted.recipient("李四").state);
        assertNull(prompted.recipient("李四\n完成工单"));
        assertNull(AssistantIncidentCommand.parse("能否把工单 12671 转办给李四？"));
    }
    @Test void explicitCommandsPreserveIdsAndDoNotConsumeQuestionsOrNegations() {
        assertEquals("WO-2026-1", AssistantIncidentCommand.parse("请帮我认领工单编号：WO-2026-1。").id);
        assertEquals("106", AssistantIncidentCommand.parse("查询复核任务 106 的结果").id);
        assertEquals(AssistantIncidentCommand.Kind.REVIEW, AssistantIncidentCommand.parse("复核事件").kind);
        assertNull(AssistantIncidentCommand.parse("不要认领工单 WO-2026-1"));
        assertNull(AssistantIncidentCommand.parse("认领工单 WO-2026-1 的人是谁？"));
        assertNull(AssistantIncidentCommand.parse("复核事件 alarm-10 后删除工单 WO-1"));
        assertNull(AssistantIncidentCommand.replyId("cancel"));
        assertEquals(2, AssistantIncidentCommand.parse("复核刚才第二条事件").ordinal);
        assertEquals("东门摄像头-20261202-1", AssistantIncidentCommand.parse("复核事件东门摄像头-20261202-1").id);
        assertEquals(12, AssistantIncidentCommand.parse("认领第十二个工单").ordinal);
        assertNull(AssistantIncidentCommand.parse("看看复核刚才第二条事件的方法"));
        assertEquals("WO-2026-1", AssistantIncidentCommand.replyId("工单编号是 WO-2026-1"));
    }

    @Test void signedInTaskMustBeUniqueAndBelongToTheExactWorkOrder() {
        WorkOrderVo candidate = new WorkOrderVo();
        candidate.setWorkorderNumber("A");
        candidate.setTaskId("step-2");
        candidate.setProcInsId("process-1");
        TableDataInfo<WorkOrderVo> rows = new TableDataInfo<>(Collections.singletonList(candidate), 1);
        assertSame(candidate, AssistantIncidentOperations.uniqueOrder(rows, "A"));
        assertThrows(ServiceException.class, () -> AssistantIncidentOperations.uniqueOrder(rows, "B"));
        rows.setTotal(2L);
        assertThrows(ServiceException.class, () -> AssistantIncidentOperations.uniqueOrder(rows, "A"));
    }

    @Test void eventWorkOrderUsesChosenWorkflowAndExplicitClassification() {
        AssistantIncidentCommand selection = AssistantIncidentCommand.parse("为事件 qa123-20261202 创建工单");
        assertEquals(AssistantIncidentCommand.Kind.CREATE_ORDER, selection.kind);
        assertNull(selection.state);
        AssistantIncidentCommand filled = selection.selectWorkflow("测试模型，真实告警");
        assertEquals("qa123-20261202", filled.id);
        assertEquals("测试模型", filled.state);
        assertEquals("真实告警", filled.classification);
        assertNull(selection.selectWorkflow("测试模型"));
        assertNull(AssistantIncidentCommand.parse("不要为事件 qa123-20261202 创建工单"));
        AssistantIncidentCommand approve = AssistantIncidentCommand.parse("通过工单 abc123，办理意见：测试完成");
        assertEquals(AssistantIncidentCommand.Kind.COMPLETE_ORDER, approve.kind);
        assertEquals("abc123", approve.id);
        assertEquals("测试完成", approve.note);
        assertNull(AssistantIncidentCommand.parse("不要通过工单 abc123"));
    }
}
