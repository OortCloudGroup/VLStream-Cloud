package com.ruoyi.vlstream.test.vlstream.cloudai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.ruoyi.common.exception.ServiceException;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

@Service
@RequiredArgsConstructor
public class CloudDevicePassages {
    private static final ZoneId BUSINESS_ZONE = ZoneId.of("Asia/Shanghai");
    private final JdbcTemplate jdbc;
    private final CloudDeviceService service;

    static ObjectNode validateLine(JsonNode line, JsonNode labels) {
        if (line == null || !line.isObject()) throw new ServiceException("请设置过线规则");
        JsonNode classId = line.path("classId");
        if (!classId.isIntegralNumber() || !classId.canConvertToInt() || !labels.has(classId.asText()))
            throw new ServiceException("计数类别不属于所选模型");
        String name = labels.path(classId.asText()).asText();
        if (name.trim().isEmpty() || name.codePointCount(0, name.length()) > 255)
            throw new ServiceException("计数类别名称须为1至255个字符");
        ObjectNode result = com.fasterxml.jackson.databind.node.JsonNodeFactory.instance.objectNode();
        result.put("classId", classId.intValue());
        for (String coordinate : Arrays.asList("ax", "ay", "bx", "by")) {
            JsonNode point = line.path(coordinate);
            double value = point.asDouble(Double.NaN);
            if (!point.isNumber() || !Double.isFinite(value) || value < 0 || value > 1)
                throw new ServiceException("计数线端点须在画面内");
            result.put(coordinate, value);
        }
        if (Math.hypot(result.path("bx").asDouble() - result.path("ax").asDouble(),
                result.path("by").asDouble() - result.path("ay").asDouble()) < 0.05)
            throw new ServiceException("计数线太短，请沿通道重新选择两端");
        for (String flag : Arrays.asList("positiveIn", "keepAlerts")) {
            if (!line.path(flag).isBoolean()) throw new ServiceException("请选择进入方向和告警模式");
            result.put(flag, line.path(flag).asBoolean());
        }
        return result;
    }

    /** A repeated GPU status batch has the same run and sequence numbers. */
    @Transactional(rollbackFor = Exception.class)
    public long ingest(Map<String, Object> run, JsonNode snapshot, JsonNode state) {
        JsonNode crossings = state.path("passages");
        JsonNode coverage = state.path("passageCoverage");
        if (crossings.isMissingNode() && coverage.isMissingNode()) return 0;
        if (!crossings.isArray() || !coverage.isArray() || crossings.size() + coverage.size() > 128)
            throw new ServiceException("通行记录批次无效");
        if (crossings.isEmpty() && coverage.isEmpty()) return 0;
        String tenant = CloudAiService.tenant();
        String scope = snapshot.path("executionScope").asText();
        if (!tenant.equals(run.get("tenant_id")) || !service.executionScope().equals(scope))
            throw new ServiceException("通行记录不属于本次运行环境");
        List<Object[]> rows = new ArrayList<>();
        Set<Long> sequences = new HashSet<>();
        for (JsonNode group : Arrays.asList(crossings, coverage)) {
            for (JsonNode row : group) {
                JsonNode seq = row.path("seq"), at = row.path("detectedAt");
                if (!seq.isIntegralNumber() || !seq.canConvertToLong() || seq.asLong() <= 0 || !sequences.add(seq.asLong())
                        || !at.isIntegralNumber() || !at.canConvertToLong()
                        || at.asLong() < ((Number) run.get("planned_start")).longValue() - 60000
                        || at.asLong() > System.currentTimeMillis() + 60000)
                    throw new ServiceException("通行记录时间或序号无效");
                JsonNode binding = CloudDeviceEvents.member(snapshot.path("rules"), "bindingId", row.path("bindingId").asText());
                JsonNode id = row.path("classId");
                if (!id.isIntegralNumber() || !id.canConvertToInt() || !binding.path("lineCrossing").has("classId")
                        || id.intValue() != binding.path("lineCrossing").path("classId").asInt() || !binding.path("labels").has(id.asText()))
                    throw new ServiceException("通行类别与运行时的配置不符");
                String kind = "OBSERVED";
                if (group == crossings) {
                    kind = row.path("direction").asText();
                    if (!("IN".equals(kind) || "OUT".equals(kind))) throw new ServiceException("通行方向无效");
                }
                JsonNode camera = CloudDeviceEvents.member(snapshot.path("cameras"), "grantId", binding.path("cameraKey").asText());
                String cameraName = camera.path("name").asText();
                if (cameraName.codePointCount(0, cameraName.length()) > 255)
                    cameraName = cameraName.substring(0, cameraName.offsetByCodePoints(0, 255));
                rows.add(new Object[]{run.get("id"), seq.asLong(), tenant, run.get("actor_id"), scope,
                    binding.path("bindingId").asText(), cameraName, binding.path("labels").path(id.asText()).asText(), kind, at.asLong()});
            }
        }
        rows.sort(Comparator.comparingLong(row -> (Long) row[1]));
        jdbc.batchUpdate("INSERT INTO vls_cloud_device_passage(run_id,sequence_no,tenant_id,actor_id,scope,"
            + "binding_id,camera_name,class_name,record_kind,detected_at) VALUES(?,?,?,?,?,?,?,?,?,?) "
            + "ON DUPLICATE KEY UPDATE sequence_no=vls_cloud_device_passage.sequence_no", rows);
        return Collections.max(sequences);
    }

