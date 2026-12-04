package com.ruoyi.vlstream.test.vlstream.service;

import cn.dev33.satoken.stp.StpUtil;
import com.ruoyi.common.utils.JsonUtils;
import com.ruoyi.common.core.domain.model.LoginUser;
import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.common.helper.LoginHelper;
import com.ruoyi.vlstream.test.vlstream.cloudai.CloudAiService;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import org.apache.commons.codec.digest.DigestUtils;
import org.apache.commons.lang3.StringUtils;
import org.redisson.api.RScript;
import org.redisson.api.RedissonClient;
import org.redisson.client.codec.StringCodec;
import org.springframework.stereotype.Service;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;

import java.util.*;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class VlsAssistantMemory {
    private static final String ATTRIBUTE = VlsAssistantMemory.class.getName();
    private static final Pattern UUID = Pattern.compile("[a-fA-F0-9]{8}(?:-[a-fA-F0-9]{4}){3}-[a-fA-F0-9]{12}");
    private static final Pattern SECRET = Pattern.compile("(?i)bearer\\s+|(?:password|passwd|api[_ -]?key|token|secret|密码|密钥|令牌)\\s*[:=：为是]|[?&](?:sign|credential|authorization)=");
    private static final String CLOSED = "-";
    static final String APPEND_TURN = "if redis.call('LINDEX',KEYS[1],0)==ARGV[1] then return 0 end; "
        + "if ARGV[5]=='1' then for _,row in ipairs(redis.call('LRANGE',KEYS[1],-tonumber(ARGV[3]),-1)) do "
        + "if row==ARGV[2] then return 1 end; local ok,turn=pcall(cjson.decode,row); "
        + "if ok and type(turn)=='table' and turn.requestId==ARGV[6] then return 0 end end end; "
        + "redis.call('RPUSH',KEYS[1],ARGV[2]); redis.call('LTRIM',KEYS[1],-tonumber(ARGV[3]),-1); "
        + "return redis.call('EXPIRE',KEYS[1],ARGV[4])";
    private static final Pattern IDENTITY_INPUT = Pattern.compile("(?iu)账[号户]|帐[号户]|用户[名号]|用户\\s*(?:ID|编号)|登录名|联系人|邮箱|邮件地址|手机号|手机号码|身份证|银行卡|收款人|账户持有人|\\b(?:account|username|user[_ -]?id|e-?mail|credential|cookie|access[_ -]?key|private[_ -]?key)\\b|[@＠]|(?:[0-9a-f]{1,4}:){2,}[0-9a-f:]*|::[0-9a-f]+|(?<![0-9])(?:[0-9]{1,3}\\.){3}[0-9]{1,3}(?![0-9])");
    private static final Pattern GUIDE_VALUE = Pattern.compile("(?iu)[「」『』“”\"'<>/\\\\=：:]|[0-9]{4,}|[a-z0-9_-]{16,}|(?:[a-z0-9_-]+\\.)+[a-z]{2,}");
    // Short unlabelled account names, such as an email local part, cannot reliably be
    // distinguished from ordinary words. Only retain plain business wording in a model-guided turn.
    private static final Pattern GUIDE_WORD = Pattern.compile("(?i)[a-z][a-z0-9_-]*");
    private static final Set<String> GUIDE_VOCABULARY = new HashSet<>(Arrays.asList(
        ("vls ai gpu cpu llm wvp ipc s3 pt om onnx rknn i me my we our a an the to for on of in from with and or "
        + "please can could would like want need help show see look list check create new get find start stop "
        + "import upload prepare train training trained model models dataset datasets sample samples tasks task "
        + "annotation annotations label labels candidate candidates pending still waiting review data images image "
        + "progress status how what which are is any many available version versions files file results").split(" ")));
    private static final int RETAIN = 64;
    private static final int TTL_SECONDS = 7 * 24 * 3600;
    private static final int MAX_CONTEXT_CHARS = 1800;
    private static final Pattern PRIVATE_INPUT = Pattern.compile("(?iu)(?:[a-z][a-z0-9+.-]*://|www\\.|https?\\b|(?:[a-z0-9-]+\\.)+[a-z]{2,}(?:[/?:#\\s]|$)|\\b(?:\\d{1,3}\\.){3}\\d{1,3}\\b|[/\\\\][?&][\\w-]+=|[\\r\\n]|密码|口令|密钥|令牌|验证码|授权码|私钥|token|bearer|password|passwd|api[ _-]?key|secret|authorization|-----BEGIN|[a-z0-9_/+=-]{40,})");
    private static final Pattern NATIVE_INTENT = Pattern.compile("(?iu)^(?:(?:请|麻烦|帮我|给我|我想|我要|我想要|使用|用)){0,3}(?:创建|新建|新增|添加|开始|启动|付费|开机|停止|关机|结算|取消|核对|列出|查看|查找|查询|看|统计|跟踪|等待|保存|导入|导出|上传|下载|下发|部署|转换|发布|上架|下架|获取|删除|恢复|修改|调整|移除|编辑|命名|移动|复制|生成|标注|训练|抓拍|播放|预览|打开|关联|绑定|解绑|分享|共享|升级|申请|续费|冻结|检查|完成|重试|继续|批量|把|将|用|使用|在|有多少|how many\\b|list\\b|show\\b|get\\b|create\\b|start\\b|stop\\b|update\\b|delete\\b).+");
    private static final Pattern REFERENCE = Pattern.compile("其中|这些|那些|它们?|该(?:项|记录|任务|设备)|这个|那个|上次|上一|刚才|分别|第.{1,3}(?:项|个|台|条)|^(?:还有|然后|那|再)|(?:呢|怎么样)[？?。]?$", Pattern.CASE_INSENSITIVE);
    private static final Pattern BUSINESS_SUBJECT = Pattern.compile("(?iu)设备|摄像|录像|回放|实况|直播|通道|固件|抓图|视频|数据|标签|标注|样本|图片|导入|来源|划分|训练|验证|模型|版本|快照|算法|分类|算力|实例|订单|钱包|费用|余额|账单|报价|开机|关机|工单|告警|角色|部门|任务|GPU|PT|ONNX|OM|RKNN|dataset|model|device|training|algorithm|camera|billing|order");
    private static final Pattern OTHER_STARTS = Pattern.compile("^(?:(?:请|麻烦|帮我|给我)\\s*)*(?:给|为|对|从|本地导入|对象存储|S3|公开|制作|准备|读取|划分|重新划分|分配|回退|重命名|抓图|调取|申请).+");
    private static final Pattern COMMON_WORDS = Pattern.compile("多少个|多少台|多少|有哪些|哪些|几个|有无|是否|共有|查询|查看|帮我|请问|我想|列出|最近|今天|昨天|有没有|怎么|办理|检查|创建");
    private final RedissonClient redis;
    private final VlsEventReportApplicationService mode;

    @Data
    public static class Turn {
        private String question;
        private String requestId;
        private String origin;
        private List<String> tools = Collections.emptyList();
        private Map<String, List<String>> references = Collections.emptyMap();
    }

    private String key(String id) {
        if (id == null || !UUID.matcher(id).matches()) throw new ServiceException("会话编号无效。", 400);
        LoginUser user = LoginHelper.getLoginUser();
        String session = StpUtil.getTokenValue();
        if (user == null || StringUtils.isAnyBlank(session, user.getUserId())) throw new ServiceException("请先登录。", 401);
        // Only the digest is stored. Re-login or a permission change yields a different memory namespace.
        List<Object> scope = Arrays.asList(mode.isMultiTenant(), CloudAiService.tenant(), user.getUserId(), user.getDeptId(),
            session, new TreeSet<>(StpUtil.getRoleList()), new TreeSet<>(StpUtil.getPermissionList()), id);
        return "vls:assistant:memory:v1:" + DigestUtils.sha256Hex(JsonUtils.toJsonString(scope));
    }

    private List<Turn> read(String id) {
        if (id == null) return Collections.emptyList();
        String currentKey = key(id);
        RequestAttributes request = RequestContextHolder.getRequestAttributes();
        if (request != null) {
            String attribute = ATTRIBUTE + ".scope." + id;
            Object initial = request.getAttribute(attribute, RequestAttributes.SCOPE_REQUEST);
            if (initial != null && !initial.equals(currentKey)) throw new ServiceException("当前账号权限已变化，请重新查询。", 403);
            request.setAttribute(attribute, currentKey, RequestAttributes.SCOPE_REQUEST);
        }
        List<String> rows = redis.<String>getList(currentKey, StringCodec.INSTANCE).range(-RETAIN, -1);
        return rows.stream().filter(row -> !CLOSED.equals(row)).map(row -> JsonUtils.parseObject(row, Turn.class)).collect(Collectors.toList());
    }

    public List<String> questions(String id) {
        return read(id).stream().map(Turn::getQuestion).collect(Collectors.toList());
    }

    public List<String> history(String id, String question) {
        return select(read(id), question);
    }

    static List<String> select(List<Turn> turns, String question) {
        int size = turns.size();
        Set<String> words = terms(question);
        boolean needsRecent = REFERENCE.matcher(question).find();
        Map<Integer, Integer> scores = new HashMap<>();
        for (int i = 0; i < size; i++) {
            Turn turn = turns.get(i);
            Set<String> overlap = terms(turn.question);
            overlap.retainAll(words);
            int score = overlap.size();
            for (Map.Entry<String,Pattern> topic : TOPICS.entrySet()) {
                if (topic.getValue().matcher(question).find() && (topic.getValue().matcher(turn.question).find() ||
                        turn.tools.stream().anyMatch(tool -> tool.startsWith(topic.getKey())))) score += 16;
            }
            if (needsRecent && i >= size - 2) score += 32;
            if (score > 0) scores.put(i, score);
        }
        List<Integer> ranked = new ArrayList<>(scores.keySet());
        ranked.sort(Comparator.<Integer>comparingInt(scores::get).thenComparingInt(i -> i).reversed());
        Set<Integer> selected = new TreeSet<>();
        Set<String> seen = new HashSet<>();
        int remaining = MAX_CONTEXT_CHARS;
        for (int index : ranked) {
            String prior = turns.get(index).question;
            if (prior.length() > remaining || !seen.add(prior)) continue;
            selected.add(index);
            remaining -= prior.length();
            if (selected.size() == 6) break;
        }
        return selected.stream().map(i -> turns.get(i).question).collect(Collectors.toList());
    }

    private static final Map<String,Pattern> TOPICS = new LinkedHashMap<>();
    static {
        String[][] terms = {{"device", "设备|摄像|相机|镜头|离线|在线|camera|device"}, {"dataset","数据集|dataset"},
            {"category","分类|类别|category"}, {"event","告警|事件|报警|alert"}, {"algorithm","算法|algorithm"},
            {"model","模型|model"}, {"training","训练|training"}, {"user","用户|user"}, {"role","角色|role"},
            {"department","部门|department"}, {"work_order","工单|work order"}};
        for (String[] entry : terms) TOPICS.put(entry[0], Pattern.compile(entry[1], Pattern.CASE_INSENSITIVE));
    }

    private static Set<String> terms(String question) {
        Set<String> result = new HashSet<>();
        String text = COMMON_WORDS.matcher(StringUtils.defaultString(question).toLowerCase(Locale.ROOT)).replaceAll(" ");
        for (int i = 1; i < text.length(); i++) {
            if (Character.isLetterOrDigit(text.charAt(i - 1)) && Character.isLetterOrDigit(text.charAt(i))) {
                result.add(text.substring(i - 1, i + 1));
            }
        }
        return result;
    }

    public boolean remember(String id, String question, List<String> tools, Map<String,List<String>> references, String requestId) {
        if (id == null || tools == null || tools.isEmpty() || StringUtils.isBlank(question) || question.length() > 1000
                || SECRET.matcher(question).find()) return false;
        Turn turn = new Turn();
        turn.setQuestion(question);
        if (requestId != null && UUID.matcher(requestId).matches()) turn.setRequestId(requestId);
        turn.setTools(new ArrayList<>(tools));
        for (String tool : tools) {
            if (references.containsKey(tool)) {
                if (turn.references.isEmpty()) turn.references = new HashMap<>();
                turn.references.put(tool, references.get(tool));
                if ("device_list".equals(tool) && references.containsKey("device_page"))
                    turn.references.put("device_page",references.get("device_page"));
            }
        }
        return append(id, turn);
    }

    static boolean safeNativeQuestion(String question) {
        if (!safeBusinessQuestion(question)) return false;
        String command = question.trim();
        return NATIVE_INTENT.matcher(command).matches() || OTHER_STARTS.matcher(command).matches();
    }

    private static boolean safeBusinessQuestion(String question) {
        return StringUtils.isNotBlank(question) && question.trim().length() >= 4 && question.length() <= 1000
            && !PRIVATE_INPUT.matcher(question).find() && !SECRET.matcher(question).find()
            && !IDENTITY_INPUT.matcher(question).find() && BUSINESS_SUBJECT.matcher(question).find();
    }

    // Reachable only from a validated server-side guide result. Raw form answers still go
    // through the native endpoint's stricter command grammar. Neither path creates references.
    static boolean safeGuidedQuestion(String question) {
        if (!safeBusinessQuestion(question) || GUIDE_VALUE.matcher(question).find()) return false;
        java.util.regex.Matcher words = GUIDE_WORD.matcher(question);
        while (words.find()) {
            if (!GUIDE_VOCABULARY.contains(words.group().toLowerCase(Locale.ROOT))) return false;
        }
        return true;
    }

    boolean rememberGuidedQuestion(String id, String question, String requestId) {
        return safeGuidedQuestion(question) && appendQuestion(id, question, requestId);
    }

    public boolean rememberQuestion(String id, String question, String requestId) {
        if (!safeNativeQuestion(question)) return false;
        return appendQuestion(id, question, requestId);
    }

    private boolean appendQuestion(String id, String question, String requestId) {
        if (requestId == null || !UUID.matcher(requestId).matches()) return false;
        Turn turn = new Turn();
        turn.setOrigin("USER_QUESTION");
        turn.setQuestion(question.trim());
        turn.setRequestId(requestId);
        return append(id, turn);
    }

    private boolean append(String id, Turn turn) {
        String currentKey = key(id);
        RequestAttributes request = RequestContextHolder.getRequestAttributes();
        if (request != null) {
            Object initial = request.getAttribute(ATTRIBUTE + ".scope." + id, RequestAttributes.SCOPE_REQUEST);
            if (initial != null && !initial.equals(currentKey)) return false;
        }
        Long stored = redis.getScript(StringCodec.INSTANCE).eval(RScript.Mode.READ_WRITE, APPEND_TURN,
            RScript.ReturnType.INTEGER, Collections.singletonList(currentKey),
            CLOSED, JsonUtils.toJsonString(turn), String.valueOf(RETAIN), String.valueOf(TTL_SECONDS), turn.origin == null ? "0" : "1",
            StringUtils.defaultString(turn.requestId));
        return Long.valueOf(1).equals(stored) && turn.requestId != null;
    }

    public void erase(String id) {
        // A concurrent slow query must not recreate a conversation after the user clears it.
        redis.getScript(StringCodec.INSTANCE).eval(RScript.Mode.READ_WRITE,
            "redis.call('DEL',KEYS[1]); redis.call('RPUSH',KEYS[1],ARGV[1]); return redis.call('EXPIRE',KEYS[1],3600)",
            RScript.ReturnType.INTEGER, Collections.singletonList(key(id)), CLOSED);
    }

    public String resolve(String id, String listTool, int ordinal, String seenRequestId) {
        if (seenRequestId == null || !UUID.matcher(seenRequestId).matches()) throw missingSnapshot();
        return resolve(read(id), listTool, ordinal, seenRequestId);
    }

    static String resolve(List<Turn> turns, String listTool, int ordinal, String seenRequestId) {
        // Another tab can share a copied conversation handle. Resolve only the response the
        // current tab actually displayed. Ambiguous replays or evicted lists require a fresh list.
        String resolved = null;
        for (Turn turn : turns) {
            if (seenRequestId == null || !seenRequestId.equals(turn.requestId) || !turn.tools.contains(listTool)) continue;
            List<String> ids = turn.references.get(listTool);
            List<String> page = "device_list".equals(listTool) ? turn.references.get("device_page") : null;
            int index = ordinal;
            if (page != null) {
                if (page.size()!=5 || ordinal<=0) throw missingSnapshot();
                index -= Integer.parseInt(page.get(2));
            }
            if (ids == null || index < 1 || index > ids.size()) throw missingSnapshot();
            String candidate = ids.get(index - 1);
            if (resolved != null && !resolved.equals(candidate)) throw missingSnapshot();
            resolved = candidate;
        }
        if (resolved == null) throw missingSnapshot();
        return resolved;
    }

    private static ServiceException missingSnapshot() {
        return new ServiceException("无法定位所说的那一项，请重新列出记录或指定编号。", 422);
    }

    @SuppressWarnings("unchecked")
    public static Map<String,List<String>> captured() {
        RequestAttributes request = RequestContextHolder.getRequestAttributes();
        if (request == null) return Collections.emptyMap();
        Map<String,List<String>> refs = (Map<String,List<String>>) request.getAttribute(ATTRIBUTE, RequestAttributes.SCOPE_REQUEST);
        if (refs == null) {
            refs = new HashMap<>();
            request.setAttribute(ATTRIBUTE, refs, RequestAttributes.SCOPE_REQUEST);
        }
        return refs;
    }

    public List<String> devicePage(String conversation, String seen) {
        if (seen == null || !UUID.matcher(seen).matches()) throw missingSnapshot();
        List<String> found=null;
        for (Turn turn:read(conversation)) {
            if (!seen.equals(turn.requestId) || !turn.tools.contains("device_list")) continue;
            List<String> page=turn.references.get("device_page");
            if (page==null || page.size()!=5 || found!=null && !found.equals(page)) throw missingSnapshot();
            found=page;
        }
        if (found==null) throw missingSnapshot();
        return found;
    }

    static void captureDevicePage(List<String> page) {
        if (RequestContextHolder.getRequestAttributes()==null) return;
        Map<String,List<String>> refs=captured();
        refs.put("device_page", refs.containsKey("device_page") ? Collections.emptyList() : page);
    }

    public static void capture(String tool, List<String> ids) {
        if (RequestContextHolder.getRequestAttributes() == null) return;
        Map<String,List<String>> refs = captured();
        boolean ambiguous = refs.containsKey(tool) || ids.size() > VlsAssistantDataTools.LIST_LIMIT ||
            ids.stream().anyMatch(StringUtils::isBlank) || new HashSet<>(ids).size() != ids.size();
        refs.put(tool, ambiguous ? Collections.emptyList() : new ArrayList<>(ids));
    }
}
