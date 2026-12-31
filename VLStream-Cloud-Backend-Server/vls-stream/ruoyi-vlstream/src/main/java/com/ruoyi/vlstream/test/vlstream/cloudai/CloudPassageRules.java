package com.ruoyi.vlstream.test.vlstream.cloudai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.ruoyi.common.exception.ServiceException;

import java.awt.geom.Line2D;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/** Canonical rules stored on a binding and frozen into each detection run. */
final class CloudPassageRules {
    private static final Pattern ZONE_ID = Pattern.compile("[0-9a-fA-F]{8}(?:-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}");
    private static final double MIN_AREA = 0.0001;

    private CloudPassageRules() {}

    // Original runs stored one geometry at the root, always owned by member zero.
    static JsonNode geometry(JsonNode binding, int member) {
        if (member == 0 && binding.hasNonNull("lineCrossing")) return binding.path("lineCrossing");
        return binding.path("steps").path(0).path("models").path(member).path("lineCrossing");
    }

    static boolean tracked(JsonNode binding) {
        if (binding.hasNonNull("lineCrossing")) return true;
        for (JsonNode model : binding.path("steps").path(0).path("models"))
            if (model.hasNonNull("lineCrossing")) return true;
        return false;
    }

    static ObjectNode validate(JsonNode rule, JsonNode labels) {
        if (rule == null || !rule.isObject()) throw new ServiceException("请设置通行规则");
        if (!rule.path("keepAlerts").isBoolean()) throw new ServiceException("请选择是否保留原检测告警");
        ObjectNode result = JsonNodeFactory.instance.objectNode();
        result.put("classId", classId(rule, labels));
        result.put("keepAlerts", rule.path("keepAlerts").booleanValue());
        JsonNode zones = rule.path("zones");
        if (!zones.isMissingNode()) {
            if (!zones.isArray() || zones.size() > 8) throw new ServiceException("每路算法最多设置 8 个区域");
            if (!zones.isEmpty()) validateZones(zones, result.putArray("zones"), labels);
        }

        if (!rule.has("ax") && !rule.has("ay") && !rule.has("bx") && !rule.has("by")) {
            if (!result.has("zones")) throw new ServiceException("请至少绘制一条计数线或一个区域");
            if (zones.get(0).path("classId").intValue() != result.path("classId").intValue())
                throw new ServiceException("仅设置区域时，默认类别应与首个区域一致");
            return result;
        }
        for (String key : Arrays.asList("ax", "ay", "bx", "by"))
            result.put(key, coordinate(rule.path(key)));
        if (Math.hypot(result.path("bx").asDouble() - result.path("ax").asDouble(),
                result.path("by").asDouble() - result.path("ay").asDouble()) < 0.05)
            throw new ServiceException("计数线太短，请沿通道重新选择两端");
        if (!rule.path("positiveIn").isBoolean()) throw new ServiceException("请选择进入方向");
        result.put("positiveIn", rule.path("positiveIn").booleanValue());
        return result;
    }

    private static int classId(JsonNode target, JsonNode labels) {
        JsonNode id = target.path("classId");
        if (!id.isIntegralNumber() || !id.canConvertToInt() || !labels.hasNonNull(id.asText()))
            throw new ServiceException("计数类别不属于所选模型");
        String name = labels.path(id.asText()).asText();
        if (name.trim().isEmpty() || name.codePointCount(0, name.length()) > 255)
            throw new ServiceException("计数类别名称须为1至255个字符");
        return id.intValue();
    }

    private static double coordinate(JsonNode point) {
        double value = point.asDouble(Double.NaN);
        if (!point.isNumber() || !Double.isFinite(value) || value < 0 || value > 1)
            throw new ServiceException("计数线和区域的端点须在画面内");
        return value;
    }

    private static void validateZones(JsonNode zones, ArrayNode output, JsonNode labels) {
        Set<String> ids = new HashSet<>(), names = new HashSet<>();
        for (JsonNode zone : zones) {
            String id = zone.path("id").asText();
            String name = zone.path("name").asText("").trim();
            if (!ZONE_ID.matcher(id).matches() || !ids.add(id.toLowerCase(Locale.ROOT)))
                throw new ServiceException("区域标识无效或重复");
            if (!zone.path("name").isTextual() || name.isEmpty() || name.codePointCount(0, name.length()) > 32
                    || name.codePoints().anyMatch(Character::isISOControl) || !names.add(name.toLowerCase(Locale.ROOT)))
                throw new ServiceException("区域名称须为 1 至 32 个字符，且不能重复");
            JsonNode inertia = zone.path("inertia"), dwell = zone.path("loiteringTime");
            if (!inertia.isIntegralNumber() || !inertia.canConvertToInt() || inertia.intValue() < 1 || inertia.intValue() > 10)
                throw new ServiceException("区域确认帧数须为 1 至 10 的整数");
            if (!dwell.isIntegralNumber() || !dwell.canConvertToInt() || dwell.intValue() < 0 || dwell.intValue() > 600)
                throw new ServiceException("区域停留时间须为 0 至 600 秒的整数");
            if (!zone.path("alerts").isBoolean()) throw new ServiceException("请选择是否启用区域告警");
            ObjectNode target = output.addObject().put("id", id).put("name", name).put("classId", classId(zone, labels))
                .put("inertia", inertia.intValue()).put("loiteringTime", dwell.intValue()).put("alerts", zone.path("alerts").booleanValue());
            CloudCampusRules.validate(zone, target, labels);
            validatePolygon(zone.path("points"), target.putArray("points"));
        }
    }

    private static void validatePolygon(JsonNode points, ArrayNode output) {
        if (!points.isArray() || points.size() < 3 || points.size() > 32)
            throw new ServiceException("每个区域须有 3 至 32 个顶点");
        List<Line2D.Double> edges = new ArrayList<>();
        JsonNode last = points.get(points.size() - 1);
        double previousX = coordinate(last.path("x")), previousY = coordinate(last.path("y"));
        double twiceArea = 0;
        for (JsonNode point : points) {
            double x = coordinate(point.path("x")), y = coordinate(point.path("y"));
            if (previousX == x && previousY == y) throw new ServiceException("区域顶点不能重合");
            edges.add(new Line2D.Double(previousX, previousY, x, y));
            twiceArea += previousX * y - previousY * x;
            output.addObject().put("x", x).put("y", y);
            previousX = x;
            previousY = y;
        }
        for (int i = 0; i < edges.size(); i++) {
            Line2D.Double edge = edges.get(i);
            Line2D.Double next = edges.get((i + 1) % edges.size());
            if (edge.ptSegDistSq(next.x2, next.y2) == 0 || next.ptSegDistSq(edge.x1, edge.y1) == 0)
                throw new ServiceException("区域边界不能折返重叠");
            // Adjacent edges (including the closing edge) share a vertex by design.
            for (int j = i + 2; j < edges.size(); j++) {
                if (i == 0 && j == edges.size() - 1) continue;
                if (edge.intersectsLine(edges.get(j))) throw new ServiceException("区域边界不能自相交");
            }
        }
        if (Math.abs(twiceArea) < 2 * MIN_AREA) throw new ServiceException("区域面积过小，请重新绘制");
    }

    /** Resolve the zone from the run, never from the latest mutable camera settings. */
    static JsonNode zone(JsonNode rule, JsonNode record) {
        JsonNode id = record.path("zoneId");
        if (!id.isTextual()) throw new ServiceException("区域标识无效");
        for (JsonNode zone : rule.path("zones")) {
            if (zone.path("id").equals(id)) return zone;
        }
        throw new ServiceException("该区域不属于本次运行的通行规则");
    }
}