    public Map<String, Object> report(String requestedDay) {
        LocalDate today = LocalDate.now(BUSINESS_ZONE);
        LocalDate day;
        try {
            day = requestedDay == null ? today : LocalDate.parse(requestedDay);
            if (day.getYear() < 1970 || day.getYear() > 9999) throw new DateTimeException("range");
        } catch (DateTimeException error) {
            throw new ServiceException("日期格式应为 yyyy-MM-dd");
        }
        String tenant = CloudAiService.tenant(), actor = CloudAiService.actor(), scope = service.executionScope();
        long start = day.atStartOfDay(BUSINESS_ZONE).toInstant().toEpochMilli();
        long end = day.plusDays(1).atStartOfDay(BUSINESS_ZONE).toInstant().toEpochMilli();
        List<Map<String, Object>> rows = jdbc.queryForList("SELECT binding_id AS bindingId, MAX(camera_name) AS cameraName,"
            + "class_name AS className,SUM(record_kind='IN') AS inCount,SUM(record_kind='OUT') AS outCount,"
            + "COUNT(DISTINCT CASE WHEN record_kind='OBSERVED' THEN detected_at DIV 60000 END) AS observedMinutes "
            + "FROM vls_cloud_device_passage WHERE tenant_id=? AND actor_id=? AND scope=? AND detected_at>=? AND detected_at<? "
            + "GROUP BY binding_id,class_name ORDER BY cameraName,binding_id,class_name", tenant, actor, scope, start, end);
        Set<List<String>> observed = new HashSet<>();
        for (Map<String, Object> row : rows) {
            row.put("observed", true);
            observed.add(Arrays.asList(String.valueOf(row.get("bindingId")), String.valueOf(row.get("className"))));
        }
        if (day.equals(today)) {
            List<Map<String, Object>> bindings = jdbc.queryForList("SELECT id,camera_json,rule_json FROM vls_cloud_device_binding "
                + "WHERE tenant_id=? AND actor_id=? AND scope=? AND JSON_CONTAINS_PATH(rule_json,'one','$.lineCrossing') "
                + "ORDER BY id", tenant, actor, scope);
            for (Map<String, Object> binding : bindings) {
                JsonNode rule = service.read(String.valueOf(binding.get("rule_json")));
                String name = rule.path("labels").path(rule.path("lineCrossing").path("classId").asText()).asText();
                String id = String.valueOf(binding.get("id"));
                if (observed.contains(Arrays.asList(id, name))) continue;
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("bindingId", id);
                row.put("cameraName", service.read(String.valueOf(binding.get("camera_json"))).path("name").asText());
                row.put("className", name);
                row.put("observed", false);
                row.put("observedMinutes", 0);
                row.put("inCount", null);
                row.put("outCount", null);
                rows.add(row);
            }
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("day", day.toString());
        result.put("records", rows);
        return result;
    }
}
