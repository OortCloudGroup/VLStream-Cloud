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
import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.common.helper.TenantContextHolder;
import com.ruoyi.vlstream.test.vlstream.cloudai.CloudAiService;
import com.ruoyi.vlstream.test.vlstream.compute.ComputeMarketService;
import com.ruoyi.vlstream.test.vlstream.data.DataManagementService;
import com.ruoyi.vlstream.test.vlstream.mapper.VlsEventManagementMapper;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@Tag("dev")
class VlsAssistantDataToolsTest {
    @Test void humanReviewScopeIsDistinctFromModelQueueAndDoesNotExposeOpaqueIds() {
        com.ruoyi.vlstream.test.vlstream.pojo.entity.LlmReviewTask row = new com.ruoyi.vlstream.test.vlstream.pojo.entity.LlmReviewTask();
        row.setTenantId("tenant"); row.setReviewStatus("MANUAL_REVIEW"); row.setId(123456789012345678L);
        row.setCreateTime(new java.util.Date(0));
        row.setEventPayloadJson("{\"deviceName\":\"东门摄像机\",\"sourceMessageId\":\"not-for-display\"}");
        com.baomidou.mybatisplus.extension.plugins.pagination.Page<com.ruoyi.vlstream.test.vlstream.pojo.entity.LlmReviewTask> page =
            new com.baomidou.mybatisplus.extension.plugins.pagination.Page<>(1,20,1);
        page.setRecords(Collections.singletonList(row));
        String text = AssistantOperationalDirectory.reviewListing(page,"tenant","MANUAL_REVIEW");
        assertTrue(text.contains("需要人工复核") && text.contains("1970-01-01 08:00:00"));
        assertTrue(text.contains("东门摄像机"));
        assertFalse(text.contains(row.getId().toString()) || text.contains("not-for-display"));
        assertThrows(ServiceException.class, () -> AssistantOperationalDirectory.reviewListing(page,"another","MANUAL_REVIEW"));
        assertTrue(VlsAssistantQuery.instructions().contains("manual_review"));
    }

    private final ObjectMapper json = new ObjectMapper();
    private final AuthorizedVideoCatalog wvp = mock(AuthorizedVideoCatalog.class);
    private final AssistantDeviceDirectory devices = new AssistantDeviceDirectory(wvp);
    private final VlsEventManagementMapper multi = mock(VlsEventManagementMapper.class);
    private final VlsAssistantLocalEvents single = mock(VlsAssistantLocalEvents.class);
    private final VlsEventReportApplicationService mode = mock(VlsEventReportApplicationService.class);
    private final AssistantEventQuery events = new AssistantEventQuery(mode, multi, single, devices);

    @Test void countUsesPermissionScopedTotalAcrossAllPages() {
        when(wvp.page(1, 1)).thenReturn(page(6, 8, 2, row("A", "ONLINE")));
        String answer = devices.answer("all", false);
        assertTrue(answer.contains("16 台设备，其中在线 6 台、离线 8 台、状态未知 2 台"));
        verify(wvp).page(1, 1);
        verifyNoMoreInteractions(wvp);
    }

    @Test void missingOrInconsistentStatsAndChangingPagesNeverProduceZeroOrPartialCounts() {
        ObjectNode first = page(1, 1, 0, row("A", "ONLINE"));
        when(wvp.page(1)).thenReturn(first);
        when(wvp.page(2)).thenReturn(page(0, 2, 0, row("B", "OFFLINE")));
        assertThrows(ServiceException.class, () -> devices.search("all", "B", false));
        first.with("stats").remove("unknown");
        when(wvp.page(1, 1)).thenReturn(first);
        assertThrows(ServiceException.class, () -> devices.answer("all", false));
    }

    @Test void keywordSearchFindsSourceIdBeyondPageOneWithoutReturningOtherFields() {
        ObjectNode second = row("厂门", "OFFLINE");
        second.put("ipAddress", "private-address").withArray("sources").addObject()
            .put("protocol", "VLSTREAM").put("deviceId", "CAM-123");
        when(wvp.page(1)).thenReturn(page(1, 1, 0, row("A", "ONLINE")));
        when(wvp.page(2)).thenReturn(page(1, 1, 0, second));
        String answer = devices.search("offline", "cam-123", true);
        assertTrue(answer.contains("共 1 台"));
        assertTrue(answer.contains("厂门（离线）"));
        assertFalse(answer.contains("private-address"));
    }

