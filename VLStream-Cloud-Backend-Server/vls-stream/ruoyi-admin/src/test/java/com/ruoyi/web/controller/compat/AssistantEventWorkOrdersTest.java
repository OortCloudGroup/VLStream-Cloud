package com.ruoyi.web.controller.compat;

import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.common.core.domain.entity.SysUser;
import com.ruoyi.system.service.ISysUserService;
import com.ruoyi.workorder.domain.vo.WorkOrderVo;
import com.ruoyi.workflow.service.IWfTaskService;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@Tag("dev")
class AssistantEventWorkOrdersTest {
    @Test void selectionRespectsTheVisibleActiveMemberAndRejectsAmbiguity() {
        ISysUserService directory = mock(ISysUserService.class);
        AssistantEventWorkOrders orders = new AssistantEventWorkOrders(null, null, null, null, null, null, null, directory, null);
        SysUser actor = member("a", "甲", "own");
        SysUser b = member("b", "乙", "own"), duplicate = member("c", "乙", "own");
        SysUser foreign = member("d", "乙", "other"), disabled = member("e", "乙", "own"), deleted = member("f", "乙", "own");
        disabled.setStatus("1");
        deleted.setDelFlag("2");
        when(directory.selectUserList(any())).thenReturn(java.util.Arrays.asList(actor, b, duplicate, foreign, disabled, deleted));
        assertThrows(ServiceException.class, () -> orders.recipient(actor, "乙"));
        assertThrows(ServiceException.class, () -> orders.recipient(actor, "乙#d"));
        assertThrows(ServiceException.class, () -> orders.recipient(actor, "乙#e"));
        assertThrows(ServiceException.class, () -> orders.recipient(actor, "乙#f"));
        assertThrows(ServiceException.class, () -> orders.recipient(actor, "甲#a"));
        assertSame(b, orders.recipient(actor, "乙#b"));
    }

    private static SysUser member(String id, String name, String tenant) {
        SysUser user = new SysUser();
        user.setTenantId(tenant);
        user.setUserId(id);
        user.setUserName(name);
        user.setStatus("0");
        user.setDelFlag("0");
        return user;
    }
    @Test void approvalMustBeAnAvailableActionAndMustNotBeConfusedWithButtonTen() {
        assertTrue(AssistantEventWorkOrders.offersApproval("034"));
        assertTrue(AssistantEventWorkOrders.offersApproval("10,0,4"));
        assertFalse(AssistantEventWorkOrders.offersApproval("10"));
        assertFalse(AssistantEventWorkOrders.offersApproval("4,10"));
        assertFalse(AssistantEventWorkOrders.offersApproval(null));
    }

    @Test void transferUsesTheWorkOrderActionDictionaryAndNeverAcceptsDispatch() {
        assertTrue(AssistantEventWorkOrders.offersOperation("0234", AssistantEventWorkOrders.TRANSFER_BUTTON));
        assertTrue(AssistantEventWorkOrders.offersOperation("0,2,10", AssistantEventWorkOrders.TRANSFER_BUTTON));
        assertFalse(AssistantEventWorkOrders.offersOperation("05", AssistantEventWorkOrders.TRANSFER_BUTTON));
        assertFalse(AssistantEventWorkOrders.offersOperation("0,3,4,5", AssistantEventWorkOrders.TRANSFER_BUTTON));
    }

    @Test void changedTaskCannotBeCompletedByAnOlderConfirmation() {
        IWfTaskService flow = mock(IWfTaskService.class);
        AssistantEventWorkOrders service = spy(new AssistantEventWorkOrders(null, null, null, null, flow, null, null, null, null));
        WorkOrderVo next = new WorkOrderVo();
        next.setTaskId("different-task");
        next.setProcInsId("instance");
        doReturn(next).when(service).approvedTask("order-number");
        assertThrows(ServiceException.class, () -> service.complete("order-number", "instance", "old-task", "通过"));
        verifyNoInteractions(flow);
    }
}
