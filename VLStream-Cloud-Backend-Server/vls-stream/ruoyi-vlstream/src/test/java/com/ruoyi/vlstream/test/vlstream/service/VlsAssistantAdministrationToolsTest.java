package com.ruoyi.vlstream.test.vlstream.service;

import cn.dev33.satoken.SaManager;
import cn.dev33.satoken.context.SaTokenContext;
import cn.dev33.satoken.context.SaTokenContextForThreadLocal;
import cn.dev33.satoken.context.SaTokenContextForThreadLocalStorage;
import cn.dev33.satoken.dao.SaTokenDao;
import cn.dev33.satoken.dao.SaTokenDaoDefaultImpl;
import cn.dev33.satoken.exception.NotPermissionException;
import cn.dev33.satoken.servlet.model.SaRequestForServlet;
import cn.dev33.satoken.servlet.model.SaResponseForServlet;
import cn.dev33.satoken.servlet.model.SaStorageForServlet;
import cn.dev33.satoken.stp.StpInterface;
import cn.dev33.satoken.stp.StpUtil;
import com.ruoyi.common.core.domain.model.LoginUser;
import com.ruoyi.common.core.domain.entity.SysUser;
import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.common.core.page.TableDataInfo;
import com.ruoyi.common.helper.LoginHelper;
import com.ruoyi.system.service.ISysDeptService;
import com.ruoyi.system.service.ISysRoleService;
import com.ruoyi.system.service.ISysUserService;
import com.ruoyi.workorder.service.IWorkOrderService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.util.Arrays;
import java.util.Collections;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@Tag("dev")
class VlsAssistantAdministrationToolsTest {
    private final ISysUserService users = mock(ISysUserService.class);
    private final IWorkOrderService workOrders = mock(IWorkOrderService.class);
    private final ISysRoleService roles = mock(ISysRoleService.class);
    private final VlsAssistantAdministrationTools tools =
        new VlsAssistantAdministrationTools(users, roles, mock(ISysDeptService.class), workOrders);
    private final SaTokenContext oldContext = SaManager.getSaTokenContext();
    private final SaTokenDao oldDao = SaManager.getSaTokenDao();
    private final StpInterface oldPermissions = SaManager.getStpInterface();
    private SaTokenDaoDefaultImpl dao;

    @BeforeEach
    void signIn() {
        dao = new SaTokenDaoDefaultImpl();
        SaManager.setSaTokenDao(dao);
        SaManager.setSaTokenContext(new SaTokenContextForThreadLocal());
        StpInterface permissions = mock(StpInterface.class);
        when(permissions.getPermissionList(any(), anyString())).thenReturn(
            Arrays.asList("system:user:list", "active-safety:workorder:pending"));
        SaManager.setStpInterface(permissions);
        MockHttpServletRequest request = new MockHttpServletRequest();
        SaStorageForServlet storage = new SaStorageForServlet(request);
        SaTokenContextForThreadLocalStorage.setBox(new SaRequestForServlet(request),
            new SaResponseForServlet(new MockHttpServletResponse()), storage);
        LoginUser actor = new LoginUser();
        actor.setUserId("user-42");
        actor.setTenantId("tenant-1");
        StpUtil.login("user-42");
        storage.set(LoginHelper.LOGIN_USER_KEY, actor);
    }

    @Test
    void personalListsRequireScopeAndShowTitlesWithoutInternalIdentifiers() {
        com.ruoyi.workorder.domain.vo.WorkOrderVo row = new com.ruoyi.workorder.domain.vo.WorkOrderVo();
        row.setTitle("现场核实"); row.setTaskName("处置节点"); row.setProcInsId("private-process");
        row.setWorkorderStatus("processing"); row.setCreateTime(new java.util.Date(0));
        when(workOrders.selectPageTodoWorkOrderList(any(),any(),argThat(p -> p.getPageSize()==20),
            argThat(a -> "user-42".equals(a.getUserId()) && "tenant-1".equals(a.getTenantId()))))
            .thenReturn(new TableDataInfo<>(Collections.singletonList(row), 21));
        String answer=tools.execute("work_order_list","pending");
        assertTrue(answer.contains("共 21 条")); assertTrue(answer.contains("列出 1 项"));
        assertTrue(answer.contains("现场核实 · 处置节点 · 处理中 · 1970-01-01 08:00:00")); assertFalse(answer.contains("private-process"));
        assertThrows(NotPermissionException.class,()->tools.execute("work_order_list","my"));
    }

