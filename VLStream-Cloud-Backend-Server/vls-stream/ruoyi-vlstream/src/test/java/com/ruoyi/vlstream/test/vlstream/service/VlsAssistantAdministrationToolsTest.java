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
}
