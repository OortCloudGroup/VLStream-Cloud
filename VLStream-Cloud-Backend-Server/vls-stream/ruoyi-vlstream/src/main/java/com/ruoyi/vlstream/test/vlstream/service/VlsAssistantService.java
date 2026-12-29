package com.ruoyi.vlstream.test.vlstream.service;

import cn.dev33.satoken.exception.NotPermissionException;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.vlstream.test.vlstream.service.VlsAssistantQuery.Call;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Service
@RequiredArgsConstructor
public class VlsAssistantService {
    private final VlsAssistantDataTools data;
    private final LlmSystemProviderService providers;
    private final OpenAiVisionClient model;
    private static final String NO_QUERY = "当前可用的查询无法核实这个问题，尚未取得业务结果。你最想核对哪项数据？";
    private static String clarification(String scope) {
        switch (scope) {
            case "target": return "你想查哪一个对象？可以提供名称，或先让我列出可见记录，再按序号选择。";
            case "period": return "你想查哪个时间范围？例如今天、昨天或最近七天。";
            case "work_order_scope": return "你想查自己发起、待你办理、已办理，还是可签收的工单？";
            case "event_duration": return "计算处理时长需要同一条告警的上报时间和办结时间。当前查询工具无法核实办结时间，因此没有计算结果。你可以先查告警列表和处理状态。";
            default: return NO_QUERY;
        }
    }
    private static final Pattern DEVICE_COUNT = Pattern.compile("(?:我|我们|当前账号|当前租户|平台|系统)?(?:现在|目前|当前)?(?:一共|总共|共有|可见)?"
        + "(?:(?:有|共有|总共|共)?(?:多少|几)(?:个|台)?(在线|离线|未知)?(?:的)?(?:设备|摄像头|摄像机)"
        + "|(?:有|共)?(?:多少|几)(?:个|台)?(?:设备|摄像头|摄像机)(?:目前|现在|当前)?(?:是|处于)?(在线|离线|未知)(?:状态)?"
        + "|(在线|离线|未知)?(?:设备|摄像头|摄像机)(?:总数|数量|一共有多少|有多少|多少)(?:是多少|有多少|多少|台|个)?)");
    private static final Pattern DEVICE_LIST = Pattern.compile("(?:当前|现在|目前)?(?:有|查看|列出|显示)?"
        + "(?:哪些(在线|离线|未知)(?:的)?(?:设备|摄像头|摄像机)|(?:设备|摄像头|摄像机)(?:里|中)?(?:有)?哪些(在线|离线|未知)"
        + "|(在线|离线|未知)(?:的)?(?:设备|摄像头|摄像机)(?:有)?哪些|(在线|离线|未知)(?:设备|摄像头|摄像机)清单)");
    private static final Pattern EVENT = Pattern.compile("(?:(今天|今日|昨天|最近七天|近七天|近7天|最近7天|全部))?(?:一共|总共)?(?:有)?(多少|哪些|几条)(?:个|条|起)?(?:正式)?(?:告警|报警|事件)(?:事件)?");
    private static final Pattern CATALOG = Pattern.compile("(?:当前|目前|现在)?(?:一共|总共)?有?(多少|几|哪些)(?:个|条|项)?(数据集|算法|训练任务|模型|用户|角色|部门)");

    @Data
    public static class Request {
        private boolean visionProvider;
        private String question;
        private Integer reviewResultOrdinal, deviceStatusOrdinal, eventDetailOrdinal, eventDeliveryOrdinal, eventReviewCheckOrdinal;
        private List<String> history;
        private String conversationId;
        private String requestId;
        private String clarificationId;
        private boolean modelPlannedQuery, deviceNextPage;
        private java.util.Map<String,String> referenceSnapshots;
    }