    @Test void ownOrderStatusUsesTheInitiatorsDirectoryAndItsBusinessStatusFilter() {
        assertThrows(NotPermissionException.class,()->tools.execute("work_order_count","my_finished"));
        verifyNoInteractions(workOrders);
        when(SaManager.getStpInterface().getPermissionList(any(),anyString())).thenReturn(Collections.singletonList("active-safety:workorder:my"));
        for (String[] pair : new String[][] {{"my_finished","completed"},{"my_processing","processing"}}) {
            when(workOrders.selectPageOwnWorkOrderList(any(),any(),any(),any())).thenReturn(new TableDataInfo<>(Collections.emptyList(), 8));
            assertTrue(tools.execute("work_order_count",pair[0]).contains("8 条"));
            verify(workOrders).selectPageOwnWorkOrderList(any(),argThat(bo -> pair[1].equals(bo.getWorkorderStatus())),any(),
                argThat(actor -> "user-42".equals(actor.getUserId()) && "tenant-1".equals(actor.getTenantId())));
        }
        verify(workOrders,never()).selectPageFinishedWorkOrderList(any(),any(),any(),any());
    }

    @AfterEach
    void restore() {
        SaTokenContextForThreadLocalStorage.clearBox();
        SaManager.setStpInterface(oldPermissions);
        SaManager.setSaTokenDao(oldDao);
        SaManager.setSaTokenContext(oldContext);
        dao.endRefreshThread();
    }

    @Test
    void directoryUsesAuthorizedPageTotalAndStatusFilter() {
        when(users.selectPageUserList(argThat(user -> "1".equals(user.getStatus())),
            argThat(page -> page.getPageSize() == 1))).thenReturn(new TableDataInfo<>(Collections.emptyList(), 43));
        assertTrue(tools.execute("user_count", "disabled").contains("已停用的用户共 43 人"));
        assertThrows(NotPermissionException.class, () -> tools.execute("role_count", "all"));
        verifyNoInteractions(roles);
    }

    @Test
    void eachWorkOrderScopeRequiresItsOwnPermissionAndUsesSessionIdentity() {
        when(workOrders.selectPageTodoWorkOrderList(any(), any(), any(),
            argThat(actor -> "user-42".equals(actor.getUserId()) && "tenant-1".equals(actor.getTenantId()))))
            .thenReturn(new TableDataInfo<>(Collections.emptyList(), 3));
        assertTrue(tools.execute("work_order_count", "pending").contains("3 条"));
        assertThrows(NotPermissionException.class, () -> tools.execute("work_order_count", "completed"));
    }

    @Test void claimableCountsKeepCandidateGroupsAndRejectMismatchedSessions() {
        LoginUser login = LoginHelper.getLoginUser();
        SysUser candidate = new SysUser();
        candidate.setUserId(login.getUserId());
        candidate.setTenantId(login.getTenantId());
        candidate.setDeptId("dispatch");
        candidate.setJobId("duty");
        assertSame(candidate, VlsAssistantAdministrationTools.requireCandidate(login, candidate));
        candidate.setTenantId("other");
        assertThrows(ServiceException.class, () -> VlsAssistantAdministrationTools.requireCandidate(login, candidate));
        candidate.setTenantId(login.getTenantId());
        candidate.setUserId("other");
        assertThrows(ServiceException.class, () -> VlsAssistantAdministrationTools.requireCandidate(login, candidate));
        assertThrows(ServiceException.class, () -> VlsAssistantAdministrationTools.requireCandidate(login, null));
    }
}
