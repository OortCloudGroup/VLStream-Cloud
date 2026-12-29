package com.ruoyi.vlstream.test.vlstream.service;

import com.ruoyi.common.exception.ServiceException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.Collections;

@Slf4j
@Service
@RequiredArgsConstructor
public class VlsAssistantEntryService {
    private final VlsAssistantService queries;
    private final VlsAssistantActionService actions;
    private final VlsAssistantMemory memory;
    private final AssistantIncidentOperations incidents;
    private final AssistantSceneSwitch sceneSwitch;
    private final AssistantDeviceDirectory devices;

    public String checkReviewEligibility(String eventId, boolean vision) {
        return incidents.inspectReview(eventId, true, vision).getAnswer();
    }

    public VlsAssistantService.Answer query(VlsAssistantService.Request request) {
        if (request == null || StringUtils.isBlank(request.getQuestion()) || request.getQuestion().length() > 1000)
            throw new ServiceException("问题须为 1 到 1000 字", 400);
        String question = request.getQuestion().trim();
        String conversation = request.getConversationId();
        if (conversation != null) request.setHistory(memory.history(conversation, question));
        if (request.isDeviceNextPage()) {
            String seen=request.getReferenceSnapshots()==null?null:request.getReferenceSnapshots().get("device_list");
            String text=devices.nextPage(memory.devicePage(conversation,seen));
            String tool=VlsAssistantMemory.captured().containsKey("device_list")?"device_list":"device_status";
            return record(request,question,new VlsAssistantService.Answer(text,Collections.singleton("WVP 设备目录"),
                Instant.now().toString(),Collections.singletonList(tool),null,null,false,null));
        }
        if (request.getDeviceStatusOrdinal() != null) {
            int ordinal = request.getDeviceStatusOrdinal();
            String seen = request.getReferenceSnapshots() == null ? null : request.getReferenceSnapshots().get("device_list");
            String id = memory.resolve(conversation, "device_list", ordinal, seen);
            String text = devices.statusForReference(id, ordinal);
            return record(request, question, new VlsAssistantService.Answer(text, Collections.singleton("WVP 设备目录"),
                Instant.now().toString(), Collections.singletonList("device_status"), null, null, false, null));
        }
        VlsAssistantService.Answer incident = incidents.handle(request, memory);
        if (incident != null) return record(request, question, incident);
        VlsAssistantService.Answer sceneChange = sceneSwitch.preview(question);
        if (sceneChange != null) return record(request, question, sceneChange);
        AssistantOperationCommand command = AssistantOperationCommand.parse(question);
        if (command == null && question.matches("(?is)^(?:(?:我想|我要|我需要|请帮我|请|帮我|麻烦)\\s*)*(?:把|将|创建|添加|修改|删除|编辑|新建|新增|提交|启动|停止|下发|启用|禁用|办理|撤销|审批|取消|导入|导出|重启|移除|保存|分配|设置|create |update |delete |start |stop ).*")
            && !question.matches("(?is).*(?:多少|查询|统计|核对|看[看下]|查看|哪些|列出|帮我查|有几|数量|告警情况|场景|拓扑|BIM|多少台|how many).*")) {
            return new VlsAssistantService.Answer("当前页面没有可直接办理的匹配项。可先打开对应业务页面，再问“当前页可以做什么”。",
                Collections.emptySet(), Instant.now().toString(), Collections.emptyList(), "plan_page", null, false, null);
        }
        VlsAssistantService.Answer answer = command == null ? queries.query(request) : write(command, request);
        return record(request, question, answer);
    }

    private VlsAssistantService.Answer record(VlsAssistantService.Request request, String question, VlsAssistantService.Answer answer) {
        String conversation = request.getConversationId();
        if (conversation != null) {
            try {
                if (VlsAssistantQuery.guide_workflow.name().equals(answer.getAction())
                        && VlsAssistantQuery.knownWorkflowStarts(answer.getWorkflowStarts())) {
                    answer.setWorkflowMemoryHandled(true);
                    memory.rememberGuidedQuestion(conversation, question, request.getRequestId());
                } else if (!answer.getTools().isEmpty()) {
                    boolean saved = memory.remember(conversation, question, answer.getTools(), VlsAssistantMemory.captured(), request.getRequestId());
                    if (saved && request.getRequestId() != null && answer.getTools().stream().anyMatch(tool -> tool.endsWith("_list")))
                        answer.setListSnapshotId(request.getRequestId());
                }
            } catch (RuntimeException failure) {
                // The business operation may already be committed. Preserve its actual receipt.
                log.warn("Unable to append VLS assistant history: {}", failure.getClass().getSimpleName());
            }
        }
        return answer;
    }

    private VlsAssistantService.Answer write(AssistantOperationCommand command, VlsAssistantService.Request request) {
        String target = command.target;
        if (command.ordinal != 0) {
            if (command.ordinal < 0 || request.getConversationId() == null)
                throw new ServiceException("请先列出对象，或提供其准确名称。", 422);
            String tool = command.resource + "_list";
            String seen = request.getReferenceSnapshots() == null ? null : request.getReferenceSnapshots().get(tool);
            target = "#" + memory.resolve(request.getConversationId(), tool, command.ordinal, seen);
        }
        VlsAssistantActionService.Preview preview = null;
        String message;
        if (actions.requiresConfirmation(command.operation)) {
            preview = actions.preview(command.operation, target, command.name, null);
            message = preview.getSummary();
        } else {
            message = actions.execute(request.getRequestId(), command.operation, target, command.name, null, command.annotationType).getMessage();
        }
        String source = command.resource.equals("dataset") ? "VLS 数据管理" : "VLS 算法分类";
        return new VlsAssistantService.Answer(message, Collections.singleton(source), Instant.now().toString(),
            Collections.singletonList(command.operation), preview == null ? null : "confirm_action", null, false, preview);
    }
}