    @Getter
    @lombok.RequiredArgsConstructor
    public static class Answer {
        private final String answer;
        private final Set<String> sources;
        private final String queriedAt;
        private final List<String> tools;
        private final String action;
        private final String sceneMode;
        private final boolean requiresDeviceSelection;
        private final VlsAssistantActionService.Preview preview;
        @lombok.Setter private String listSnapshotId;
        @lombok.Setter private String clarificationId;
        @lombok.Setter private String reviewTaskId;
        @lombok.Setter private String workOrderRecordId;
        @lombok.Setter private String feedbackEvent;
        @lombok.Setter private String deliveryEventId;
        @lombok.Setter private List<String> workflowStarts;
        @lombok.Setter private Boolean workflowMemoryHandled;
    }

    public Answer query(Request request) {
        if (request == null || !validQuestion(request.question)) throw new ServiceException("问题须为 1 到 1000 字", 400);
        List<String> history = request.history == null ? Collections.emptyList() : request.history;
        if (history.size() > 6 || history.stream().anyMatch(value -> !validQuestion(value))) throw new ServiceException("对话上下文无效", 400);
        List<Call> calls = plan(request.question.trim(), history, request.modelPlannedQuery, request.visionProvider);
        if (!calls.isEmpty() && calls.get(0).tool == VlsAssistantQuery.clarify_query)
            return new Answer(clarification(calls.get(0).scope), Collections.emptySet(), Instant.now().toString(),
                Collections.emptyList(), null, null, false, null);
        if (!calls.isEmpty() && calls.get(0).tool == VlsAssistantQuery.guide_workflow) {
            Answer response = new Answer("这项业务可以从以下步骤办理。", Collections.emptySet(), Instant.now().toString(),
                Collections.emptyList(), "guide_workflow", null, false, null);
            response.setWorkflowStarts(calls.stream().map(call -> call.scope).collect(java.util.stream.Collectors.toList()));
            return response;
        }
        List<String> paragraphs = new ArrayList<>();
        List<String> tools = new ArrayList<>();
        Set<String> sources = new LinkedHashSet<>();
        String sceneMode = null;
        boolean onlyDenials = true;
        for (Call call : calls) {
            if (call.tool == VlsAssistantQuery.open_scene_editor) {
                sceneMode = call.scope;
                paragraphs.add("可以将这段描述带入视频广场的场景编辑器，确认后生成或修改个人视图。");
                continue;
            }
            try {
                String evidence = call.keyword == null ? data.execute(call.tool.name(), call.scope) :
                    data.execute(call.tool.name(), call.scope, call.keyword);
                if (StringUtils.isBlank(evidence)) throw new ServiceException("查询缺少业务结果");
                paragraphs.add(evidence);
                tools.add(call.tool.name());
                sources.add(call.tool.source);
                if ("today_offline".equals(call.scope)) sources.add(VlsAssistantQuery.device_stats.source);
            } catch (RuntimeException failure) {
                Integer code = failure instanceof ServiceException ? ((ServiceException) failure).getCode() : null;
                boolean denied = failure instanceof NotPermissionException || Integer.valueOf(403).equals(code);
                onlyDenials &= denied;
                String message = call.tool.source + (denied ? "：当前账号无权查询。" : "：这次未能取得完整数据，请稍后重试。");
                paragraphs.add(message);
            }
        }
        if (!calls.isEmpty() && tools.isEmpty() && sceneMode == null) {
            throw new ServiceException(String.join("\n", paragraphs), onlyDenials ? 403 : 503);
        }
        boolean selectDevices = sceneMode != null && (REFERS_TO_SELECTION.matcher(request.question).find()
            || NAMED_FILTER.matcher(request.question).find() || request.question.matches(".*(?:在线|离线)(?:的)?(?:设备|摄像头).*"));
        return new Answer(paragraphs.isEmpty() ? NO_QUERY : String.join("\n\n", paragraphs), sources,
            Instant.now().toString(), tools, sceneMode == null ? null : "edit_scene", sceneMode, selectDevices, null);
    }

