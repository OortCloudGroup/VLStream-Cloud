package com.ruoyi.web.controller.compat;

import cn.dev33.satoken.SaManager;
import cn.dev33.satoken.context.SaHolder;
import cn.dev33.satoken.context.SaTokenContext;
import cn.dev33.satoken.context.SaTokenContextForThreadLocal;
import cn.dev33.satoken.context.SaTokenContextForThreadLocalStorage;
import cn.dev33.satoken.dao.SaTokenDao;
import cn.dev33.satoken.dao.SaTokenDaoDefaultImpl;
import cn.dev33.satoken.servlet.model.SaRequestForServlet;
import cn.dev33.satoken.servlet.model.SaResponseForServlet;
import cn.dev33.satoken.servlet.model.SaStorageForServlet;
import cn.dev33.satoken.stp.StpInterface;
import cn.dev33.satoken.stp.StpUtil;
import com.baomidou.mybatisplus.annotation.DbType;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.extension.plugins.MybatisPlusInterceptor;
import com.baomidou.mybatisplus.extension.plugins.inner.PaginationInnerInterceptor;
import com.baomidou.mybatisplus.extension.plugins.inner.TenantLineInnerInterceptor;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.spring.MybatisSqlSessionFactoryBean;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.ruoyi.common.core.domain.model.LoginUser;
import com.ruoyi.common.helper.LoginHelper;
import com.ruoyi.common.helper.TenantContextHolder;
import com.ruoyi.framework.config.CustomTenantLineHandler;
import com.ruoyi.framework.config.properties.TokenProperties;
import com.ruoyi.vlstream.test.vlstream.mapper.VlsEventManagementMapper;
import com.ruoyi.vlstream.test.vlstream.pojo.vo.EventManagementVO;
import com.ruoyi.vlstream.test.vlstream.service.AssistantDeviceDirectory;
import com.ruoyi.vlstream.test.vlstream.service.AssistantEventQuery;
import com.ruoyi.vlstream.test.vlstream.service.VlsEventReportApplicationService;
import com.ruoyi.workflow.service.IWfProcessService;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@Tag("dev")
class AssistantEventDatabaseTest {
    private final JdbcDataSource source = new JdbcDataSource();
    private final VlsEventReportApplicationService mode = mock(VlsEventReportApplicationService.class);
    private final AssistantDeviceDirectory devices = mock(AssistantDeviceDirectory.class);
    private final SaTokenContext oldContext = SaManager.getSaTokenContext();
    private final SaTokenDao oldDao = SaManager.getSaTokenDao();
    private final StpInterface oldPermissions = SaManager.getStpInterface();
    private final SaTokenDaoDefaultImpl memory = new SaTokenDaoDefaultImpl();
    private JdbcTemplate jdbc;
    private final LocalDate today = LocalDate.now(ZoneId.of("Asia/Shanghai"));

    @BeforeEach void setup() {
        SaManager.setSaTokenDao(memory);
        SaManager.setSaTokenContext(new SaTokenContextForThreadLocal());
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("User-Agent", "assistant-db-viewer-test");
        SaTokenContextForThreadLocalStorage.setBox(new SaRequestForServlet(request),
            new SaResponseForServlet(new MockHttpServletResponse()), new SaStorageForServlet(request));
        // ServletUtils reads Spring's request holder, not the SaToken box.
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
        SaManager.setStpInterface(new StpInterface() {
            public List<String> getPermissionList(Object id, String type) { return Collections.singletonList("active-safety:events:list"); }
            public List<String> getRoleList(Object id, String type) { return Collections.emptyList(); }
        });
        // Login the same way LoginHelper.loginByDevice does so a full-suite SaToken listener
        // (registered by a booted integration test) can resolve the session and user agent.
        LoginUser viewer = new LoginUser();
        viewer.setUserId("viewer");
        viewer.setUserType("sys_user");
        viewer.setTenantId("tenant-a");
        SaHolder.getStorage().set(LoginHelper.LOGIN_USER_KEY, viewer);
        SaHolder.getStorage().set(LoginHelper.USER_KEY, "viewer");
        StpUtil.login("sys_user:viewer");
        TenantContextHolder.setTenantId("tenant-a");
        source.setURL("jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1");
        jdbc = new JdbcTemplate(source);
        jdbc.execute("CREATE TABLE vls_llm_review_task (tenant_id VARCHAR(64), formal_event_id VARCHAR(150), review_status VARCHAR(30))");
        when(devices.offlineEventIds()).thenReturn(Arrays.asList("business-id", "CUSTOM:22"));
    }

    @AfterEach void cleanup() {
        TenantContextHolder.clear();
        SaTokenContextForThreadLocalStorage.clearBox();
        RequestContextHolder.resetRequestAttributes();
        SaManager.setSaTokenDao(oldDao);
        SaManager.setSaTokenContext(oldContext);
        SaManager.setStpInterface(oldPermissions);
        memory.endRefreshThread();
    }

