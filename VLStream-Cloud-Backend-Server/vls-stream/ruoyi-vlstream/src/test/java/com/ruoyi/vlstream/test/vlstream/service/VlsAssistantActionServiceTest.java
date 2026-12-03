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
import com.fasterxml.jackson.databind.ObjectMapper;
import com.ruoyi.common.core.domain.model.LoginUser;
import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.common.helper.LoginHelper;
import com.ruoyi.common.helper.TenantContextHolder;
import com.ruoyi.vlstream.test.vlstream.data.DataManagementService;
import com.ruoyi.vlstream.test.vlstream.data.AnnotationTaskType;
import com.ruoyi.vlstream.test.vlstream.data.DatasetCleanupService;
import com.ruoyi.vlstream.test.vlstream.pojo.entity.AlgorithmAnnotation;
import com.ruoyi.vlstream.test.vlstream.pojo.entity.AlgorithmRepository;
import org.junit.jupiter.api.*;
import org.redisson.api.RBucket;
import org.redisson.api.RedissonClient;
import org.redisson.client.codec.StringCodec;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.util.*;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@Tag("dev")
class VlsAssistantActionServiceTest {
    private final SaTokenContext oldContext = SaManager.getSaTokenContext();
    private final SaTokenDao oldDao = SaManager.getSaTokenDao();
    private final StpInterface oldPermissions = SaManager.getStpInterface();
    private final SaTokenDaoDefaultImpl dao = new SaTokenDaoDefaultImpl();
    private final List<String> permissions = new ArrayList<>(Arrays.asList(
        "vls:menu:algorithm-management", "vls:menu:data-management", "vls:menu:algorithm-standard"));
    private final AlgorithmCatalogService catalog = mock(AlgorithmCatalogService.class);
    private final DataManagementService data = mock(DataManagementService.class);
    private final DatasetCleanupService cleanup = mock(DatasetCleanupService.class);
    private final RedissonClient redis = mock(RedissonClient.class);
    private final Map<String, String> store = new HashMap<>();
    private final VlsAssistantActionService service = new VlsAssistantActionService(catalog, data, cleanup, redis, new ObjectMapper());

    @BeforeEach void setUp() {
        SaManager.setSaTokenDao(dao);
        SaManager.setSaTokenContext(new SaTokenContextForThreadLocal());
        StpInterface acl = mock(StpInterface.class);
        when(acl.getPermissionList(any(), anyString())).thenReturn(permissions);
        SaManager.setStpInterface(acl);
        signIn("user-20");
        when(redis.getBucket(anyString(), eq(StringCodec.INSTANCE))).thenAnswer(call -> bucket(call.getArgument(0)));
    }
    private void signIn(String user) {
        MockHttpServletRequest request = new MockHttpServletRequest();
        SaStorageForServlet storage = new SaStorageForServlet(request);
        SaTokenContextForThreadLocalStorage.setBox(new SaRequestForServlet(request),
            new SaResponseForServlet(new MockHttpServletResponse()), storage);
        TenantContextHolder.setTenantId("tenant-1");
        LoginUser actor = new LoginUser();
        actor.setUserId(user);
        actor.setTenantId("tenant-1");
        StpUtil.login(user);
        storage.set(LoginHelper.LOGIN_USER_KEY, actor);
        storage.set(LoginHelper.USER_KEY, actor.getUserId());
    }
    @AfterEach void restore() {
        TenantContextHolder.clear();
        SaTokenContextForThreadLocalStorage.clearBox();
        SaManager.setStpInterface(oldPermissions);
        SaManager.setSaTokenDao(oldDao);
        SaManager.setSaTokenContext(oldContext);
        dao.endRefreshThread();
    }
    @SuppressWarnings("unchecked")
    private RBucket<String> bucket(String key) {
        RBucket<String> bucket = mock(RBucket.class);
        when(bucket.trySet(anyString(), anyLong(), any(TimeUnit.class)))
            .thenAnswer(call -> store.putIfAbsent(key, call.getArgument(0)) == null);
        doAnswer(call -> store.put(key, call.getArgument(0))).when(bucket).set(anyString(), anyLong(), any(TimeUnit.class));
        when(bucket.get()).thenAnswer(call -> store.get(key));
        when(bucket.getAndDelete()).thenAnswer(call -> store.remove(key));
        when(bucket.delete()).thenAnswer(call -> store.remove(key) != null);
        return bucket;
    }
    private static AlgorithmAnnotation dataset(long id, String name) {
        AlgorithmAnnotation row = new AlgorithmAnnotation();
        row.setId(id);
        row.setAnnotationName(name);
        return row;
    }
    @Test void localFeedbackCollectsMissingClassificationAndWritesTheAuthoritativeReceipt() {
        permissions.add("active-safety:events:list");
        AssistantIncidentOperations.LocalFeedback local = mock(AssistantIncidentOperations.LocalFeedback.class);
        AssistantIncidentOperations incidents = new AssistantIncidentOperations(service, mock(VlsEventReportApplicationService.class),
            mock(LlmReviewTaskService.class), mock(IVlsEventManagementService.class), local, null, null, null, null);
        VlsAssistantService.Request request = new VlsAssistantService.Request();
        request.setConversationId(UUID.randomUUID().toString());
        request.setRequestId(UUID.randomUUID().toString());
        request.setQuestion("把事件 alarm-101-1 改为已完成，处理结果：已修复");
        VlsAssistantService.Answer clarified = incidents.handle(request, null);
        assertTrue(clarified.getAnswer().contains("请补充判定"));
        verifyNoInteractions(local);
        request.setQuestion("真实告警");
        request.setRequestId(UUID.randomUUID().toString());
        assertNull(incidents.handle(request, null));
        request.setClarificationId(clarified.getClarificationId());
        assertTrue(incidents.handle(request, null).getAnswer().contains("alarm-101-1"));
        assertTrue(incidents.handle(request, null).getAnswer().contains("alarm-101-1"));
        verify(local).feedback("alarm-101-1", "真实告警", "已完成", "已修复");
        request.setRequestId(UUID.randomUUID().toString());
        request.setQuestion("误报");
        assertThrows(ServiceException.class, () -> incidents.handle(request, null));
    }

