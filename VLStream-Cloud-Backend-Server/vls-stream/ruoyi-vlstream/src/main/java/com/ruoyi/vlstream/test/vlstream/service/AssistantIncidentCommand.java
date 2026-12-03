package com.ruoyi.vlstream.test.vlstream.service;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Match complete user instructions only. IDs are kept as text, including composite alarm IDs. */
final class AssistantIncidentCommand {
    enum Kind { CLAIM, CLAIMABLE, TRANSFER_ORDER, COMPLETE_ORDER, CREATE_ORDER, REVIEW, REVIEW_RESULT, DECISION, STATUS, FEEDBACK }

    // Local event IDs can begin with a camera's Chinese display name, followed by a date and sequence.
    private static final String ID = "(?:[\\p{L}\\p{N}]{1,100}-[0-9]{8}(?:-[0-9]{1,18})?|[A-Za-z0-9][A-Za-z0-9_.-]{0,127})";
    private static final String IDENTIFIER = "\\s*(?:编号|ID|id)?\\s*[:：#]?\\s*(" + ID + ")?";
    private static final Pattern CLAIM = Pattern.compile("(?:签收|认领)(?:一下)?(?:这张|这条)?工单" + IDENTIFIER);
    private static final Pattern CLAIMABLE = Pattern.compile("(?:查看|列出|查询|看看)(?:我(?:的)?)?(?:可签收|可认领|待签收)的?工单");
    private static final String MEMBER = "([\\p{L}\\p{N}_.· -]{1,64}(?:#[A-Za-z0-9_-]{1,64})?)";
    private static final Pattern TRANSFER = Pattern.compile("(?:转办|转交)(?:这张|该)?工单" + IDENTIFIER + "(?:\\s*(?:给|至)\\s*" + MEMBER + ")?");
    private static final Pattern TRANSFER_TO = Pattern.compile("(?:把|将)?工单" + IDENTIFIER + "\\s*(?:转办|转交)给\\s*" + MEMBER);
    private static final Pattern COMPLETE = Pattern.compile("(?:通过|完成)(?:这张|该)?工单" + IDENTIFIER
        + "(?:[，,]\\s*(?:办理意见|处理意见|说明)[：:]\\s*([^\\r\\n]{1,300}))?");
    private static final Pattern ORDER = Pattern.compile("(?:给|为|把|将)?(?:事件|告警)" + IDENTIFIER +
        "\\s*(?:创建|新建|转成|转为|转)一?(?:张|个)?工单(?:[，,]\\s*(?:使用|选择|流程[：:])\\s*([^，,\\r\\n]{1,75})[，,]\\s*(真实告警|误报))?");
    private static final Pattern ORDER_REPLY = Pattern.compile("(?:使用|选择)?\\s*([^，,\\r\\n]{1,75})[，,]\\s*(真实告警|误报)");
    private static final Pattern REVIEW = Pattern.compile("(?:提交|发起|立即)?(?:AI|大模型|视觉)?复核(?:一下)?(?:事件|告警)" + IDENTIFIER);
    private static final Pattern RESULT = Pattern.compile("(?:查看|查询|跟踪|看看)(?:大模型|视觉)?复核任务" + IDENTIFIER + "\\s*(?:的)?(?:结果|状态|进度)?");
    private static final Pattern DECISION = Pattern.compile("(?:把|将)?复核任务" + IDENTIFIER +
        "\\s*(?:人工)?(?:判定为|确认为|改判为|标记为)\\s*(真实告警|确认事件|误报)");
    private static final Pattern STATUS = Pattern.compile("(?:把|将)?(?:事件|告警)" + IDENTIFIER +
        "\\s*(?:的)?(?:处置状态|处理状态|状态)?\\s*(?:更新为|设为|设置为|改为|标记为|改成)\\s*(待处理|处理中|已完成|已关闭)(?:[，,]\\s*(?:处理结果|处置结果)[：:]\\s*(.{1,500}))?");
    private static final Pattern FEEDBACK = Pattern.compile("(?:将|把|反馈)?(?:事件|告警)" + IDENTIFIER +
        "\\s*(?:反馈为|确认为)\\s*(真实告警|维保|误报)[，,]\\s*(待处理|已完成)(?:[，,]\\s*(?:反馈说明|处理结果|说明)[：:]\\s*(.{1,500}))?");
    private static final Pattern REPLY = Pattern.compile("(?:(?:事件|告警|工单|任务)?(?:编号|ID)\\s*[是为:：#]?\\s*)?(" + ID + ")");
    private static final Pattern POSITION = Pattern.compile("(?:刚才(?:列表(?:里|中)?)?的?)?第([0-9一二两三四五六七八九十]+)(?:个|张|条)(工单|事件|告警)");

