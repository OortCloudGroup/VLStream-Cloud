package com.ruoyi.vlstream.test.vlstream.service;

import com.ruoyi.vlstream.test.vlstream.data.AnnotationTaskType;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Only a complete, affirmative command can authorize an immediate write. */
final class AssistantOperationCommand {
    private static final String KIND = "(算法分类|数据集(?:项目)?+)";
    private static final String VALUE = "(「[^」\\r\\n]{1,100}」|“[^”\\r\\n]{1,100}”|\"[^\"\\r\\n]{1,100}\"|[\\p{L}0-9_#.-]{1,100})";
    private static final String PREFIX = "^(?:请(?:帮我)?|帮我|麻烦(?:帮我)?)?\\s*";
    private static final String BEFORE_NAME = "(?:\\s+|[，,]?\\s*(?:名为|名叫|名称为|名称叫|名字叫|叫|命名为)\\s*|(?=[「“\"]))";
    private static final Pattern CREATE = pattern("(?:新建|新增|创建|添加)(?:一?个)?\\s*" + KIND + BEFORE_NAME + VALUE);
    private static final Pattern TYPED_DATASET = pattern("(?:新建|新增|创建|添加)(?:一?个)?\\s*(图像分类|物体检测|目标检测|实例分割|语义分割|语音识别|语音合成|声音分类|声纹识别|语音唤醒|语音翻译)数据集" + BEFORE_NAME + VALUE);
    private static final Pattern CHILD = pattern("在(?:算法分类|父分类)\\s*" + VALUE
        + "\\s*(?:下面|下)(?:新建|新增|创建|添加)(?:一个)?子分类" + BEFORE_NAME + VALUE);
    private static final Pattern RENAME = pattern("(?:把|将)?\\s*" + KIND + "\\s*" + VALUE + "\\s*(?:的名称)?(?:重命名为|改名为|改为|改成|改名叫)\\s*" + VALUE);
    private static final Pattern ORDINAL_RENAME = pattern("(?:把|将)?(?:刚才|之前)?(?:的)?(第[0-9一二两三四五六七八九十]+个)" + KIND + "(?:重命名为|改名为|改为|改成)\\s*" + VALUE);
    private static final Pattern DELETE = pattern("(?:删除|移除)\\s*" + KIND + "\\s*" + VALUE);
    private static final Pattern ORDINAL_DELETE = pattern("(?:删除|移除)(?:刚才|之前)?(?:的)?(第[0-9一二两三四五六七八九十]+个)" + KIND);
    private static final Pattern ORDINAL = Pattern.compile("第([0-9]+|[一二两三四五六七八九十]+)个");
    private static final Pattern AMBIGUOUS = Pattern.compile("如果|假如|暂不|不要|别执行|同时|然后|之后|并且|并删除|并改|再(?:创建|删除|改)|是否|能否|可以吗|好吗|了吗|所有|全部|每个");

    final String resource;
    final String operation;
    final String target;
    final String name;
    final int ordinal;
    final AnnotationTaskType annotationType;

    private AssistantOperationCommand(String kind, String verb, String target, String name) {
        this(kind,verb,target,name,null);
    }

    private AssistantOperationCommand(String kind, String verb, String target, String name, AnnotationTaskType annotationType) {
        this.annotationType = annotationType;
        this.resource = kind.startsWith("数据集") ? "dataset" : "category";
        this.operation = resource + "_" + verb;
        Matcher reference = ORDINAL.matcher(target == null ? "" : target);
        this.ordinal = reference.matches() ? ordinal(reference.group(1)) : 0;
        this.target = clean(target);
        this.name = clean(name);
    }

    private static Pattern pattern(String body) { return Pattern.compile(PREFIX + body + "[。！!]?\\s*$"); }

    static AssistantOperationCommand parse(String question) {
        String text = question.trim();
        if (AMBIGUOUS.matcher(text).find() || text.matches(".*(?:吗|么|呢|[?？])$")) return null;
        Matcher m = TYPED_DATASET.matcher(text);
        if (m.matches()) {
            String label = "目标检测".equals(m.group(1)) ? "物体检测" : m.group(1);
            for (AnnotationTaskType type : AnnotationTaskType.values()) {
                if (type.getLabel().equals(label)) return new AssistantOperationCommand("数据集", "create", null, m.group(2), type);
            }
        }
        m = CHILD.matcher(text);
        if (m.matches()) return new AssistantOperationCommand("算法分类", "create_child", m.group(1), m.group(2));
        m = CREATE.matcher(text);
        if (m.matches()) return new AssistantOperationCommand(m.group(1), "create", null, m.group(2));
        m = RENAME.matcher(text);
        if (m.matches()) return new AssistantOperationCommand(m.group(1), "rename", m.group(2), m.group(3));
        m = ORDINAL_RENAME.matcher(text);
        if (m.matches()) return new AssistantOperationCommand(m.group(2), "rename", m.group(1), m.group(3));
        m = DELETE.matcher(text);
        if (m.matches()) return new AssistantOperationCommand(m.group(1), "delete", m.group(2), null);
        m = ORDINAL_DELETE.matcher(text);
        return m.matches() ? new AssistantOperationCommand(m.group(2), "delete", m.group(1), null) : null;
    }

    private static String clean(String value) {
        return value != null && "「“\"".indexOf(value.charAt(0)) >= 0 ? value.substring(1, value.length() - 1) : value;
    }

    static int ordinal(String value) {
        if (value.matches("[0-9]+")) {
            int number = value.length() > 2 ? 0 : Integer.parseInt(value);
            return number > 0 ? number : -1;
        }
        String digits = "零一二三四五六七八九";
        value = value.replace('两', '二');
        int ten = value.indexOf('十');
        if (ten < 0) return value.length() == 1 ? digits.indexOf(value) : -1;
        if (ten > 1 || value.length() > ten + 2 || value.lastIndexOf('十') != ten) return -1;
        return (ten == 0 ? 1 : digits.indexOf(value.charAt(0))) * 10
            + (value.length() == ten + 1 ? 0 : digits.indexOf(value.charAt(ten + 1)));
    }
}