    private List<Call> plan(String question, List<String> history, boolean modelPlannedQuery, boolean visionProvider) {
        Call common = commonQuery(normalize(question), history);
        if (!modelPlannedQuery && common != null) return Collections.singletonList(common);
        ObjectNode input = VlsAssistantQuery.JSON.createObjectNode();
        input.set("previous_user_questions", VlsAssistantQuery.JSON.valueToTree(history));
        input.put("question", question);
        List<Call> calls = null;
        String rules = VlsAssistantQuery.instructions();
        String schema = VlsAssistantQuery.functionSchema();
        String inputJson = input.toString();
        String raw = null;
        try {
            raw = model.planBusinessQuery(visionProvider ? providers.requireVision() : providers.requireAuthorized(), rules, inputJson, schema);
        } catch (ServiceException failure) {
            if (!OpenAiVisionClient.TOOL_PLAN_LENGTH_LIMIT.equals(failure.getMessage())) throw failure;
        }
        if (raw != null) {
            try { calls = VlsAssistantQuery.parse(raw); }
            catch (ServiceException invalidPlan) {
                if (!Integer.valueOf(422).equals(invalidPlan.getCode())) throw invalidPlan;
            }
        }
        if (calls == null) {
            // Retry only planning, before executing any business tools. Never replay raw model output.
            String retryRules = rules + " 上次未得到完整有效的查询计划。请重新选择查询，每个 scope 必须属于所选工具。";
            calls = VlsAssistantQuery.parse(model.planBusinessQuery(visionProvider ? providers.requireVision() : providers.requireAuthorized(),
                retryRules, inputJson, schema, true, false));
        }
        for (Call call : calls) {
            if (call.keyword != null && !question.contains(call.keyword)) {
                boolean fromPriorSelection = !NAMED_FILTER.matcher(question).find() && REFERS_TO_SELECTION.matcher(question).find()
                    && history.stream().anyMatch(text -> text.contains(call.keyword));
                if (!fromPriorSelection) return Collections.emptyList();
            }
        }
        return coversFilters(question, calls) ? calls : Collections.emptyList();
    }

    // Fail closed if a model silently drops a common filter which these reporting APIs cannot express.
    private static boolean coversFilters(String question, List<Call> calls) {
        if (calls.isEmpty() || calls.get(0).tool == VlsAssistantQuery.clarify_query || calls.get(0).tool == VlsAssistantQuery.open_scene_editor || calls.get(0).tool == VlsAssistantQuery.guide_workflow) return true;
        if (question.matches(".*(?:告警|事件|报警).*") && question.matches(".*(?:时长|平均.*分钟|平均用时|耗时).*")) return false;
        boolean explicitName = NAMED_FILTER.matcher(question).find();
        if (explicitName && calls.stream().noneMatch(call -> call.keyword != null)) return false;
        // Strip only an explicitly named identifier. A place in the question is not evidence that
        // the place name is present in a device name or serial number.
        String conditions = question;
        if (explicitName) {
            for (Call call : calls) {
                if (call.keyword != null) conditions = conditions.replace(call.keyword, "");
            }
        }
        if (UNSUPPORTED_PERIOD.matcher(conditions).find() || UNSUPPORTED_FILTER.matcher(conditions).find()
            || unsupportedDeviceFilter(conditions)) return false;
        if (question.matches(".*(?:昨天|昨日|yesterday).*") && calls.stream().noneMatch(call -> "yesterday".equals(call.scope))) return false;
        if (question.matches(".*(?:近[7七]天|过去[7七]天).*") && calls.stream().noneMatch(call -> "week".equals(call.scope))) return false;
        if (question.matches(".*(?:今天|今日|today).*") && question.matches(".*(?:告警|事件|报警|alerts?).*")
            && calls.stream().noneMatch(call -> "today".equals(call.scope) || "today_offline".equals(call.scope))) return false;
        // An onboarding purpose is not a request to count the device inventory.
        // Strip only this complete purpose clause. Filter and date checks above still see the entire request.
        String requestedTopics = question.replaceFirst("^(?:我|我们)?(?:准备|打算|计划)(?:接入|接入到平台|接入到系统)(?:一种|一类|一台|一批)?新?(?:设备|摄像机|摄像头)[，,。]\\s*(?=(?:请|帮我|分别|查询|列出|查看))", "");
        if (requestedTopics.matches(".*(?:和|以及|分别|另外|同时|还有).*")) {
            if (requestedTopics.matches(".*(?:设备|摄像头|摄像机).*") && calls.stream().noneMatch(call ->
                call.tool.name().startsWith("device_") || "today_offline".equals(call.scope))) return false;
            for (String[] topic : COMPOUND_TOPICS) {
                if (requestedTopics.matches(topic[0]) && calls.stream().noneMatch(call -> call.tool.name().startsWith(topic[1]))) return false;
            }
        }
        return true;
    }

