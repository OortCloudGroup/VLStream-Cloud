package com.ruoyi.vlstream.test.vlstream.service;

import cn.dev33.satoken.stp.StpUtil;
import com.ruoyi.common.core.domain.PageQuery;
import com.ruoyi.common.core.domain.entity.SysDeptView;
import com.ruoyi.common.core.domain.entity.SysRole;
import com.ruoyi.common.core.domain.entity.SysUser;
import com.ruoyi.common.core.domain.model.LoginUser;
import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.common.helper.LoginHelper;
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
        if ("work_order_count".equals(tool)) {
            return workOrderCount(scope, login, page);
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

    private String workOrderCount(String scope, LoginUser login, PageQuery page) {
        // Work-order services use Flowable's user and tenant IDs for their scoped task queries.
        SysUser actor = new SysUser();
        actor.setUserId(login.getUserId());
        actor.setTenantId(login.getTenantId());
        ProcessQuery query = new ProcessQuery();
        query.setCategoryType("WorkOrderAppAll");
        WorkOrderBo bo = new WorkOrderBo();
        switch (scope) {
            case "my":
                StpUtil.checkPermissionOr("active-safety:workorder:my", "workflow:workorder:selectPageOwnWorkOrderList");
                return "我发起的工单共 " + workOrders.selectPageOwnWorkOrderList(query, bo, page, actor).getTotal() + " 条。";
            case "pending":
                StpUtil.checkPermissionOr("active-safety:workorder:pending", "workflow:workorder:selectPageTodoWorkOrderList");
                return "我的待办工单共 " + workOrders.selectPageTodoWorkOrderList(query, bo, page, actor).getTotal() + " 条。";
            case "completed":
                StpUtil.checkPermissionOr("active-safety:workorder:completed", "workflow:workorder:selectPageFinishedWorkOrderList");
                return "我的已办工单共 " + workOrders.selectPageFinishedWorkOrderList(query, bo, page, actor).getTotal() + " 条。";
            case "claimable":
                StpUtil.checkPermissionOr("active-safety:workorder:claimable", "workflow:workorder:claimWorkOrderList");
                return "我可签收的工单共 " + workOrders.selectPageClaimWorkOrderList(query, bo, page, actor).getTotal() + " 条。";
            default:
                throw new ServiceException("请指定要查我发起、待办、已办或可签收的工单。", 422);
        }
    }
}