    @Test void offlineEventsUseNativeSourceReferenceAndMqttBusinessIdInSingleTenant() {
        ObjectNode row = row("入口", "OFFLINE");
        row.withArray("sources").addObject().put("protocol", "VLSTREAM").put("deviceId", "business-id").put("rowId", "11");
        row.withArray("sources").addObject().put("protocol", "RTSP").put("deviceId", "non-unique-raw").put("rowId", "12");
        when(wvp.page(1)).thenReturn(page(0, 1, 0, row));
        List<String> ids = Arrays.asList("business-id", "RTSP:12");
        Map<String, Object> item = new HashMap<>();
        item.put("name", "测试事件");
        item.put("device_id", "business-id");
        item.put("created_at", "2026-12-01 09:00:00");
        item.put("videoUrl", "secret-media-url");
        Map<String, Object> response = new HashMap<>();
        response.put("count", 1L);
        response.put("list", Collections.singletonList(item));
        LocalDate today = LocalDate.now(ZoneId.of("Asia/Shanghai"));
        when(single.page(today, today, ids, 20)).thenReturn(response);
        String answer = events.answer("today_offline", true);
        assertTrue(answer.contains("测试事件 · 上报设备 business-id"));
        assertFalse(answer.contains("secret-media-url"));
        verifyNoInteractions(multi);
    }

    @Test void emptyOfflineSetNeverFallsThroughToAllEvents() {
        when(wvp.page(1)).thenReturn(page(1, 0, 0, row("A", "ONLINE")));
        assertTrue(events.answer("today_offline", true).contains("共 0 条"));
        verifyNoInteractions(single, multi);
    }

    @Test @SuppressWarnings({"rawtypes", "unchecked"})
    void multiTenantCountsBindTenantEventTimeAndReviewExclusion() {
        String previous = TenantContextHolder.getTenantId();
        try {
            TenantContextHolder.setTenantId("verified-tenant");
            when(mode.isMultiTenant()).thenReturn(true);
            when(multi.selectCount(any())).thenReturn(3L);
            assertTrue(events.answer("week", false).contains("最近七个自然日共 3 条"));
            ArgumentCaptor<Wrapper> query = ArgumentCaptor.forClass(Wrapper.class);
            verify(multi).selectCount(query.capture());
            String sql = query.getValue().getSqlSegment();
            assertTrue(sql.contains("tenant_id") && sql.contains("report_time") && sql.contains("REJECTED"));
            verifyNoInteractions(single, wvp);
        } finally {
            TenantContextHolder.setTenantId(previous);
        }
    }