    private static boolean unsupportedDeviceFilter(String conditions) {
        if (!DEVICE_NOUN.matcher(conditions).find()) return false;
        String affirmative = conditions.replace("有没有", "有").replace("有无", "有");
        if (NEGATED_EVENTS.matcher(affirmative).find() && DEVICE_SELECTION.matcher(affirmative).find()) return true;
        Matcher qualifier = QUALIFIED_DEVICE_STATUS.matcher(conditions);
        while (qualifier.find()) {
            // An unmodelled group such as “杭州的离线设备” must not be widened to all offline devices.
            String clause = qualifier.group(1).replaceFirst("^.*(?:以及|同时|和|另外|还有|并且|然后)", "");
            String residual = KNOWN_DEVICE_QUALIFIERS.matcher(clause).replaceAll("");
            if (!residual.isEmpty()) return true;
        }
        return false;
    }

    private static final Pattern DEVICE_NOUN = Pattern.compile("设备|摄像头|摄像机|摄像设备|cameras?|devices?", Pattern.CASE_INSENSITIVE);
    private static final Pattern NEGATED_EVENTS = Pattern.compile("(?:没(?:有)?|未曾?|不曾|零|无|从未).{0,8}(?:告警|报警|事件|报过警)"
        + "|(?:告警|报警|事件)(?:数量|数)?(?:等于|为|是)?(?:0|零)|without (?:any )?(?:alerts?|events?)", Pattern.CASE_INSENSITIVE);
    private static final Pattern DEVICE_SELECTION = Pattern.compile("哪些|哪几台|几台|多少台|(?:告警|报警|事件|报过警).{0,5}的.{0,8}(?:设备|摄像头|摄像机)|which (?:devices?|cameras?)", Pattern.CASE_INSENSITIVE);
    private static final Pattern QUALIFIED_DEVICE_STATUS = Pattern.compile("([\\p{L}0-9_-]{1,80}?)的(?:全部|所有)?(?:在线|离线|未知)(?:的)?(?:设备|摄像头|摄像机)");
    private static final Pattern KNOWN_DEVICE_QUALIFIERS = Pattern.compile("名称包含|名称为|名字为|设备编号|设备ID|名为|叫做|查一下|看一下|告诉我|帮我|列出|请问|请|查看|查询|统计|显示|列举|目前|现在|当前|全部|所有|系统|平台|账号|租户|账户|权限|可以|可见|有权|访问|多少|哪些|其中|这些|我能看到|我能看|看到|可看|我们|我|有|查|看|里|内|中|下|的");

