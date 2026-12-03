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
