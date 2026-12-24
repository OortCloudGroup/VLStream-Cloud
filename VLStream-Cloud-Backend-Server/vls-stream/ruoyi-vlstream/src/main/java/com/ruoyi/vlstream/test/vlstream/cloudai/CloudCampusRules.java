package com.ruoyi.vlstream.test.vlstream.cloudai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.ruoyi.common.exception.ServiceException;

import java.util.Arrays;
import java.util.List;

/** A template is a rule on an existing, authorized detection binding, never a source of model files. */
enum CloudCampusRules {
    FIGHT("学生打架检测", "疑似肢体冲突", "entry", 1, "violence", "Violence", "fight", "打架"),
    BULLYING("校园霸凌预警", "疑似欺凌待复核", "entry", 2, "violence", "Violence", "fight", "打架"),
    CLIMB("攀爬围栏检测", "围栏上攀待复核", "climb", 1),
    ROOF("天台闯入", "天台闯入", "entry", 0),
    CROWD("异常聚集", "人员聚集", "crowd", 5),
    FALL("人员摔倒", "疑似倒地", "entry", 1, "Fallen", "fallen", "fall", "摔倒", "倒地"),
    SMOKING("吸烟检测", "疑似吸烟", "entry", 1, "Cigarette", "Vape", "cigarette", "smoking", "吸烟"),
    VEHICLE("车辆检索", "车辆通行", "entry", 0, "car", "bus", "truck", "motorcycle", "汽车", "车辆"),
    TRACK("车辆轨迹", "车辆轨迹", "track", 2, "car", "bus", "truck", "motorcycle", "vehicle", "车辆"),
    PARKING("车辆违停", "疑似车辆违停", "stationary", 60, "car", "bus", "truck", "motorcycle", "汽车", "车辆"),
    OBSTRUCTION("通道堵塞", "疑似通道堵塞", "stationary", 30, "car", "bus", "truck", "motorcycle",
        "backpack", "suitcase", "chair", "bicycle", "vehicle", "Box", "Waste container", "Cart", "障碍物", "车辆"),
    EBIKE("两轮电动车监测", "疑似电动车", "entry", 0, "vehicle", "ebike", "e-bike", "电动车"),
    EBIKE_PARKING("电动车违停", "疑似电动车违停", "stationary", 30, "vehicle", "ebike", "e-bike", "电动车"),
    GARAGE("学生进入车库", "车库行人身份待核实", "entry", 0),
    FIRE("烟火检测", "疑似烟火", "entry", 0, "fire", "smoke", "火焰", "烟雾"),
    KITCHEN_SMOKE("厨房抽烟", "后厨疑似吸烟", "entry", 1, "Cigarette", "Vape", "cigarette", "smoking", "吸烟"),
    HAT("未戴厨师帽", "后厨头部防护待复核", "entry", 2, "Bare Hair", "no_hat", "未戴厨师帽"),
    UNIFORM("未穿厨师服", "厨师服待复核", "entry", 2, "no_uniform", "no_chef_uniform", "未穿厨师服"),
    HANDS("未戴手套", "后厨裸手待复核", "entry", 1, "Bare Hand", "no_gloves", "未戴手套"),
    ACCESS("非授权进入", "进入权限待核实", "entry", 0),
    HOURS("非允许时段进入", "禁入时段有人", "hours", 1),
    RODENT("鼠患检测", "疑似鼠患", "entry", 0, "Mouse", "rodent", "rat", "老鼠"),
    PHONE("玩手机检测", "手机使用待复核", "entry", 3, "cell phone", "Mobile phone", "phone", "手机"),
    PERIMETER("周界入侵", "周界入侵", "entry", 0),
    SIGN("校区标识牌破坏", "标识牌变化待复核", "change", 10),
    LAWN("草坪踩踏", "草坪踩踏待复核", "entry", 2),
    PROPERTY("公共物品破坏", "公共设施变化待复核", "change", 10),
    ABSENCE("人员离岗", "值班区域无人", "absence", 60),
    SLEEP("睡岗检测", "疑似睡岗", "entry", 10, "sleeping", "睡岗"),
    LOITER("人员徘徊", "人员持续停留", "entry", 30);

    private final String title;
    final String event;
    final String mode;
    private final int seconds;
    private final List<String> targets;

    CloudCampusRules(String title, String event, String mode, int seconds, String... targets) {
        this.title = title;
        this.event = event;
        this.mode = mode;
        this.seconds = seconds;
        this.targets = targets.length == 0 ? Arrays.asList("person", "Person", "行人", "人员", "人") : Arrays.asList(targets);
    }

    static ArrayNode choices(JsonNode labels) {
        ArrayNode choices = JsonNodeFactory.instance.arrayNode();
        for (CloudCampusRules template : values()) {
            ArrayNode classes = JsonNodeFactory.instance.arrayNode();
            for (int id = 0; id < labels.size(); id++) {
                if (template.targets.contains(labels.path(String.valueOf(id)).asText())) classes.add(id);
            }
            if (!classes.isEmpty()) {
                choices.addObject().put("code", template.name()).put("name", template.title)
                    .put("mode", template.mode).put("seconds", template.seconds).put("event", template.event)
                    .set("classIds", classes);
            }
        }
        return choices;
    }

    static void validate(JsonNode zone, ObjectNode target, JsonNode labels) {
        if (!zone.has("campus")) return;
        CloudCampusRules template;
        try {
            template = valueOf(zone.path("campus").asText());
        } catch (IllegalArgumentException invalid) {
            throw new ServiceException("未知的校园场景规则");
        }
        String label = labels.path(target.path("classId").asText()).asText();
        if (!template.targets.contains(label)) throw new ServiceException("所选模型类别不适用于该校园规则");
        if (!"entry".equals(template.mode) && target.path("loiteringTime").asInt() < 1)
            throw new ServiceException("该校园规则至少需要持续 1 秒");
        target.put("campus", template.name()).put("campusMode", template.mode);
        if (template == CROWD) {
            JsonNode minimum = zone.path("minPeople");
            if (!minimum.isIntegralNumber() || !minimum.canConvertToInt() || minimum.asInt() < 2 || minimum.asInt() > 300)
                throw new ServiceException("聚集人数须为 2 至 300 的整数");
            target.put("minPeople", minimum.asInt());
        }
        if (template == HOURS) {
            for (String key : Arrays.asList("startTime", "endTime")) {
                String time = zone.path(key).asText();
                if (!time.matches("(?:[01][0-9]|2[0-3]):[0-5][0-9]"))
                    throw new ServiceException("请按北京时间设置禁入时段");
                target.put(key, time);
            }
            if (target.path("startTime").equals(target.path("endTime")))
                throw new ServiceException("禁入时段的开始时间和结束时间不能相同");
        }
    }
}