    private static final String[][] COMPOUND_TOPICS = {
        {".*(?:告警|报警|事件).*", "event_"}, {".*数据集.*", "dataset_"}, {".*算法(?!模型|训练|仓库中的模型).*", "algorithm_"},
        {".*训练任务.*", "training_"}, {".*(?<!物)(?<!大)模型.*", "model_"},
        {".*物模型.*", "platform_thing_models"}, {".*解析器.*", "platform_parsers"}, {".*工单.*", "work_order_"}, {".*角色.*", "role_"},
        {".*用户.*", "user_"}, {".*部门.*", "department_"}
    };
    private static final Pattern UNSUPPORTED_PERIOD = Pattern.compile("上(?:个)?月|本月|这个月|上[周季度年]|本[周季度年]|去年|今年|前天|历史|"
        + "\\d{4}[-年/]\\d{1,2}|\\d{1,2}月\\d{1,2}[日号]|最近(?:三十|30|一个月)|过去(?:三十|30)|last (?:month|year|week)",
        Pattern.CASE_INSENSITIVE);
    private static final Pattern UNSUPPORTED_FILTER = Pattern.compile("哪个园区|位于|所在地|地址包含|按(?:区域|园区|部门|协议)|[A-Za-z0-9一二三四五六七八九十]+(?:栋|号楼|园区|区域|片区)|"
        + "排名|排行|增长率|环比|同比|平均|最多的|top\\s*[0-9]", Pattern.CASE_INSENSITIVE);
    private static final Pattern NAMED_FILTER = Pattern.compile("名(?:字|称)?(?:为|叫|含)|名称包含|设备编号|设备ID|[“「『\"]|named|name contains", Pattern.CASE_INSENSITIVE);
    private static final Pattern REFERS_TO_SELECTION = Pattern.compile("这[批组些几]|那[几些]台|它们|其中|刚才|已选|选中|those|these|selected|previous", Pattern.CASE_INSENSITIVE);