    @Test void localAnswersMatchLegacyPageTenantModuleDatesRejectedReviewAndExactDeviceReferences() {
        jdbc.execute("CREATE TABLE oort_task_event (id VARCHAR(64), `no` INT, tenant_id VARCHAR(64), mod_type INT, "
            + "item VARCHAR(64), device_id VARCHAR(64), created_at TIMESTAMP, deleted_at BIGINT DEFAULT 0)");
        jdbc.execute("CREATE TABLE oort_task_event_user (task_event_id VARCHAR(64), uuid VARCHAR(64), u_type INT, created_at TIMESTAMP)");
        for (int id = 1; id <= 8; id++) {
            jdbc.update("INSERT INTO oort_task_event VALUES (?,0,?,?,?,?,?,?)", String.valueOf(id),
                id == 4 ? "tenant-b" : "tenant-a", id == 6 ? 1 : 2, "event-" + id,
                id == 2 ? "CUSTOM:22" : id == 5 ? "22" : "business-id", (id == 3 ? today.minusDays(1) : today) + " 01:00:00",
                id == 8 ? 1 : 0);
        }
        jdbc.update("INSERT INTO vls_llm_review_task VALUES ('tenant-a','7','REJECTED')");
        LocationTaskCompatService service = new LocationTaskCompatService(source, new ObjectMapper(),
            mock(IWfProcessService.class), mock(LocationTaskWorkflowProperties.class));
        Map<String, Object> body = new HashMap<>();
        body.put("mod_type", 2);
        LocationTaskCompatService.UserContext user = new LocationTaskCompatService.UserContext(
            StpUtil.getTokenValue(), "tenant-a", "viewer", "", "");
        Map<?, ?> page = (Map<?, ?>) service.eventList(body, user).getData();
        assertEquals(4L, ((Number) page.get("count")).longValue());
        AssistantEventQuery reader = new AssistantEventQuery(mode, null, new AssistantLocalEventReader(service), devices);
        assertTrue(reader.answer("all", false).contains("共 4 条"));
        assertTrue(reader.answer("today", false).contains("共 3 条"));
        String filtered = reader.answer("today_offline", true);
        assertTrue(filtered.contains("共 2 条") && filtered.contains("event-1") && filtered.contains("event-2"));
        assertFalse(filtered.contains("event-5"));
        TenantContextHolder.setTenantId("tenant-b");
        assertTrue(reader.answer("today", true).contains("event-4"));
    }

    @Test void multiTenantAnswersMatchEventManagementAndUseReportTimeAndReportDevice() throws Exception {
        jdbc.execute("CREATE TABLE vls_event_management (id BIGINT PRIMARY KEY, tenant_id VARCHAR(64), event_type VARCHAR(100),"
            + " report_device VARCHAR(80), report_time TIMESTAMP, create_time TIMESTAMP DEFAULT CURRENT_TIMESTAMP, is_deleted INT)");
        for (int id = 1; id <= 7; id++) {
            jdbc.update("INSERT INTO vls_event_management(id,tenant_id,event_type,report_device,report_time,is_deleted) VALUES (?,?,?,?,?,?)",
                id, id == 4 ? "tenant-b" : "tenant-a", "event-" + id, id == 2 ? "CUSTOM:22" : id == 5 ? "22" : "business-id",
                (id == 3 ? today.minusDays(1) : today) + " 01:00:00", id == 6 ? 1 : 0);
        }
        jdbc.update("INSERT INTO vls_llm_review_task VALUES ('tenant-a','7','REJECTED')");
        TokenProperties token = new TokenProperties();
        token.setTenantType("multi");
        CustomTenantLineHandler tenant = new CustomTenantLineHandler(token);
        MybatisPlusInterceptor plugin = new MybatisPlusInterceptor();
        plugin.addInnerInterceptor(new TenantLineInnerInterceptor(tenant));
        plugin.addInnerInterceptor(new PaginationInnerInterceptor(DbType.MYSQL));
        MybatisConfiguration configuration = new MybatisConfiguration();
        configuration.setMapUnderscoreToCamelCase(true);
        configuration.addInterceptor(plugin);
        MybatisSqlSessionFactoryBean factory = new MybatisSqlSessionFactoryBean();
        factory.setDataSource(source);
        factory.setConfiguration(configuration);
        org.apache.ibatis.session.SqlSessionFactory session = factory.getObject();
        session.getConfiguration().addMapper(VlsEventManagementMapper.class);
        tenant.afterSingletonsInstantiated();
        VlsEventManagementMapper mapper = new SqlSessionTemplate(session).getMapper(VlsEventManagementMapper.class);
        Page<EventManagementVO> page = new Page<>(1, 20);
        assertEquals(4, mapper.selectVlsEventManagementPage(page, new EventManagementVO()).size());
        when(mode.isMultiTenant()).thenReturn(true);
        AssistantEventQuery reader = new AssistantEventQuery(mode, mapper, null, devices);
        assertTrue(reader.answer("all", false).contains("共 4 条"));
        assertTrue(reader.answer("yesterday", false).contains("共 1 条"));
        String filtered = reader.answer("today_offline", true);
        assertTrue(filtered.contains("共 2 条") && filtered.contains("event-1") && filtered.contains("event-2"));
        TenantContextHolder.setTenantId("tenant-b");
        assertTrue(reader.answer("all", true).contains("event-4"));
    }
}