    @Test void submittingAReviewRequiresTheOriginalGrantsAndReturnsTheRealPendingTask() {
        permissions.addAll(Arrays.asList("active-safety:events:list", "vls:menu:llm-review-tasks"));
        LlmReviewTaskService reviews = mock(LlmReviewTaskService.class);
        AssistantIncidentOperations incidents = new AssistantIncidentOperations(service, mock(VlsEventReportApplicationService.class),
            reviews, null, null, null, null, null, null);
        VlsAssistantService.Request request = new VlsAssistantService.Request();
        request.setQuestion("立即复核事件 alarm-101-1");
        String previewId = incidents.handle(request, null).getPreview().getId().substring(7);
        verifyNoInteractions(reviews);
        permissions.remove("vls:menu:llm-review-tasks");
        assertThrows(NotPermissionException.class, () -> incidents.confirmReview(previewId));
        permissions.add("vls:menu:llm-review-tasks");
        com.ruoyi.vlstream.test.vlstream.pojo.entity.LlmReviewTask task = new com.ruoyi.vlstream.test.vlstream.pojo.entity.LlmReviewTask();
        task.setTenantId("tenant-1"); task.setId(51L); task.setReviewStatus("PENDING");
        when(reviews.reviewExistingEvent("alarm-101-1")).thenReturn(task);
        assertTrue(incidents.confirmReview(previewId).getMessage().contains("PENDING"));
        assertThrows(ServiceException.class, () -> incidents.confirmReview(previewId));
        verify(reviews).reviewExistingEvent("alarm-101-1");
    }
    @Test void createReturnsSameReceiptAndRejectsChangedReplay() {
        String id = UUID.randomUUID().toString();
        when(data.saveProject(isNull(), any())).thenReturn(dataset(501, "training"));
        String first = service.execute(id, "dataset_create", null, "training", null).getMessage();
        assertTrue(first.contains("501"));
        assertEquals(first, service.execute(id, "dataset_create", null, "training", null).getMessage());
        assertThrows(ServiceException.class, () -> service.execute(id, "dataset_create", null, "different", null));
        verify(data).saveProject(isNull(), argThat(project -> project.getProjectCode().equals("DS-" + id)));
    }
    @Test void typedCreationPreservesTheDatasetShapeOnRetry() {
        String id = UUID.randomUUID().toString();
        when(data.saveProject(isNull(), any())).thenReturn(dataset(502, "north"));
        String result = service.execute(id, "dataset_create", null, "north", null, AnnotationTaskType.SEMANTIC_SEGMENTATION).getResourceId();
        assertEquals("502", result);
        assertEquals(result, service.execute(id, "dataset_create", null, "north", null, AnnotationTaskType.SEMANTIC_SEGMENTATION).getResourceId());
        assertThrows(ServiceException.class, () -> service.execute(id, "dataset_create", null, "north", null, AnnotationTaskType.CLASSIFICATION));
        verify(data).saveProject(isNull(), argThat(project -> "semantic_segmentation".equals(project.getAnnotationType())));
    }
    @Test void renameUsesTheResolvedIdAndOriginalName() {
        when(data.projectsNamed("east")).thenReturn(Collections.singletonList(dataset(47, "east")));
        service.execute(UUID.randomUUID().toString(), "dataset_rename", "east", "west", null);
        verify(data).renameProject(47L, "east", "west");
        when(data.projectsNamed("same")).thenReturn(Arrays.asList(dataset(2, "same"), dataset(3, "same")));
        assertThrows(ServiceException.class, () -> service.execute(UUID.randomUUID().toString(), "dataset_rename", "same", "west", null));
        verify(data, times(1)).renameProject(anyLong(), anyString(), anyString());
    }
    @Test void deleteIsBoundToExactIdNameSessionAndTenantAndConsumedOnlyOnce() {
        when(cleanup.nameForDeletion(47L)).thenReturn("old");
        String impact = "含 8 个样本、1 个版本、1 个就绪训练包";
        when(cleanup.describeImpact(47L)).thenReturn(impact);
        VlsAssistantActionService.Preview preview = service.preview("dataset_delete", "#47", null, null);
        assertTrue(preview.getSummary().contains(impact));
        String id = preview.getId();
        verify(cleanup).describeImpact(47L);
        verify(cleanup).nameForDeletion(47L);
        verifyNoMoreInteractions(cleanup);
        assertThrows(ServiceException.class, () -> service.execute(UUID.randomUUID().toString(), "dataset_delete", "#47", null, null));
        TenantContextHolder.setTenantId("tenant-2");
        assertThrows(ServiceException.class, () -> service.confirm(id));
        TenantContextHolder.setTenantId("tenant-1");
        when(cleanup.delete(47L, "old", impact)).thenReturn(true);
        assertEquals("47", service.confirm(id).getResourceId());
        assertThrows(ServiceException.class, () -> service.confirm(id));
        verify(cleanup).delete(47L, "old", impact);
    }
    @Test void cancelledRevokedAndForeignRequestsCannotDelete() {
        when(cleanup.nameForDeletion(1L)).thenReturn("old");
        String cancelled = service.preview("dataset_delete", "#1", null, null).getId();
        service.cancel(cancelled);
        assertThrows(ServiceException.class, () -> service.confirm(cancelled));
        String denied = service.preview("dataset_delete", "#1", null, null).getId();
        String others = service.preview("dataset_delete", "#1", null, null).getId();
        permissions.remove("vls:menu:algorithm-standard");
        assertThrows(NotPermissionException.class, () -> service.confirm(denied));
        permissions.add("vls:menu:algorithm-standard");
        signIn("user-21");
        assertThrows(ServiceException.class, () -> service.confirm(others));
        verify(cleanup, times(3)).describeImpact(1L);
        verify(cleanup, times(3)).nameForDeletion(1L);
        verifyNoMoreInteractions(cleanup);
    }
    @Test void categoryDeletesStillRespectBusinessChecks() {
        AlgorithmRepository c = new AlgorithmRepository();
        c.setId(5L); c.setName("site");
        when(catalog.categories()).thenReturn(Collections.singletonList(c));
        String confirmed = service.preview("category_delete", "site", null, null).getId();
        when(catalog.deleteCategories(Collections.singletonList(5L), "site")).thenThrow(new ServiceException("分类拥有下级"));
        assertThrows(ServiceException.class, () -> service.confirm(confirmed));
        verify(catalog).deleteCategories(Collections.singletonList(5L), "site");
    }
}
