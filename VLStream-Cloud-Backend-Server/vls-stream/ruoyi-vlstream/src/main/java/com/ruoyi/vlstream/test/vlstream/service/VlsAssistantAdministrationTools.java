package com.ruoyi.vlstream.test.vlstream.service;

import cn.dev33.satoken.stp.StpUtil;
import com.ruoyi.common.core.domain.PageQuery;
import com.ruoyi.common.core.page.TableDataInfo;
import com.ruoyi.workorder.domain.vo.WorkOrderVo;
import com.ruoyi.common.core.domain.entity.SysDeptView;
import com.ruoyi.common.core.domain.entity.SysRole;
import com.ruoyi.common.core.domain.entity.SysUser;
import com.ruoyi.common.core.domain.model.LoginUser;
import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.common.helper.LoginHelper;
import com.ruoyi.common.interceptor.AuthorizationInterceptor;
import com.ruoyi.common.utils.redis.RedisUtils;
import com.ruoyi.flowable.core.domain.ProcessQuery;
import com.ruoyi.system.service.ISysDeptService;
import com.ruoyi.system.service.ISysRoleService;
import com.ruoyi.system.service.ISysUserService;
import com.ruoyi.workorder.domain.bo.WorkOrderBo;
import com.ruoyi.workorder.service.IWorkOrderService;
import lombok.RequiredArgsConstructor;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Service;

/** The same permission checks and scoped page queries as the directory and work-order screens. */
@Service
@RequiredArgsConstructor
public class VlsAssistantAdministrationTools {
    private final ISysUserService users;
    private final ISysRoleService roles;
    private final ISysDeptService departments;
    private final IWorkOrderService workOrders;

    public String execute(String tool, String scope) {
        LoginUser login = LoginHelper.getLoginUser();
        if (login == null || StringUtils.isAnyBlank(login.getUserId(), login.getTenantId())) {
            throw new ServiceException("请重新登录后查询。", 401);
        }
        PageQuery page = new PageQuery();
        page.setPageSize(1);
        if ("work_order_count".equals(tool) || "work_order_list".equals(tool)) {
            boolean list = "work_order_list".equals(tool);
            if (list) page.setPageSize(VlsAssistantDataTools.LIST_LIMIT);
            return workOrders(scope, login, page, list);
        }
        String status = directoryStatus(scope);
        String qualifier = "enabled".equals(scope) ? "已启用" : "disabled".equals(scope) ? "已停用" : "可见";
        switch (tool) {
            case "user_count":
                StpUtil.checkPermission("system:user:list");
                SysUser user = new SysUser();
                user.setStatus(status);
                return "用户管理中" + qualifier + "的用户共 " + users.selectPageUserList(user, page).getTotal() + " 人。";
            case "role_count":
                StpUtil.checkPermission("system:role:list");
                SysRole role = new SysRole();
                role.setStatus(status);
                return "角色管理中" + qualifier + "的角色共 " + roles.selectPageRoleList(role, page).getTotal() + " 个。";
            case "department_count":
                StpUtil.checkPermission("system:dept:list");
                SysDeptView dept = new SysDeptView();
                dept.setStatus(status);
                return "部门管理中" + qualifier + "的部门共 " + departments.selectDeptList(dept).size() + " 个。";
            default:
                throw new ServiceException("未接入这项管理查询。", 422);
        }
    }

    private static String directoryStatus(String scope) {
        switch (scope) {
            case "all": return null;
            case "enabled": return "0";
            case "disabled": return "1";
            default: throw new ServiceException("不支持这个目录筛选条件。", 422);
        }
    }