    @Test void absentPagePermissionStopsEventAndAlgorithmReadsBeforeInvokingServices() {
        SaTokenContext oldContext = SaManager.getSaTokenContext();
        SaTokenDao oldDao = SaManager.getSaTokenDao();
        StpInterface oldPermissions = SaManager.getStpInterface();
        SaTokenDaoDefaultImpl memory = new SaTokenDaoDefaultImpl();
        String previous = TenantContextHolder.getTenantId();
        try {
            SaManager.setSaTokenDao(memory);
            SaManager.setSaTokenContext(new SaTokenContextForThreadLocal());
            MockHttpServletRequest request = new MockHttpServletRequest();
            SaTokenContextForThreadLocalStorage.setBox(new SaRequestForServlet(request),
                new SaResponseForServlet(new MockHttpServletResponse()), new SaStorageForServlet(request));
            SaManager.setStpInterface(new StpInterface() {
                public List<String> getPermissionList(Object id, String type) { return Collections.emptyList(); }
                public List<String> getRoleList(Object id, String type) { return Collections.emptyList(); }
            });
            StpUtil.login("assistant-scope-test");
            TenantContextHolder.setTenantId("verified-tenant");
            AlgorithmCatalogService algorithms = mock(AlgorithmCatalogService.class);
            DataManagementService datasets = mock(DataManagementService.class);
            IVlsAlgorithmTrainingService training = mock(IVlsAlgorithmTrainingService.class);
            IVlsAlgorithmModelService models = mock(IVlsAlgorithmModelService.class);
            CloudAiService cloud = mock(CloudAiService.class);
            ComputeMarketService market = mock(ComputeMarketService.class);
            LlmReviewTaskService review = mock(LlmReviewTaskService.class);
            AssistantOperationalDirectory directory = new AssistantOperationalDirectory(null, market, cloud, review, null);
            VlsAssistantDataTools tools = new VlsAssistantDataTools(devices, events, algorithms, datasets, training, models, null, directory);
            assertThrows(NotPermissionException.class, () -> tools.execute("event_list", "today_offline"));
            assertThrows(NotPermissionException.class, () -> tools.execute("algorithm_stats", "all"));
            assertThrows(NotPermissionException.class, () -> tools.execute("dataset_stats", "all"));
            assertThrows(NotPermissionException.class, () -> tools.execute("training_list", "training"));
            assertThrows(NotPermissionException.class, () -> tools.execute("model_stats", "all"));
            for (String tool : Arrays.asList("cloud_scene_list", "cloud_task_list", "cloud_run_list", "review_task_list", "compute_market_list"))
                assertThrows(NotPermissionException.class, () -> tools.execute(tool, "all"));
            verifyNoInteractions(cloud, review, market);
            assertThrows(ServiceException.class, () -> tools.execute("device_list", "foreign-tenant"));
            assertThrows(ServiceException.class, () -> tools.execute("run_sql", "all"));
            TenantContextHolder.clear();
            for (String tool : Arrays.asList("algorithm_stats", "dataset_stats", "training_stats", "model_stats")) {
                ServiceException missingTenant = assertThrows(ServiceException.class, () -> tools.execute(tool, "all"));
                assertTrue(missingTenant.getMessage().contains("租户"));
            }
            verifyNoInteractions(wvp, single, multi, algorithms, datasets, training, models);
        } finally {
            TenantContextHolder.setTenantId(previous);
            SaTokenContextForThreadLocalStorage.clearBox();
            SaManager.setSaTokenDao(oldDao);
            SaManager.setSaTokenContext(oldContext);
            SaManager.setStpInterface(oldPermissions);
            memory.endRefreshThread();
        }
    }

    @Test void lookupUsesTheSavedDirectoryIdEvenIfSameNamedRowsHaveMoved() {
        when(wvp.page(1)).thenReturn(page(1,1,0,row("other","OFFLINE").put("deviceName","同名")));
        when(wvp.page(2)).thenReturn(page(1,1,0,row("original","ONLINE").put("deviceName","同名")));
        assertEquals("刚才列表的第 1 台是“同名”，当前在线。",devices.statusForReference("original",1));
        assertThrows(ServiceException.class,()->devices.statusForReference("no-longer-visible",1));
    }

    @Test void continuationChecksVisiblePrefixAndRetainsTheOriginalKeyword() {
        ObjectNode first=page(3,0,0,row("A","ONLINE").put("deviceName","北门"));
        first.withArray("rows").add(row("B","ONLINE").put("deviceName","南门"));
        first.withArray("rows").add(row("C","ONLINE").put("deviceName","北厂"));
        when(wvp.page(1)).thenReturn(first);
        java.util.List<String> cursor=Arrays.asList("all","北","0","1",org.apache.commons.codec.digest.DigestUtils.sha256Hex("\nA"));
        String next=devices.nextPage(cursor);
        assertTrue(next.contains("从第 2 台开始"));
        assertTrue(next.contains("北厂（在线）"));
        assertFalse(next.contains("南门"));
        ((ObjectNode)first.path("rows").get(0)).put("id","replaced");
        assertThrows(ServiceException.class,()->devices.nextPage(cursor));
    }

    private ObjectNode page(int online, int offline, int unknown, ObjectNode row) {
        int total = online + offline + unknown;
        ObjectNode page = json.createObjectNode().put("total", total);
        page.putObject("stats").put("total", total).put("online", online).put("offline", offline).put("unknown", unknown);
        page.putArray("rows").add(row);
        return page;
    }

    private ObjectNode row(String name, String state) {
        return json.createObjectNode().put("id", name).put("deviceName", name).put("status", state);
    }
}
