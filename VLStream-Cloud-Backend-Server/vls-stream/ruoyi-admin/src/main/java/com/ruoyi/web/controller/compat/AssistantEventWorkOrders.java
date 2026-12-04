package com.ruoyi.web.controller.compat;

import cn.dev33.satoken.stp.StpUtil;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.ruoyi.common.core.domain.PageQuery;
import com.ruoyi.common.core.domain.entity.SysUser;
import com.ruoyi.common.core.page.TableDataInfo;
import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.common.interceptor.AuthorizationInterceptor;
import com.ruoyi.common.utils.redis.RedisUtils;
import com.ruoyi.flowable.core.domain.ProcessQuery;
import com.ruoyi.vlstream.test.vlstream.cloudai.CloudAiService;
import com.ruoyi.vlstream.test.vlstream.service.AssistantIncidentOperations;
import com.ruoyi.vlstream.test.vlstream.service.VlsAssistantActionService;
import com.ruoyi.workflow.domain.bo.ProcessStartBo;
import com.ruoyi.workflow.domain.bo.WfModelBo;
import com.ruoyi.workflow.domain.bo.WfTaskBo;
import com.ruoyi.workflow.domain.bo.WorkOrderAppBo;
import com.ruoyi.workflow.domain.vo.WfModelVo;
import com.ruoyi.workflow.domain.vo.WfDetailVo;
import com.ruoyi.workflow.domain.vo.WorkOrderAppVo;
import com.ruoyi.workflow.service.IWfProcessService;
import com.ruoyi.workflow.service.IWfTaskService;
import com.ruoyi.workflow.service.WorkOrderPageQueryService;
import com.ruoyi.workflow.service.WorkflowOwnershipService;
import com.ruoyi.workflow.mapper.WorkflowOwnershipMapper;
import com.ruoyi.system.service.ISysUserService;
import com.ruoyi.workorder.domain.WorkOrder;
import com.ruoyi.workorder.domain.bo.WorkOrderBo;
import com.ruoyi.workorder.domain.vo.WorkOrderVo;
import com.ruoyi.workorder.service.IWorkOrderService;
import lombok.RequiredArgsConstructor;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/** Start the selected event workflow and link its receipt in one local transaction. */
@Service
@RequiredArgsConstructor
public class AssistantEventWorkOrders implements AssistantIncidentOperations.EventOrders {
    // wk_approval_button uses 2 for transfer and 5 for dispatch. History comment types are a separate dictionary.
    static final String TRANSFER_BUTTON = "2";
    private final LocationTaskCompatService events;
    private final WorkOrderPageQueryService options;
    private final WorkflowOwnershipService ownership;
    private final IWfProcessService processes;
    private final IWfTaskService tasks;
    private final IWorkOrderService orders;
    private final ObjectMapper json;
    private final ISysUserService members;
    private final WorkflowOwnershipMapper workflowState;