    private String workOrders(String scope, LoginUser login, PageQuery page, boolean list) {
        // Work-order services use Flowable's user and tenant IDs for their scoped task queries.
        SysUser actor = new SysUser();
        actor.setUserId(login.getUserId());
        actor.setTenantId(login.getTenantId());
        ProcessQuery query = new ProcessQuery();
        query.setCategoryType("WorkOrderAppAll");
        WorkOrderBo bo = new WorkOrderBo();
        switch (scope) {
            case "my_finished":
            case "my_processing":
            case "my":
                StpUtil.checkPermissionOr("active-safety:workorder:my", "workflow:workorder:selectPageOwnWorkOrderList");
                String label = "我发起的工单";
                if ("my_finished".equals(scope)) {
                    bo.setWorkorderStatus("completed");
                    label = "我发起且状态为已完成的工单";
                } else if ("my_processing".equals(scope)) {
                    bo.setWorkorderStatus("processing");
                    label = "我发起且状态为处理中的工单";
                }
                return describeOrders(label, workOrders.selectPageOwnWorkOrderList(query, bo, page, actor), list);
            case "pending":
                StpUtil.checkPermissionOr("active-safety:workorder:pending", "workflow:workorder:selectPageTodoWorkOrderList");
                return describeOrders("我的待办工单", workOrders.selectPageTodoWorkOrderList(query, bo, page, actor), list);
            case "completed":
                StpUtil.checkPermissionOr("active-safety:workorder:completed", "workflow:workorder:selectPageFinishedWorkOrderList");
                return describeOrders("我的已办工单", workOrders.selectPageFinishedWorkOrderList(query, bo, page, actor), list);
            case "claimable":
                StpUtil.checkPermissionOr("active-safety:workorder:claimable", "workflow:workorder:claimWorkOrderList");
                SysUser candidate = requireCandidate(login, RedisUtils.getCacheObject(AuthorizationInterceptor.getToken()));
                return describeOrders("我可签收的工单", workOrders.selectPageClaimWorkOrderList(query, bo, page, candidate), list);
            default:
                throw new ServiceException("请指定要查我发起、待办、已办或可签收的工单。", 422);
        }
    }

    private static final java.time.format.DateTimeFormatter ORDER_TIME = java.time.format.DateTimeFormatter
        .ofPattern("yyyy-MM-dd HH:mm:ss").withZone(java.time.ZoneId.of("Asia/Shanghai"));

    private static String orderStatus(String status) {
        switch (StringUtils.defaultString(status)) {
            case "pendingDispatch": return "待派单";
            case "pendingOrders": return "待接单";
            case "processing": return "处理中";
            case "referred": return "已转办";
            case "Returned": return "已退回";
            case "return": return "待回访";
            case "completed": return "已完成";
            case "closed": return "已关闭";
            case "toBeEvaluated": return "待评价";
            default: return "";
        }
    }

    private static String describeOrders(String label, TableDataInfo<WorkOrderVo> page, boolean list) {
        StringBuilder text = new StringBuilder(label).append("共 ").append(page.getTotal()).append(" 条。");
        if (!list || page.getTotal() == 0) return text.toString();
        if (page.getRows() == null || page.getRows().isEmpty()) throw new ServiceException("未取得当前工单清单，请重新查询。");
        text.append("\n列出 ").append(page.getRows().size()).append(" 项");
        for (WorkOrderVo row : page.getRows()) {
            text.append("\n").append(StringUtils.defaultIfBlank(row.getTitle(), "未命名工单"));
            if (StringUtils.isNotBlank(row.getTaskName())) text.append(" · ").append(row.getTaskName());
            String status = orderStatus(row.getWorkorderStatus());
            if (!status.isEmpty()) text.append(" · ").append(status);
            if (row.getCreateTime() != null) text.append(" · ").append(ORDER_TIME.format(row.getCreateTime().toInstant()));
        }
        return text.toString();
    }

    static SysUser requireCandidate(LoginUser login, SysUser candidate) {
        if (candidate == null || !login.getUserId().equals(candidate.getUserId())
            || !login.getTenantId().equals(candidate.getTenantId()))
            throw new ServiceException("工单会话不一致，请重新登录。", 403);
        return candidate;
    }
}