    // Match complete, unambiguous questions only. Named filters and compound requests go to the planner.
    private static Call commonQuery(String question, List<String> history) {
        if (question.matches("我是谁|我(?:现在|当前)?(?:是哪个|用的是哪个)(?:账号|账户|租户)|查看(?:我的|当前)(?:账号|登录身份|身份信息)"))
            return new Call(VlsAssistantQuery.session_identity, "all");
        if (question.matches("我能(?:访问|使用|看到)哪些(?:功能|菜单|页面)|(?:查看|列出)我的(?:功能|菜单|权限)"))
            return new Call(VlsAssistantQuery.authorized_menu_list, "all");
        if (question.matches("(?:查看|列出)(?:我可见的)?算力(?:市场|资源目录)|算力市场有哪些资源"))
            return new Call(VlsAssistantQuery.compute_market_list, "all");
        if (question.matches("(?:查看|列出|查询)(?:我可见的|平台)?物模型(?:目录|列表)?|平台有哪些物模型"))
            return new Call(VlsAssistantQuery.platform_thing_models, "all");
        if (question.matches("(?:查看|列出|查询)(?:我可见的|平台)?(?:协议)?解析器(?:目录|列表)?|平台有哪些解析器"))
            return new Call(VlsAssistantQuery.platform_parsers, "all");
        if (question.matches("(?:查看|列出|查询)(?:我的)?智能编排场景|我有多少(?:个)?智能编排场景"))
            return new Call(VlsAssistantQuery.cloud_scene_list, "all");
        if (question.matches("(?:查看|列出|查询)(?:我的)?智能编排任务(?:配置)?|我有多少(?:个)?智能编排任务"))
            return new Call(VlsAssistantQuery.cloud_task_list, "all");
        if (question.matches("(?:查看|列出|查询)(?:我的)?智能编排运行(?:记录|状态)"))
            return new Call(VlsAssistantQuery.cloud_run_list, "all");
        if (question.matches("(?:查看|列出|查询)(?:当前租户的)?(?:视觉|大模型)复核(?:队列|任务(?:列表)?)"))
            return new Call(VlsAssistantQuery.review_task_list, "all");
        if (question.matches("(?:查看|列出|显示|查询)(?:所有|全部)?算法分类|(?:有)?哪些算法分类|算法分类(?:有哪些|列表)"))
            return new Call(VlsAssistantQuery.category_list, "all");
        if ("How many devices do I have".equalsIgnoreCase(question)) return new Call(VlsAssistantQuery.device_stats, "all");
        if ("How many devices are online".equalsIgnoreCase(question)) return new Call(VlsAssistantQuery.device_stats, "online");
        if ("How many alerts were reported today".equalsIgnoreCase(question)) return new Call(VlsAssistantQuery.event_stats, "today");
        if ("How many datasets are there".equalsIgnoreCase(question)) return new Call(VlsAssistantQuery.dataset_stats, "all");
        if ("How many training jobs are there".equalsIgnoreCase(question)) return new Call(VlsAssistantQuery.training_stats, "all");
        if ("Which features can I access".equalsIgnoreCase(question)) return new Call(VlsAssistantQuery.authorized_menu_list, "all");
        Matcher count = DEVICE_COUNT.matcher(question);
        if (count.matches()) return new Call(VlsAssistantQuery.device_stats, deviceScope(count));
        Matcher devices = DEVICE_LIST.matcher(question);
        if (devices.matches()) return new Call(VlsAssistantQuery.device_list, deviceScope(devices));
        Matcher event = EVENT.matcher(question);
        if (event.matches()) {
            String period = event.group(1);
            String scope = period == null || "全部".equals(period) ? "all" :
                "昨天".equals(period) ? "yesterday" : period.startsWith("今") ? "today" : "week";
            return new Call("哪些".equals(event.group(2)) ? VlsAssistantQuery.event_list : VlsAssistantQuery.event_stats, scope);
        }
        Matcher catalog = CATALOG.matcher(question);
        if (catalog.matches()) {
            boolean list = "哪些".equals(catalog.group(1));
            switch (catalog.group(2)) {
                case "数据集": return new Call(list ? VlsAssistantQuery.dataset_list : VlsAssistantQuery.dataset_stats, "all");
                case "算法": return new Call(list ? VlsAssistantQuery.algorithm_list : VlsAssistantQuery.algorithm_stats, "all");
                case "训练任务": return new Call(list ? VlsAssistantQuery.training_list : VlsAssistantQuery.training_stats, "all");
                case "模型": return new Call(list ? VlsAssistantQuery.model_list : VlsAssistantQuery.model_stats, "all");
                case "用户": if (!list) return new Call(VlsAssistantQuery.user_count, "all"); break;
                case "角色": if (!list) return new Call(VlsAssistantQuery.role_count, "all"); break;
                case "部门": if (!list) return new Call(VlsAssistantQuery.department_count, "all"); break;
                default: break;
            }
        }
        if (!history.isEmpty()) {
            String prior = normalize(history.get(history.size() - 1));
            if (isAllDevices(prior) && question.matches("(?:其中|里面)?(?:有)?哪些(?:是)?离线(?:的)?")) {
                return new Call(VlsAssistantQuery.device_list, "offline");
            }
            if (isOfflineList(history) && question.matches("(?:其中|它们|这些(?:离线)?设备|这些摄像头)(?:在)?今[天日](?:有|产生过|发生过|报过)?哪些(?:告警|警|事件)")) {
                return new Call(VlsAssistantQuery.event_list, "today_offline");
            }
        }
        return null;
    }

    private static boolean isOfflineList(List<String> history) {
        String last = normalize(history.get(history.size() - 1));
        Matcher deviceList = DEVICE_LIST.matcher(last);
        if (deviceList.matches()) return "offline".equals(deviceScope(deviceList));
        return history.size() >= 2 && isAllDevices(normalize(history.get(history.size() - 2)))
            && last.matches("(?:其中|里面)?(?:有)?哪些(?:是)?离线(?:的)?");
    }

    private static boolean isAllDevices(String question) {
        Matcher devices = DEVICE_COUNT.matcher(question);
        return devices.matches() && "all".equals(deviceScope(devices));
    }

    private static String deviceScope(Matcher match) {
        for (int i = 1; i <= match.groupCount(); i++) {
            if (match.group(i) == null) continue;
            switch (match.group(i)) {
                case "在线": return "online";
                case "离线": return "offline";
                default: return "unknown";
            }
        }
        return "all";
    }

    private static boolean validQuestion(String text) {
        return StringUtils.isNotBlank(text) && text.length() <= 1000;
    }

    private static String normalize(String text) {
        return text.trim().replaceAll("[？?。！!\\s]+$", "").replaceFirst("^(?:请问|麻烦问下)", "");
    }
}