    @Override
    public List<String> choices(String eventId) {
        event(eventId, creationUser());
        return models().stream().map(WfModelVo::getModelName).collect(Collectors.toList());
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public VlsAssistantActionService.Result create(String eventId, String workflow, String classification, String requestId) {
        SysUser actor = creationUser();
        ownership.requireVerifiedLocalEvent(actor.getTenantId(), eventId);
        Map<?, ?> event = event(eventId, actor);
        List<WfModelVo> matches = models().stream()
            .filter(row -> workflow.equals(row.getModelName()) || workflow.equals(row.getModelKey())).collect(Collectors.toList());
        if (matches.size() != 1) throw new ServiceException("未能唯一匹配当前租户已部署的工单流程，请重新选择。", 409);
        WfModelVo model = matches.get(0);
        if (event.get("work_order_data") instanceof Map) {
            Map<?, ?> link = (Map<?, ?>) event.get("work_order_data");
            WorkOrder existing = orders.getById(String.valueOf(link.get("id")));
            if (existing == null || !actor.getTenantId().equals(existing.getTenantId())
                || !eventId.equals(existing.getEventNumber()) || StringUtils.isBlank(existing.getProcInsId())
                || !existing.getProcInsId().equals(link.get("procInsId"))
                || !ownership.isRecordedWorkOrder(actor.getTenantId(), existing.getProcInsId())) {
                throw new ServiceException("事件关联的原工单无法核实。", 409);
            }
            if (!model.getModelKey().equals(existing.getProcessKey()))
                throw new ServiceException("事件已关联其他流程的工单 " + existing.getWorkorderNumber() + "，请先核实原工单。", 409);
            return receipt(eventId, existing, "已关联");
        }
        if (!"2".equals(String.valueOf(event.get("status"))) || !"0".equals(String.valueOf(event.get("mod_status")))
            || "1".equals(String.valueOf(event.get("work_order_status")))) {
            throw new ServiceException("仅待确认且未转工单的主动安全告警可在事件确认时创建工单。", 409);
        }
        if (!"真实告警".equals(classification) && !"误报".equals(classification))
            throw new ServiceException("请补充告警判定。", 422);
        ProcessStartBo start = request(eventId, event, model, requestId);
        String instance = processes.startVerifiedEventWorkOrder(start, actor);
        WorkOrder order = start.getWorkOrder();
        if (order == null || StringUtils.isAnyBlank(instance, order.getWorkorderNumber(), order.getId())
            || !instance.equals(order.getProcInsId()) || !eventId.equals(order.getEventNumber())
            || !actor.getTenantId().equals(order.getTenantId())) throw new ServiceException("工单创建结果无法核实。", 409);
        Map<String, Object> feedback = new LinkedHashMap<>();
        feedback.put("id", eventId);
        feedback.put("mod_status", "真实告警".equals(classification) ? 1 : 3);
        feedback.put("status", 1);
        feedback.put("work_order_status", 1);
        feedback.put("work_order_data", json.convertValue(order, Map.class));
        feedback.put("describe", "事件确认并转工单 " + order.getWorkorderNumber());
        LocationTaskResult<?> saved = events.activeSafetyFeedback(feedback, context(actor));
        if (saved.getCode() != 200) throw new ServiceException(saved.getMsg(), 409);
        return receipt(eventId, order, "已确认并创建");
    }

    private static VlsAssistantActionService.Result receipt(String eventId, WorkOrder order, String action) {
        return new VlsAssistantActionService.Result("事件 " + eventId + " " + action + "工单 " + order.getWorkorderNumber()
            + "，流程实例 " + order.getProcInsId() + "。", order.getId());
    }

    @Override
    public WorkOrderVo approvedTask(String number) {
        StpUtil.checkPermission("workflow:process:complete");
        return offeredTask(number, "0", currentUser());
    }

    private WorkOrderVo offeredTask(String number, String operation, SysUser actor) {
        StpUtil.checkPermissionOr("active-safety:workorder:pending", "workflow:workorder:selectPageTodoWorkOrderList");
        StpUtil.checkPermission("workflow:process:detail");
        ProcessQuery query = new ProcessQuery();
        query.setCategoryType("WorkOrderAppAll");
        WorkOrderBo filter = new WorkOrderBo();
        filter.setWorkorderNumber(number);
        PageQuery page = new PageQuery();
        page.setPageNum(1);
        page.setPageSize(2);
        TableDataInfo<WorkOrderVo> rows = orders.selectPageTodoWorkOrderList(query, filter, page, actor);
        if (rows.getTotal() != 1 || rows.getRows() == null || rows.getRows().size() != 1)
            throw new ServiceException("未能在当前账号的待办中唯一定位此工单节点。", 409);
        WorkOrderVo task = rows.getRows().get(0);
        if (!number.equals(task.getWorkorderNumber()) || StringUtils.isAnyBlank(task.getTaskId(), task.getProcInsId(), task.getId()))
            throw new ServiceException("工单与办理节点不一致。", 409);
        ownership.requireForTask(task.getTaskId(), task.getProcInsId());
        WfDetailVo view = processes.queryProcessDetail(task.getProcInsId(), task.getTaskId(), actor, false);
        if (view == null || view.getButtonsMap() == null || !offersOperation(view.getButtonsMap().get("buttonOprArr"), operation)
            || view.getTaskFormData() != null && !view.getTaskFormData().isEmpty()) return null;
        return task;
    }

    // Older models use a concatenated button string. Token 10 is a different operation.
    static boolean offersApproval(String buttons) {
        return offersOperation(buttons, "0");
    }

    static boolean offersOperation(String buttons, String code) {
        if (StringUtils.isBlank(buttons)) return false;
        if (buttons.matches("[0-9]+")) return buttons.replace("10", "").contains(code);
        return java.util.Arrays.asList(buttons.trim().split("[,，\\s]+")).contains(code);
    }

    @Override
    public boolean assignedToCurrent(String instance, String task) {
        SysUser actor = currentUser();
        return workflowState.assignedTaskRevision(actor.getTenantId(), instance, task, actor.getUserId(), false) != null;
    }

    @Override
    public AssistantIncidentOperations.Transfer previewTransfer(String number, String member) {
        StpUtil.checkPermission("workflow:process:transfer");
        SysUser actor = currentUser();
        WorkOrderVo task = offeredTask(number, TRANSFER_BUTTON, actor);
        if (task == null) throw new ServiceException("当前节点需要通过原工单表单办理，或流程未开放转办。", 409);
        SysUser recipient = recipient(actor, member);
        Integer revision = workflowState.assignedTaskRevision(actor.getTenantId(), task.getProcInsId(), task.getTaskId(), actor.getUserId(), false);
        if (revision == null) throw new ServiceException("该节点已不在你的待办中。", 409);
        return new AssistantIncidentOperations.Transfer(number, task.getProcInsId(), task.getTaskId(), task.getTaskName(),
            actor.getUserId(), recipient.getUserId(), recipient.getUserName(), revision);
    }

    SysUser recipient(SysUser actor, String selection) {
        String[] parts = selection.split("#", 2);
        SysUser filter = new SysUser();
        filter.setStatus("0");
        filter.setUserName(parts[0]);
        if (parts.length == 2) filter.setUserId(parts[1]);
        List<SysUser> matches = members.selectUserList(filter).stream().filter(row -> actor.getTenantId().equals(row.getTenantId())
            && parts[0].equals(row.getUserName()) && "0".equals(row.getStatus()) && "0".equals(row.getDelFlag())
            && !actor.getUserId().equals(row.getUserId()) && (parts.length == 1 || parts[1].equals(row.getUserId())))
            .collect(Collectors.toList());
        if (matches.isEmpty()) throw new ServiceException("当前账号的成员目录中没有这个可接收工单的成员。", 422);
        if (matches.size() > 1) throw new ServiceException("存在同名成员，请重新指定姓名及编号：" + matches.stream().limit(10)
            .map(row -> row.getUserName() + "#" + row.getUserId()).collect(Collectors.joining("、")), 422);
        return matches.get(0);
    }

    @Override
    @Transactional(rollbackFor = Exception.class, isolation = org.springframework.transaction.annotation.Isolation.READ_COMMITTED)
    public VlsAssistantActionService.Result transfer(AssistantIncidentOperations.Transfer expected) {
        StpUtil.checkPermission("workflow:process:transfer");
        SysUser actor = currentUser();
        if (!actor.getUserId().equals(expected.getSenderId())) throw new ServiceException("转办确认与当前办理人不一致。", 403);
        Integer revision = workflowState.assignedTaskRevision(actor.getTenantId(), expected.getInstanceId(), expected.getTaskId(), actor.getUserId(), true);
        if (revision == null || revision != expected.getRevision()) throw new ServiceException("工单已流转，请重新核对当前节点。", 409);
        AssistantIncidentOperations.Transfer current = previewTransfer(expected.getNumber(), expected.getRecipientName() + "#" + expected.getRecipientId());
        if (!expected.equals(current)) throw new ServiceException("转办节点或接收成员已变化，请重新确认。", 409);
        WfTaskBo input = new WfTaskBo();
        input.setProcInsId(expected.getInstanceId());
        input.setTaskId(expected.getTaskId());
        input.setUserId(current.getRecipientId());
        tasks.transferTask(input);
        if (workflowState.assignedTaskRevision(actor.getTenantId(), current.getInstanceId(), current.getTaskId(), current.getRecipientId(), false) == null)
            throw new ServiceException("未能核实原节点已转给指定成员。", 409);
        return new VlsAssistantActionService.Result("工单 " + expected.getNumber() + " 的节点“" + expected.getTaskName()
            + "”已转办给 " + current.getRecipientName() + "，任务编号 " + current.getTaskId() + "。", current.getTaskId());
    }

    @Override
    @Transactional(rollbackFor = Exception.class, isolation = org.springframework.transaction.annotation.Isolation.READ_COMMITTED)
    public VlsAssistantActionService.Result complete(String number, String instance, String taskId, String comment) {
        WorkOrderVo task = approvedTask(number);
        if (task == null || !instance.equals(task.getProcInsId()) || !taskId.equals(task.getTaskId()))
            throw new ServiceException("工单已流转，请重新核对当前节点。", 409);
        SysUser actor = currentUser();
        if (workflowState.assignedTaskRevision(actor.getTenantId(), instance, taskId, actor.getUserId(), true) == null)
            throw new ServiceException("该节点已不在你的待办中。", 409);
        WfTaskBo input = new WfTaskBo();
        input.setTaskId(taskId);
        input.setProcInsId(instance);
        input.setComment(comment);
        tasks.complete(input);
        WorkOrder saved = orders.getById(task.getId());
        if (saved == null || !instance.equals(saved.getProcInsId()) || !CloudAiService.tenant().equals(saved.getTenantId()))
            throw new ServiceException("办理后的工单状态无法核实。", 409);
        String state = saved.getWorkorderStatus();
        if ("completed".equals(state)) state = "已完成";
        else if ("processing".equals(state)) state = "处理中";
        VlsAssistantActionService.Result receipt = new VlsAssistantActionService.Result("工单 " + number + " 的节点“" + task.getTaskName()
            + "”已通过，当前工单状态为" + state + "。", saved.getId());
        receipt.setWorkOrderRecordId(saved.getId());
        return receipt;
    }

    private Map<?, ?> event(String id, SysUser actor) {
        Map<String, Object> lookup = new LinkedHashMap<>();
        lookup.put("id", id);
        LocationTaskResult<?> result = events.eventInfo(lookup, context(actor));
        if (result.getCode() != 200 || !(result.getData() instanceof Map)) throw new ServiceException("当前租户没有此告警。", 404);
        Map<?, ?> row = (Map<?, ?>) result.getData();
        if (!actor.getTenantId().equals(row.get("tenant_id")) || !id.equals(row.get("id"))
            || !"2".equals(String.valueOf(row.get("mod_type")))) throw new ServiceException("当前租户没有此主动安全告警。", 404);
        return row;
    }

    private static LocationTaskCompatService.UserContext context(SysUser actor) {
        return new LocationTaskCompatService.UserContext(StpUtil.getTokenValue(), actor.getTenantId(), actor.getUserId(), "", "");
    }

    private static SysUser creationUser() {
        StpUtil.checkPermission("active-safety:events:list");
        StpUtil.checkPermission("workflow:process:start");
        return currentUser();
    }

    private static SysUser currentUser() {
        SysUser user = RedisUtils.getCacheObject(AuthorizationInterceptor.getToken());
        if (user == null || !CloudAiService.tenant().equals(user.getTenantId()) || !CloudAiService.actor().equals(user.getUserId()))
            throw new ServiceException("工单会话不一致，请重新登录。", 403);
        return user;
    }

    private List<WfModelVo> models() {
        PageQuery page = new PageQuery();
        page.setPageSize(100);
        page.setPageNum(1);
        WorkOrderAppBo filter = new WorkOrderAppBo();
        filter.setApplicationName("事件管理");
        List<WorkOrderAppVo> apps = options.appOptions(filter, page).stream()
            .filter(row -> "事件管理".equals(row.getApplicationName())).collect(Collectors.toList());
        if (apps.size() != 1) throw new ServiceException("未能唯一定位当前租户的事件管理工单分类。", 409);
        WfModelBo query = new WfModelBo();
        query.setWorkOrderCategory(apps.get(0).getAppId());
        List<WfModelVo> deployed = new ArrayList<>();
        while (true) {
            TableDataInfo<WfModelVo> result = options.modelOptions(query, page);
            List<WfModelVo> rows = result.getRows();
            if (rows == null || rows.isEmpty()) break;
            rows.stream().filter(row -> Boolean.TRUE.equals(row.getDeploymentStatus()) && !Boolean.TRUE.equals(row.getSuspended())
                && StringUtils.isNoneBlank(row.getDefinitionId(), row.getModelKey(), row.getModelName())).forEach(deployed::add);
            if ((long) page.getPageNum() * page.getPageSize() >= result.getTotal()) break;
            page.setPageNum(page.getPageNum() + 1);
        }
        return deployed;
    }

    private static ProcessStartBo request(String id, Map<?, ?> event, WfModelVo model, String requestId) {
        WorkOrderBo order = new WorkOrderBo();
        order.setEventNumber(id);
        order.setTitle(String.valueOf(event.get("name")));
        order.setSource("主动安全");
        order.setProcessKey(model.getModelKey());
        order.setWorkorderId(model.getCategory());
        order.setWorkorderIdExtend("1," + model.getCategory());
        Map<String, Object> variables = new LinkedHashMap<>();
        variables.put("no", id);
        variables.put("item", event.get("item"));
        variables.put("name", event.get("name"));
        variables.put("time", event.get("created_at"));
        if (event.get("point") instanceof Map) variables.put("address", ((Map<?, ?>) event.get("point")).get("address"));
        variables.put("describe", event.get("describe"));
        variables.put("image", event.get("pics"));
        variables.values().removeIf(value -> value == null || "".equals(value));
        ProcessStartBo start = new ProcessStartBo();
        start.setWorkOrderBo(order);
        start.setProcessDefId(model.getDefinitionId());
        start.setRequestId(requestId);
        start.setFrontFlag(true);
        start.setAutoGetFormFlag(true);
        start.setVariables(variables);
        return start;
    }
}