    final Kind kind;
    final String id, state, classification, note;
    int ordinal;
    String taskId;

    private AssistantIncidentCommand(Kind kind, String id, String state, String classification, String note) {
        this.kind = kind; this.id = id; this.state = state; this.classification = classification; this.note = note;
    }

    static AssistantIncidentCommand parse(String input) {
        String question = input.trim().replaceFirst("^(?:(?:麻烦|请|帮我|给我)\\s*)+", "").replaceFirst("[。！]$", "").trim();
        if (question.matches("(?s).*(?:可以吗|好吗|是否|能否|[?？])$")) return null;
        Matcher ordinal = POSITION.matcher(question);
        if (ordinal.find()) {
            String rewritten = question.substring(0, ordinal.start()) + ordinal.group(2) + " LOOKUP " + question.substring(ordinal.end());
            AssistantIncidentCommand result = literal(rewritten.trim());
            if (result == null || !"LOOKUP".equals(result.id)) return literal(question);
            result.ordinal = AssistantOperationCommand.ordinal(ordinal.group(1));
            return result;
        }
        return literal(question);
    }

    private static AssistantIncidentCommand literal(String question) {
        if (CLAIMABLE.matcher(question).matches()) return new AssistantIncidentCommand(Kind.CLAIMABLE, null, null, null, null);
        Matcher transfer = TRANSFER_TO.matcher(question);
        if (!transfer.matches()) transfer = TRANSFER.matcher(question);
        if (transfer.matches()) return new AssistantIncidentCommand(Kind.TRANSFER_ORDER, transfer.group(1), transfer.group(2), null, null);
        Matcher order = ORDER.matcher(question);
        if (order.matches()) return new AssistantIncidentCommand(Kind.CREATE_ORDER, order.group(1), order.group(2), order.group(3), null);
        Matcher complete = COMPLETE.matcher(question);
        if (complete.matches()) return new AssistantIncidentCommand(Kind.COMPLETE_ORDER, complete.group(1), null, null, complete.group(2));
        Matcher match = CLAIM.matcher(question);
        if (match.matches()) return simple(Kind.CLAIM, match);
        match = REVIEW.matcher(question);
        if (match.matches()) return simple(Kind.REVIEW, match);
        match = RESULT.matcher(question);
        if (match.matches() && (match.group(1) != null || question.matches(".*(?:结果|状态|进度)$"))) return simple(Kind.REVIEW_RESULT, match);
        match = DECISION.matcher(question);
        if (match.matches()) return new AssistantIncidentCommand(Kind.DECISION, match.group(1), null, match.group(2), null);
        match = STATUS.matcher(question);
        if (match.matches()) return new AssistantIncidentCommand(Kind.STATUS, match.group(1), match.group(2), null, match.group(3));
        match = FEEDBACK.matcher(question);
        if (match.matches()) return new AssistantIncidentCommand(Kind.FEEDBACK, match.group(1), match.group(3), match.group(2), match.group(4));
        return null;
    }

    private static AssistantIncidentCommand simple(Kind kind, Matcher match) {
        return new AssistantIncidentCommand(kind, match.group(1), null, null, null);
    }

    static String replyId(String question) {
        Matcher match = REPLY.matcher(question.trim());
        if (!match.matches()) return null;
        String id = match.group(1);
        // A free-standing English response such as "cancel" is not an implicit ID.
        return !id.equals(question.trim()) || id.matches(".*[0-9].*") ? id : null;
    }

    AssistantIncidentCommand withId(String value) {
        return new AssistantIncidentCommand(kind, value, state, classification, note);
    }

    AssistantIncidentCommand recipient(String input) {
        return input.matches(MEMBER) ? new AssistantIncidentCommand(kind, id, input, null, null) : null;
    }

    AssistantIncidentCommand feedback(String decision) {
        return new AssistantIncidentCommand(Kind.FEEDBACK, id, state, decision, note);
    }

    AssistantIncidentCommand selectWorkflow(String answer) {
        Matcher selection = ORDER_REPLY.matcher(answer);
        return selection.matches() ? new AssistantIncidentCommand(Kind.CREATE_ORDER, id,
            selection.group(1).trim(), selection.group(2), null) : null;
    }
}
