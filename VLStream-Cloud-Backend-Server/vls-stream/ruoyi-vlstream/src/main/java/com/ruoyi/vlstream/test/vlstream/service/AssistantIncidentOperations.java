package com.ruoyi.vlstream.test.vlstream.service;

import cn.dev33.satoken.stp.StpUtil;
import com.ruoyi.common.core.domain.PageQuery;
import com.ruoyi.common.core.domain.entity.SysUser;
import com.ruoyi.common.core.page.TableDataInfo;
import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.common.interceptor.AuthorizationInterceptor;
import com.ruoyi.common.utils.redis.RedisUtils;
import com.ruoyi.flowable.core.domain.ProcessQuery;
import com.ruoyi.vlstream.test.vlstream.cloudai.CloudAiService;
import com.ruoyi.vlstream.test.vlstream.enums.EventStatusEnum;
import com.ruoyi.vlstream.test.vlstream.pojo.entity.EventManagement;
import com.ruoyi.vlstream.test.vlstream.pojo.entity.LlmReviewTask;
import com.ruoyi.workflow.domain.bo.WfTaskBo;
import com.ruoyi.workflow.service.IWfTaskService;
import com.ruoyi.workflow.service.WorkflowOwnershipService;
import com.ruoyi.workorder.domain.bo.WorkOrderBo;
import com.ruoyi.workorder.domain.vo.WorkOrderVo;
import com.ruoyi.workorder.service.IWorkOrderService;
import lombok.RequiredArgsConstructor;
import org.apache.commons.codec.digest.DigestUtils;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Service;
import java.time.Instant;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class AssistantIncidentOperations {
    public interface LocalFeedback {
        void feedback(String id, String classification, String status, String note);
        default String detail(String id) { throw new ServiceException("无法读取主动安全事件详情。", 503); }
    }
    public interface EventOrders {
        List<String> choices(String eventId);
        VlsAssistantActionService.Result create(String eventId, String workflow, String classification, String requestId);
        WorkOrderVo approvedTask(String number);
        VlsAssistantActionService.Result complete(String number, String instance, String task, String comment);
        Transfer previewTransfer(String number, String member);
        VlsAssistantActionService.Result transfer(Transfer preview);
        boolean assignedToCurrent(String instance, String task);
    }

    @lombok.Data
    @lombok.NoArgsConstructor
    @lombok.AllArgsConstructor
    public static class Transfer {
        private String number, instanceId, taskId, taskName, senderId, recipientId, recipientName;
        private int revision;
    }
    private final VlsAssistantActionService actions;
    private final VlsEventReportApplicationService mode;
    private final LlmReviewTaskService reviews;
    private final IVlsEventManagementService events;
    private final LocalFeedback local;
    private final IWorkOrderService orders;
    private final IWfTaskService tasks;
    private final WorkflowOwnershipService ownership;
    private final EventOrders eventOrders;

    public VlsAssistantService.Answer handle(VlsAssistantService.Request request, VlsAssistantMemory memory) {
        String question = request.getQuestion().trim();
        if (request.getEventReviewCheckOrdinal() != null) {
            requireReview();
            String seen = request.getReferenceSnapshots() == null ? null : request.getReferenceSnapshots().get("event_list");
            String id = memory.resolve(request.getConversationId(), "event_list", request.getEventReviewCheckOrdinal(), seen);
            return inspectReview(id, true, request.isVisionProvider(), "列表中第 " + request.getEventReviewCheckOrdinal() + " 条告警");
        }
        if (request.getReviewResultOrdinal() != null) {
            StpUtil.checkPermission("vls:menu:llm-review-tasks");
            String seen = request.getReferenceSnapshots() == null ? null : request.getReferenceSnapshots().get("review_task_list");
            String id;
            try {
                id = memory.resolve(request.getConversationId(), "review_task_list", request.getReviewResultOrdinal(), seen);
            } catch (ServiceException failure) {
                if (!Integer.valueOf(422).equals(failure.getCode())) throw failure;
                return answer("在刚才的复核列表中找不到这一项。请重新查询队列，再按显示的序号选择。", "视觉复核队列", null);
            }
            return reviewResult(id);
        }
        AssistantIncidentCommand command = AssistantIncidentCommand.forRequest(question, request.getEventDetailOrdinal(), request.getEventDeliveryOrdinal());
        if (command == null && request.getClarificationId() != null) command = resume(request);
        if (command == null) return null;
        if (command.kind == AssistantIncidentCommand.Kind.DELIVERY) {
            StpUtil.checkPermission("active-safety:events:list");
            if (!mode.isMultiTenant()) return answer("当前是单租户环境，主动安全事件使用本地处置流程。", "事件管理", null);
        }
        if (command.kind == AssistantIncidentCommand.Kind.DETAIL) StpUtil.checkPermission("active-safety:events:list");
        if (command.ordinal != 0) {
            boolean order = command.kind == AssistantIncidentCommand.Kind.CLAIM || command.kind == AssistantIncidentCommand.Kind.COMPLETE_ORDER;
            if (command.kind == AssistantIncidentCommand.Kind.COMPLETE_ORDER || command.kind == AssistantIncidentCommand.Kind.TRANSFER_ORDER)
                return answer("请提供待办工单编号，以便核对当前办理节点。", "我的待办工单", null);
            String tool = order ? "work_order_claimable_list" : "event_list";
            String seen = request.getReferenceSnapshots() == null ? null : request.getReferenceSnapshots().get(tool);
            String target = memory.resolve(request.getConversationId(), tool, command.ordinal, seen);
            if (order) {
                String[] pair = target.split("\\t", -1);
                if (pair.length != 2) throw new ServiceException("请重新列出可签收工单。", 422);
                command = command.withId(pair[0]);
                command.taskId = pair[1];
            } else command = command.withId(target);
        }
        if (command.kind == AssistantIncidentCommand.Kind.DETAIL) {
            if (!mode.isMultiTenant()) return answer(local.detail(command.id), "主动安全事件", null);
            EventManagement event = events.getOne(new com.baomidou.mybatisplus.core.conditions.query.QueryWrapper<EventManagement>()
                .eq("id", numericId(command.id)).eq("tenant_id", CloudAiService.tenant()).eq("is_deleted", 0)
                .apply(com.ruoyi.vlstream.test.vlstream.mapper.VlsEventManagementMapper.EXCLUDE_REJECTED_REVIEWS));
            if (event == null) throw new ServiceException("这条告警已无法查看，请重新查询列表。", 404);
            String time = event.getReportTime() == null ? "未记录时间" : java.time.format.DateTimeFormatter
                .ofPattern("yyyy-MM-dd HH:mm:ss").withZone(java.time.ZoneId.of("Asia/Shanghai")).format(event.getReportTime().toInstant());
            return answer(time + " · " + StringUtils.defaultIfBlank(event.getEventType(), "未记录类型")
                + (event.getEventStatus() == null ? "" : " · " + event.getEventStatus().getDescription())
                + (StringUtils.isBlank(event.getReportLocation()) ? "" : "\n地点：" + event.getReportLocation())
                + (StringUtils.isBlank(event.getEventDesc()) ? "" : "\n说明：" + event.getEventDesc()), "VLS 事件管理", null);
        }
        boolean workOrder = command.kind == AssistantIncidentCommand.Kind.CLAIM || command.kind == AssistantIncidentCommand.Kind.CLAIMABLE;
        if (command.kind == AssistantIncidentCommand.Kind.DELIVERY) {
            if (command.id == null) return clarify(request, question, "请提供多租户事件编号，我会核对它的外部上报记录。", "事件上报记录");
            long id = numericId(command.id);
            VlsAssistantService.Answer result = answer(mode.deliveryProgress(CloudAiService.tenant(), id), "事件上报记录", null);
            result.setDeliveryEventId(Long.toString(id));
            return result;
        }
        String source = workOrder ? "我的可签收工单" : "事件管理与复核";
        if (workOrder) {
            if (mode.isMultiTenant()) throw new ServiceException("当前租户模式不提供本地工单", 403);
            StpUtil.checkPermissionOr("active-safety:workorder:claimable", "workflow:workorder:claimWorkOrderList");
            if (command.kind == AssistantIncidentCommand.Kind.CLAIM) StpUtil.checkPermission("workflow:process:claim");
        }
        if (command.kind == AssistantIncidentCommand.Kind.CLAIMABLE)
            return new VlsAssistantService.Answer(listClaimable(), Collections.singleton(source), Instant.now().toString(),
                Collections.singletonList("work_order_claimable_list"), null, null, false, null);
        if (command.kind == AssistantIncidentCommand.Kind.TRANSFER_ORDER) {
            if (mode.isMultiTenant()) throw new ServiceException("当前租户模式不提供本地工单。", 403);
            StpUtil.checkPermission("workflow:process:transfer");
            if (command.id == null) return clarify(request, question, "请提供要转办的工单编号。", "我的待办工单");
            if (StringUtils.isBlank(command.state)) return clarify(request, "转办工单 " + command.id,
                "工单 " + command.id + " 要转办给哪位成员？请输入通讯录中的成员姓名。", "我的待办工单");
            Transfer preview = eventOrders.previewTransfer(command.id, command.state.trim());
            String id = UUID.randomUUID().toString();
            actions.bucket(namespace("workorder"), id).set("transfer\n" + com.ruoyi.common.utils.JsonUtils.toJsonString(preview), 10, TimeUnit.MINUTES);
            String impact = "将工单 " + preview.getNumber() + " 的节点“" + preview.getTaskName() + "”转办给 "
                + preview.getRecipientName() + "（#" + preview.getRecipientId() + "）。确认后该节点会从你的待办移入对方待办。";
            return answer("请确认接收成员。", "我的待办工单", new VlsAssistantActionService.Preview("workorder-" + id, impact, Instant.now().plusSeconds(600).toString()));
        }
        if (command.id == null) {
            String object = workOrder || command.kind == AssistantIncidentCommand.Kind.COMPLETE_ORDER ? "工单" : command.kind == AssistantIncidentCommand.Kind.REVIEW_RESULT
                || command.kind == AssistantIncidentCommand.Kind.DECISION ? "复核任务" : "事件";
            return clarify(request, question, "请提供" + object + "编号。", source);
        }
        if (command.kind == AssistantIncidentCommand.Kind.COMPLETE_ORDER) {
            if (mode.isMultiTenant()) throw new ServiceException("本地工单办理适用于单租户主动安全。", 422);
            WorkOrderVo task = eventOrders.approvedTask(command.id);
            if (task == null) return new VlsAssistantService.Answer("工单 " + command.id
                + " 需按当前节点表单及开放动作办理。", Collections.singleton("我的待办工单"), Instant.now().toString(),
                Collections.singletonList("incident_operations"), "plan_page", null, false, null);
            String comment = StringUtils.defaultIfBlank(command.note, "通过");
            String id = UUID.randomUUID().toString();
            actions.bucket(namespace("workorder"), id).set(command.id + "\n" + task.getProcInsId() + "\n" + task.getTaskId() + "\n" + comment, 10, TimeUnit.MINUTES);
            String summary = "通过工单 " + command.id + " 的当前节点“" + task.getTaskName() + "”，办理意见：" + comment
                + "。流程将向下流转，如为末节点则完成工单。";
            return answer("请核对工单和当前办理节点。", "我的待办工单", new VlsAssistantActionService.Preview("workorder-" + id,
                summary, Instant.now().plusSeconds(600).toString()));
        }
        if (command.kind == AssistantIncidentCommand.Kind.REVIEW_RESULT) {
            StpUtil.checkPermission("vls:menu:llm-review-tasks");
            return reviewResult(command.id);
        }
        if (command.kind == AssistantIncidentCommand.Kind.CREATE_ORDER) {
            if (mode.isMultiTenant()) throw new ServiceException("本地事件转工单流程适用于单租户主动安全事件。", 422);
            StpUtil.checkPermission("active-safety:events:list");
            StpUtil.checkPermission("workflow:process:start");
            if (command.state == null) {
                List<String> models = eventOrders.choices(command.id);
                if (models.isEmpty()) return answer("事件管理分类下暂无可用的已部署工单流程。", source, null);
                return clarify(request, "为事件 " + command.id + " 创建工单", "建单后该事件将完成确认。请选工单流程并补充告警判定。可用流程："
                    + String.join("、", models) + "。例如“" + models.get(0) + "，真实告警”或“" + models.get(0) + "，误报”。", source);
            }
            VlsAssistantActionService.Result created = eventOrders.create(command.id, command.state, command.classification, request.getRequestId());
            VlsAssistantService.Answer receipt = answer(created.getMessage(), "事件工单", null);
            receipt.setWorkOrderRecordId(created.getResourceId());
            return receipt;
        }
        if (command.kind == AssistantIncidentCommand.Kind.REVIEW || command.kind == AssistantIncidentCommand.Kind.REVIEW_CHECK) {
            return inspectReview(command.id, command.kind == AssistantIncidentCommand.Kind.REVIEW_CHECK, request.isVisionProvider());
        }
        if (command.kind == AssistantIncidentCommand.Kind.DECISION) {
            StpUtil.checkPermission("vls:menu:llm-review-tasks");
            LlmReviewTask task = reviews.detail(numericId(command.id));
            String current = reviewReceipt(task);
            boolean reject = "误报".equals(command.classification);
            String decision = reject ? "REJECTED" : "CONFIRMED";
            if (decision.equals(task.getReviewStatus())) return answer(current, source, null);
            if (!manualReviewAllowed(task.getReviewStatus()))
                return answer(current + "\n当前状态不开放人工判定。", source, null);
            String summary = current + "\n人工改判为" + command.classification + "。"
                + (reject ? "主动安全列表将过滤此次误报。" : "将按业务流程关联或生成正式事件。");
            return reviewPreview("decision:" + command.id + ":" + task.getReviewStatus() + ":" + decision, summary);
        }
        if (!workOrder) StpUtil.checkPermission("active-safety:events:list");
        if (command.kind == AssistantIncidentCommand.Kind.STATUS && !mode.isMultiTenant()) {
            if ("已完成".equals(command.state) || "待处理".equals(command.state)) {
                String pending = "将事件 " + command.id + " 改为" + command.state;
                if (command.note != null) pending += "，处理结果：" + command.note;
                return clarify(request, pending, "事件 " + command.id + " 的目标状态为" + command.state + "。请补充判定：真实告警、维保还是误报？", source);
            }
            return answer("本环境主动安全反馈需要指定告警判定（真实告警、维保或误报）和处置状态（待处理或已完成）。例如“将事件 "
                + command.id + " 反馈为真实告警，已完成，说明：现场已处理”。", source, null);
        }
        if (command.kind == AssistantIncidentCommand.Kind.FEEDBACK && mode.isMultiTenant())
            return answer("当前环境按事件处置状态办理。请指定待处理、处理中、已完成或已关闭，例如“将事件 "
                + command.id + " 改为处理中”。", source, null);
        final AssistantIncidentCommand selected = command;
        String fingerprint = DigestUtils.sha256Hex(namespace(command.kind.name()) + "\n" + command.id + "\n"
            + command.classification + "\n" + command.state + "\n" + command.taskId + "\n" + command.note + "\n" + question);
        VlsAssistantActionService.Result receipt = actions.executeOnce(request.getRequestId(), fingerprint, () -> execute(selected));
        VlsAssistantService.Answer response = answer(receipt.getMessage(), source, null);
        if (selected.kind == AssistantIncidentCommand.Kind.FEEDBACK) response.setFeedbackEvent(receipt.getResourceId());
        if (selected.kind == AssistantIncidentCommand.Kind.STATUS && mode.isMultiTenant()) response.setDeliveryEventId(receipt.getResourceId());
        return response;
    }

    private VlsAssistantService.Answer clarify(VlsAssistantService.Request request, String pending, String prompt, String source) {
        VlsAssistantService.Answer response = answer(prompt, source, null);
        if (request.getConversationId() != null) {
            String id = UUID.randomUUID().toString();
            actions.bucket(namespace("clarify:" + request.getConversationId()), id).set(pending, 5, TimeUnit.MINUTES);
            response.setClarificationId(id);
        }
        return response;
    }

    private AssistantIncidentCommand resume(VlsAssistantService.Request request) {
        String text = request.getQuestion().trim();
        String id = request.getClarificationId();
        String prior = actions.bucket(namespace("clarify:" + request.getConversationId()), id).get();
        if (prior == null) throw new ServiceException("上次补充信息请求已过期，请重新发起操作。", 409);
        AssistantIncidentCommand pending = AssistantIncidentCommand.parse(prior);
        if (pending == null) return null;
        String reply = AssistantIncidentCommand.replyId(text);
        if (pending.id == null && reply != null) pending = pending.withId(reply);
        else if (pending.kind == AssistantIncidentCommand.Kind.TRANSFER_ORDER && pending.id != null) {
            pending = pending.recipient(text);
            if (pending == null) return null;
        }
        else if (pending.kind == AssistantIncidentCommand.Kind.STATUS && pending.id != null
            && text.matches("真实告警|维保|误报")) pending = pending.feedback(text);
        else if (pending.kind == AssistantIncidentCommand.Kind.CREATE_ORDER && pending.id != null) {
            pending = pending.selectWorkflow(text);
            if (pending == null) return null;
        }
        else return null;
        // A prompt is bound to the actual turn displayed. A lost response can retry the same reply.
        org.redisson.api.RBucket<String> receipt = actions.bucket(namespace("clarified:" + request.getConversationId()), id);
        String fingerprint = DigestUtils.sha256Hex(request.getRequestId() + "\n" + text);
        if (!receipt.trySet(fingerprint, 5, TimeUnit.MINUTES) && !fingerprint.equals(receipt.get()))
            throw new ServiceException("此补充信息已被另一轮答复使用，请重新发起操作。", 409);
        return pending;
    }

    private VlsAssistantActionService.Result execute(AssistantIncidentCommand command) {
        String id = command.id;
        if (command.kind == AssistantIncidentCommand.Kind.CLAIM) {
            TableDataInfo<WorkOrderVo> result = claimable(id, 2);
            WorkOrderVo row = uniqueOrder(result, id);
            if (command.taskId != null && !command.taskId.equals(row.getTaskId()))
                throw new ServiceException("列表中的任务已经变化，请重新列出可签收工单。", 409);
            ownership.requireForTask(row.getTaskId(), row.getProcInsId());
            WfTaskBo claim = new WfTaskBo();
            claim.setTaskId(row.getTaskId());
            claim.setProcInsId(row.getProcInsId());
            tasks.claim(claim);
            if (!eventOrders.assignedToCurrent(row.getProcInsId(), row.getTaskId()))
                throw new ServiceException("签收后未能核实任务归属，请查看当前待办。", 409);
            return new VlsAssistantActionService.Result("已签收工单 " + id + "，任务编号 " + row.getTaskId() + "。", id);
        }
        if (command.kind == AssistantIncidentCommand.Kind.FEEDBACK) {
            local.feedback(id, command.classification, command.state, command.note);
            return new VlsAssistantActionService.Result("事件 " + id + " 已反馈为" + command.classification + "，处置状态为" + command.state + "。", id);
        }
        Long eventId = numericId(id);
        EventManagement row = events.getEventById(eventId);
        if (row == null || !CloudAiService.tenant().equals(row.getTenantId())) throw new ServiceException("当前租户没有此事件。", 404);
        EventManagement update = new EventManagement();
        update.setId(eventId);
        for (EventStatusEnum status : EventStatusEnum.values())
            if (command.state.equals(status.getDescription())) update.setEventStatus(status);
        update.setHandleResult(command.note);
        if (update.getEventStatus() == null || !events.updateEvent(update)) throw new ServiceException("事件状态未更新。", 409);
        return new VlsAssistantActionService.Result("事件 " + id + " 的处置状态已更新为" + command.state + "。", id);
    }

    static WorkOrderVo uniqueOrder(TableDataInfo<WorkOrderVo> rows, String number) {
        if (rows.getTotal() == 0) throw new ServiceException("当前没有该编号的可签收工单。", 404);
        if (rows.getTotal() != 1 || rows.getRows() == null || rows.getRows().size() != 1)
            throw new ServiceException("此工单对应多个候选任务，请在可签收列表核对具体任务。", 409);
        WorkOrderVo row = rows.getRows().get(0);
        if (!number.equals(row.getWorkorderNumber()) || StringUtils.isAnyBlank(row.getTaskId(), row.getProcInsId()))
            throw new ServiceException("工单编号和候选任务无法对应。", 409);
        return row;
    }

    private String listClaimable() {
        TableDataInfo<WorkOrderVo> result = claimable(null, 20);
        List<WorkOrderVo> rows = result.getRows();
        if (result.getTotal() == 0) return "当前没有可签收工单。";
        VlsAssistantMemory.capture("work_order_claimable_list", rows.stream().map(row ->
            StringUtils.isAnyBlank(row.getTaskId(), row.getWorkorderNumber()) ? null :
                row.getWorkorderNumber() + "\t" + row.getTaskId()).collect(Collectors.toList()));
        return "可签收工单共 " + result.getTotal() + " 条，本次列出 " + rows.size() + " 条。\n" +
            rows.stream().map(row -> row.getWorkorderNumber() + "　" + StringUtils.defaultString(row.getTitle()))
                .collect(Collectors.joining("\n"));
    }

    private TableDataInfo<WorkOrderVo> claimable(String number, int limit) {
        SysUser actor = RedisUtils.getCacheObject(AuthorizationInterceptor.getToken());
        if (actor == null || !CloudAiService.tenant().equals(actor.getTenantId()) || !CloudAiService.actor().equals(actor.getUserId()))
            throw new ServiceException("工单会话不一致，请重新登录。", 403);
        PageQuery page = new PageQuery();
        page.setPageNum(1);
        page.setPageSize(limit);
        WorkOrderBo bo = new WorkOrderBo();
        bo.setWorkorderNumber(number);
        ProcessQuery query = new ProcessQuery();
        query.setCategoryType("WorkOrderAppAll");
        return orders.selectPageClaimWorkOrderList(query, bo, page, actor);
    }

    public VlsAssistantActionService.Result confirmReview(String previewId) {
        StpUtil.checkPermission("vls:menu:llm-review-tasks");
        String target = actions.bucket(namespace("review"), previewId).getAndDelete();
        if (target == null) throw new ServiceException("复核确认已过期或已使用。", 409);
        LlmReviewTask task;
        if (target.startsWith("decision:")) {
            String[] args = target.split(":");
            task = reviews.manualDecisionIfUnchanged(numericId(args[1]), args[2], args[3]);
        } else {
            requireReview();
            String[] args = target.split("\n", -1);
            boolean vision = "event-vision".equals(args[0]);
            if (args.length != 3 || (!vision && !"event".equals(args[0]))) throw new ServiceException("复核预览已失效，请重新核对。", 409);
            task = vision ? reviews.reviewExistingEvent(args[1], args[2], LlmSystemProviderService.VISION_ID, null)
                : reviews.reviewExistingEvent(args[1], args[2]);
        }
        return new VlsAssistantActionService.Result(reviewReceipt(task), String.valueOf(task.getId()));
    }

    private VlsAssistantService.Answer reviewPreview(String target, String summary) {
        String id = UUID.randomUUID().toString();
        actions.bucket(namespace("review"), id).set(target, 10, TimeUnit.MINUTES);
        return answer("请核对本次复核操作。", "大模型复核", new VlsAssistantActionService.Preview("review-" + id,
            summary, Instant.now().plusSeconds(600).toString()));
    }

    public void cancelReview(String previewId) { actions.bucket(namespace("review"), previewId).delete(); }

    public VlsAssistantActionService.Result confirmWorkOrder(String id) {
        String target = actions.bucket(namespace("workorder"), id).getAndDelete();
        if (target == null) throw new ServiceException("工单确认已过期或已使用。", 409);
        if (target.startsWith("transfer\n{")) {
            if (mode.isMultiTenant()) throw new ServiceException("当前租户模式不提供本地工单。", 403);
            return eventOrders.transfer(com.ruoyi.common.utils.JsonUtils.parseObject(target.substring(9), Transfer.class));
        }
        String[] fields = target.split("\n", 4);
        return eventOrders.complete(fields[0], fields[1], fields[2], fields[3]);
    }

    public void cancelWorkOrder(String id) { actions.bucket(namespace("workorder"), id).delete(); }

    private static String reviewReceipt(LlmReviewTask task) {
        if (task == null || !CloudAiService.tenant().equals(task.getTenantId()))
            throw new ServiceException("当前租户没有此复核任务。", 404);
        return describeReview(task);
    }

    static boolean manualReviewAllowed(String state) {
        return "MANUAL_REVIEW".equals(state) || "ERROR".equals(state) || "RETRY".equals(state) || "REJECTED".equals(state);
    }

    static String describeReview(LlmReviewTask task) {
        String prefix = "复核任务 " + task.getId() + "：";
        String verdict;
        switch (StringUtils.defaultString(task.getReviewStatus())) {
            case "PENDING": return prefix + "已受理，等待复核。";
            case "PROCESSING": return prefix + "复核中，尚无最终结论。";
            case "RETRY": return prefix + "本次复核未完成，正在等待后台重试。";
            case "ERROR": return prefix + "复核失败，尚无最终结论。";
            case "MANUAL_REVIEW": return prefix + "需要人工复核，尚无最终结论。";
            case "CONFIRMED": verdict = "确认为真实告警"; break;
            case "REJECTED": verdict = "判定为误报"; break;
            default: return prefix + "当前状态未识别，请到复核详情核对。";
        }
        boolean manual = StringUtils.isNotBlank(task.getReviewedBy());
        return prefix + (manual ? "人工复核" : "视觉复核") + verdict + "。"
            + (!manual && task.getConfidence() != null ? "\n模型置信度：" +
                task.getConfidence().movePointRight(2).stripTrailingZeros().toPlainString() + "%" : "")
            + (StringUtils.isBlank(task.getReason()) ? "" : "\n判断依据：" + task.getReason())
            + (StringUtils.isBlank(task.getFormalEventId()) ? "" : "\n关联正式事件：" + task.getFormalEventId());
    }

    VlsAssistantService.Answer inspectReview(String eventId, boolean checkOnly, boolean vision) {
        return inspectReview(eventId, checkOnly, vision, "这条告警");
    }

    private VlsAssistantService.Answer inspectReview(String eventId, boolean checkOnly, boolean vision, String label) {
        requireReview();
        LlmReviewTaskService.ReviewInput input = vision
            ? reviews.inspectExistingEvent(eventId, LlmSystemProviderService.VISION_ID, null) : reviews.inspectExistingEvent(eventId);
        if (input.existing != null) {
            VlsAssistantService.Answer result = answer(reviewReceipt(input.existing), "大模型复核", null);
            result.setReviewTaskId(String.valueOf(input.existing.getId()));
            return result;
        }
        String summary = label + "有与原上报绑定的抓拍，已配置视觉模型 "
            + input.provider.getModelName() + "。提交后会将图片发送给该模型，" + (vision ? "视觉分析免费。" : "可能产生用量费用。");
        if (checkOnly)
            return answer(summary + " 本次仅检查条件，未提交复核。", "大模型复核", null);
        return reviewPreview((vision ? "event-vision\n" : "event\n") + eventId + "\n" + input.fingerprint(), summary);
    }

    private static void requireReview() {
        StpUtil.checkPermission("active-safety:events:list");
        StpUtil.checkPermission("vls:menu:llm-review-tasks");
    }

    private static long numericId(String raw) {
        try {
            long id = Long.parseLong(raw);
            if (id > 0) return id;
        } catch (NumberFormatException ignored) { }
        throw new ServiceException("请提供有效的数字编号。", 422);
    }

    private String namespace(String key) { return (mode.isMultiTenant() ? "incident-multi-" : "incident-single-") + key; }

    private VlsAssistantService.Answer reviewResult(String id) {
        LlmReviewTask task = reviews.detail(numericId(id));
        VlsAssistantService.Answer result = answer(reviewReceipt(task), "视觉复核队列", null);
        result.setReviewTaskId(String.valueOf(task.getId()));
        return result;
    }

    private static VlsAssistantService.Answer answer(String message, String source, VlsAssistantActionService.Preview preview) {
        return new VlsAssistantService.Answer(message, Collections.singleton(source), Instant.now().toString(),
            Collections.singletonList("incident_operations"), preview == null ? null : "confirm_action", null, false, preview);
    }
}
