package com.ruoyi.web.controller.compat;

import cn.dev33.satoken.SaManager;
import cn.dev33.satoken.context.*;
import cn.dev33.satoken.dao.*;
import cn.dev33.satoken.exception.NotPermissionException;
import cn.dev33.satoken.servlet.model.*;
import cn.dev33.satoken.stp.*;
import com.ruoyi.common.core.domain.model.LoginUser;
import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.common.helper.LoginHelper;
import com.ruoyi.common.helper.TenantContextHolder;
import com.ruoyi.vlstream.test.vlstream.service.VlsEventReportApplicationService;
import org.junit.jupiter.api.*;
import org.springframework.mock.web.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@Tag("dev")
class AssistantIncidentFeedbackControllerTest {
    private final SaTokenContext oldContext = SaManager.getSaTokenContext();
    private final SaTokenDao oldDao = SaManager.getSaTokenDao();
    private final StpInterface oldAcl = SaManager.getStpInterface();
    private final SaTokenDaoDefaultImpl dao = new SaTokenDaoDefaultImpl();
    private final List<String> grants = new ArrayList<>();
    private final LocationTaskCompatService events = mock(LocationTaskCompatService.class);
    private final VlsEventReportApplicationService mode = mock(VlsEventReportApplicationService.class);
    private final AssistantIncidentFeedbackController controller = new AssistantIncidentFeedbackController(events, mode);
    private final MockHttpServletResponse response = new MockHttpServletResponse();

    @BeforeEach void login() {
        SaManager.setSaTokenDao(dao);
        SaManager.setSaTokenContext(new SaTokenContextForThreadLocal());
        StpInterface acl = mock(StpInterface.class);
        when(acl.getPermissionList(any(), anyString())).thenReturn(grants);
        SaManager.setStpInterface(acl);
        MockHttpServletRequest request = new MockHttpServletRequest();
        SaStorageForServlet storage = new SaStorageForServlet(request);
        SaTokenContextForThreadLocalStorage.setBox(new SaRequestForServlet(request), new SaResponseForServlet(response), storage);
        TenantContextHolder.setTenantId("tenant-a");
        LoginUser user = new LoginUser();
        user.setTenantId("tenant-a");
        user.setUserId("user-42");
        StpUtil.login("user-42");
        storage.set(LoginHelper.LOGIN_USER_KEY, user);
        storage.set(LoginHelper.USER_KEY, user.getUserId());
    }

    @AfterEach void reset() {
        TenantContextHolder.clear();
        SaTokenContextForThreadLocalStorage.clearBox();
        SaManager.setStpInterface(oldAcl);
        SaManager.setSaTokenDao(oldDao);
        SaManager.setSaTokenContext(oldContext);
        dao.endRefreshThread();
    }

    @Test void requiresPermissionAndLocalModeBeforeReadingAnyEvent() {
        assertThrows(NotPermissionException.class, () -> controller.feedback("qa-1",1,response));
        grants.add("active-safety:events:list");
        when(mode.isMultiTenant()).thenReturn(true);
        assertThrows(ServiceException.class, () -> controller.feedback("qa-1",1,response));
        verifyNoInteractions(events);
    }

    @Test void readsOnlyTheSessionsAlarmAndExcludesMediaLocationAndAccountFromResponse() {
        grants.add("active-safety:events:list");
        Map<String,Object> event = new HashMap<>();
        event.put("id","qa-1");
        event.put("mod_type",2);
        doReturn(LocationTaskResult.success(event)).when(events).eventInfo(eq(Collections.singletonMap("id","qa-1")),
            argThat(actor -> "tenant-a".equals(actor.getTenantId())));
        Map<String,Object> row = new LinkedHashMap<>();
        row.put("id","f-1");
        row.put("task_event_id","qa-1");
        row.put("created_at","2026-12-03");
        row.put("describe","已核查");
        row.put("pics","private-url"); row.put("point","address"); row.put("uuid","user-42");
        Map<String,Object> page = new HashMap<>();
        page.put("page",1); page.put("count",1); page.put("list",Collections.singletonList(row));
        doReturn(LocationTaskResult.success(page)).when(events).eventBackList(argThat(query ->
            "qa-1".equals(query.get("task_event_id")) && Integer.valueOf(5).equals(query.get("pagesize"))),
            argThat(actor -> "tenant-a".equals(actor.getTenantId())));
        Map<String,Object> result = controller.feedback("qa-1",1,response).getData();
        Map<?,?> returned = (Map<?,?>)((List<?>)result.get("list")).get(0);
        assertEquals(new HashSet<>(Arrays.asList("id","task_event_id","created_at","describe")),returned.keySet());
        assertEquals("no-store", response.getHeader("Cache-Control"));
        row.put("task_event_id","another");
        assertThrows(ServiceException.class, () -> controller.feedback("qa-1",1,response));
        event.put("mod_type",1);
        assertThrows(ServiceException.class, () -> controller.feedback("qa-1",1,response));
    }
}
