package com.ruoyi.vlstream.test.vlstream.compute;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.vlstream.test.vlstream.cloudai.CloudAiService;
import com.ruoyi.vlstream.test.vlstream.cloudai.CloudDeviceService;
import com.ruoyi.vlstream.test.vlstream.service.ModelArtifactObjectStore;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import org.apache.commons.lang3.StringUtils;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.io.IOException;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.format.ResolverStyle;
import java.util.*;
import java.util.stream.Collectors;

/**
 * Read-only workload projection. One training task or one camera flow per row.
 * An execution retry, a GPU subprocess or a frame never creates another task here.
 * Cross-environment visibility does not confer execution or training rights.
 */
@Service
@RequiredArgsConstructor
public class ComputeTaskOverview {
    private final JdbcTemplate jdbc;
    private final ConfiguredComputeRegistry registry;
    private final ComputePublicTaskAccess access;
    private final CloudDeviceService devices;
    private final ObjectMapper json;
    private final ComputeTaskDirectory directory;
    private final PlatformTransactionManager transactions;

    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm:ss")
        .withResolverStyle(ResolverStyle.STRICT);
    private static final Set<String> STATES = new HashSet<>(Arrays.asList("PENDING","QUEUED","PREPARING","RUNNING",
        "AWAITING_EVENT","DEGRADED","UNKNOWN","ARCHIVING","STOPPING","COMPLETED","FAILED","CANCELLED","STOPPED","DISABLED","SKIPPED"));

    @Data public static class Filter {
        private String serverId, kind, state, name, start, end;
        private int current = 1, size = 20;

        void check() {
            if (current < 1 || current > 100000 || size < 1 || size > 100) throw new ServiceException("分页参数无效");
            if (StringUtils.isNotBlank(serverId) && !serverId.matches("(?:gpu|legacy):-?[0-9]{1,19}|market:[0-9a-f]{64}"))
                throw new ServiceException("服务器标识无效");
            if (StringUtils.isNotBlank(kind) && !"TRAINING".equals(kind) && !"INFERENCE".equals(kind))
                throw new ServiceException("任务类型无效");
            if (StringUtils.isNotBlank(state) && !STATES.contains(state)) throw new ServiceException("任务状态无效");
            if (StringUtils.length(name) > 100) throw new ServiceException("任务搜索词过长");
            name = StringUtils.trimToEmpty(name);
            try {
                if (StringUtils.isNotBlank(start)) LocalDateTime.parse(start, DATE);
                if (StringUtils.isNotBlank(end)) LocalDateTime.parse(end, DATE);
                if (StringUtils.isNotBlank(start) && StringUtils.isNotBlank(end) && start.compareTo(end) > 0)
                    throw new ServiceException("结束时间不能早于开始时间");
            } catch (DateTimeParseException invalid) { throw new ServiceException("时间格式无效"); }
        }

        boolean matches(Row row) {
            return (StringUtils.isBlank(kind) || kind.equals(row.kind))
                && (StringUtils.isBlank(state) || state.equals(row.executionState))
                && (StringUtils.isBlank(name) || StringUtils.containsIgnoreCase(row.taskName, name)
                    || StringUtils.containsIgnoreCase(row.cameraName, name) || StringUtils.containsIgnoreCase(row.modelName, name))
                && (StringUtils.isBlank(start) || row.createTime.compareTo(start) >= 0)
                && (StringUtils.isBlank(end) || !row.createTime.isEmpty() && row.createTime.compareTo(end) <= 0);
        }
    }

    @Data public static class Row {
        private String id, kind, taskName, cameraName, modelName, executionState, createTime;
        private String environment, source;
        private Integer progress;
        private boolean canOpen, remote;
    }

    @Data public static class Server {
        private String serverId, serverName;
        private int total, training, inference, running, queued;
        void count(Row row) {
            total++;
            if ("TRAINING".equals(row.kind)) training++; else inference++;
            if ("RUNNING".equals(row.executionState) || "DEGRADED".equals(row.executionState)) running++;
            if ("QUEUED".equals(row.executionState)) queued++;
        }
    }

    @Data public static class Page {
        private List<Server> servers;
        private List<Row> records = Collections.emptyList();
        private Server counts = new Server();
        private String serverId;
        private int total, current, size;
        private boolean canTrain, canConfigure;
    }

    static final class Workload {
        private final String mode, environment;
        private final Map<String,Server> servers = new LinkedHashMap<>();
        private final Map<String,Map<String,Row>> tasks = new LinkedHashMap<>();
        private final Map<String,String> displayAliases = new HashMap<>();

        Workload(String scope) {
            environment = StringUtils.substringBefore(scope, ":");
            mode = StringUtils.substringAfter(scope, ":");
        }

        Server register(String id, String name) {
            return servers.computeIfAbsent(id, key -> {
                Server item = new Server();
                item.serverId = key;
                item.serverName = StringUtils.defaultIfBlank(name, "GPU " + StringUtils.substringAfter(key, ":"));
                return item;
            });
        }

        void includePublicOffers(List<ComputeMarketService.Resource> offers) {
            if (offers.isEmpty()) return;
            // WorkUp's public-N is a page position, never a node ID. Suppress a redundant
            // empty card only for an unambiguous published name and configured GPU.
            // Never combine two assignments or attach a public card to a private/legacy ID.
            Map<String, List<Server>> configured = servers.values().stream()
                .filter(s -> s.serverId.startsWith("gpu:-"))
                .collect(Collectors.groupingBy(Server::getServerName));
            Map<String, Long> counts = offers.stream().filter(o -> StringUtils.isNotBlank(o.getName()))
                .collect(Collectors.groupingBy(ComputeMarketService.Resource::getName, Collectors.counting()));
            Map<String, Integer> occurrences = new HashMap<>();
            for (ComputeMarketService.Resource offer : offers) {
                String name = offer.getName();
                if (StringUtils.isBlank(name)) continue;
                String signature = String.join("\n", name, offer.getGpuModel(), offer.getBillingType(), offer.getSchedulingMode());
                int ordinal = occurrences.merge(signature, 1, Integer::sum);
                String key = "market:" + ModelArtifactObjectStore.hash(signature + "\n" + ordinal);
                List<Server> matches = configured.getOrDefault(name, Collections.emptyList());
                if (counts.get(name) == 1 && matches.size() == 1) {
                    // Preserve the selected card if its first assignment arrived between polls.
                    displayAliases.put(key, matches.get(0).serverId);
                } else {
                    register(key, name);
                }
            }
        }

        void add(String id, String name, Row row, String origin) {
            if (StringUtils.isBlank(id) || StringUtils.isBlank(row.id)) return;
            String env = StringUtils.trimToEmpty(origin);
            if (env.contains(":")) {
                if (!mode.equals(StringUtils.substringAfter(env, ":"))) return;
                env = StringUtils.substringBefore(env, ":");
            }
            row.environment = env.matches("[a-zA-Z0-9_-]{1,64}") ? env : "";
            row.remote = !environment.equals(row.environment);
            if (row.remote) row.canOpen = false;
            if (tasks.computeIfAbsent(id, key -> new LinkedHashMap<>()).putIfAbsent(row.id, row) != null) return;
            register(id, name).count(row);
        }

        Page page(Filter f, boolean train, boolean configure) {
            Page page = new Page();
            page.canTrain = train;
            page.canConfigure = configure;
            page.servers = new ArrayList<>(servers.values());
            page.servers.sort(Comparator.comparingInt(Server::getRunning).reversed()
                .thenComparing(Comparator.comparingInt(Server::getTotal).reversed())
                .thenComparing(Server::getServerName).thenComparing(Server::getServerId));
            page.current = 1;
            page.size = f.size;
            if (servers.isEmpty()) return page;
            String selected = StringUtils.defaultIfBlank(f.serverId, page.servers.get(0).serverId);
            selected = displayAliases.getOrDefault(selected, selected);
            if (!servers.containsKey(selected)) return page;
            page.serverId = selected;
            page.counts = servers.get(selected);
            List<Row> rows = tasks.getOrDefault(selected, Collections.emptyMap()).values().stream().filter(f::matches).sorted(
                Comparator.comparing(Row::getCreateTime).reversed().thenComparing(Row::getId)).collect(Collectors.toList());
            page.total = rows.size();
            page.current = Math.min(f.current, Math.max(1, (page.total + f.size - 1) / f.size));
            int offset = (page.current - 1) * f.size;
            page.records = new ArrayList<>(rows.subList(offset, Math.min(page.total, offset + f.size)));
            return page;
        }
    }

    public Page page(Filter filter, boolean canTrain, boolean canConfigure, boolean canReview, boolean canSchedule) {
        filter.check();
        String tenant = CloudAiService.tenant(), actor = CloudAiService.actor();
        Workload workload = new Workload(devices.executionScope());
        // Fetch the display-only remote catalog before opening a database transaction.
        List<ComputeMarketService.Resource> offers = directory.publicOffers();
        TransactionTemplate snapshot = new TransactionTemplate(transactions);
        snapshot.setReadOnly(true);
        snapshot.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
        snapshot.executeWithoutResult(status -> {
            directory.local(tenant, !offers.isEmpty()).forEach((id, name) -> workload.register(server(id), name));
            training(workload, tenant, actor, canTrain);
            cameras(workload, tenant, actor, canConfigure);
            review(workload, tenant, canReview);
            schedules(workload, tenant, actor, canSchedule);
        });
        workload.includePublicOffers(offers);
        return workload.page(filter, canTrain, canConfigure);
    }

    private String server(long node) {
        return node == 0 ? null : "gpu:" + registry.canonicalId(node);
    }

    private static String field(String column, String key) {
        return "NULLIF(JSON_UNQUOTE(JSON_EXTRACT(IF(JSON_VALID(" + column + ")," + column + ",'{}'),'$." + key + "')),'null')";
    }

    private static String date(ResultSet rs) throws SQLException {
        Timestamp value = rs.getTimestamp("created");
        return value == null ? "" : DATE.format(value.toLocalDateTime());
    }

    private void training(Workload result, String tenant, String actor, boolean allowed) {
        // The current job pointer wins. Historic fallback is only for runs predating that pointer.
        List<Object> params = new ArrayList<>();
        params.add(actor);
        String owner = ComputePublicTaskAccess.jdbcPredicate("t.id", params, access.viewer(), access.sharedViewer(), tenant);
        params.add(tenant);
        String sql = "SELECT t.id,t.task_name,t.create_time created,t.progress,j.node_id,j.job_state,"
            + "COALESCE(" + field("t.config_params", "computeNodeName") + ",n.name) server_name,"
            + "COALESCE(" + field("j.options_json", "executionScope") + ","
            + field("j.options_json", "configuredResource.executionEnvironment") + ","
            + field("j.options_json", "sharedQueue.environment") + ") origin,"
            + "(BINARY t.create_user=BINARY ? AND " + owner + ") owned"
            + " FROM vls_algorithm_training t JOIN vls_cloud_training_job j ON j.training_id=t.id"
            + " AND BINARY j.tenant_id=BINARY t.tenant_id AND BINARY j.id=COALESCE(BINARY " + field("t.config_params", "cloudJobId")
            + ",(SELECT BINARY j2.id FROM vls_cloud_training_job j2 WHERE j2.training_id=t.id AND BINARY j2.tenant_id=BINARY t.tenant_id"
            + " ORDER BY j2.create_time DESC,j2.id DESC LIMIT 1))"
            + " LEFT JOIN vls_compute_node n ON n.id=j.node_id AND BINARY n.tenant_id=BINARY t.tenant_id"
            + " WHERE BINARY t.tenant_id=BINARY ? AND t.is_deleted=0 AND j.node_id IS NOT NULL ORDER BY t.create_time DESC";
        jdbc.query(sql, (RowCallbackHandler)rs -> {
            Row row = new Row();
            row.id = "training:" + rs.getString("id");
            row.kind = "TRAINING";
            row.source = "TRAINING";
            row.taskName = rs.getString("task_name");
            row.progress = rs.getObject("progress") == null ? null : rs.getInt("progress");
            row.createTime = date(rs);
            row.canOpen = allowed && rs.getBoolean("owned");
            row.executionState = normalize(rs.getString("job_state"));
            result.add(server(rs.getLong("node_id")), rs.getString("server_name"), row, rs.getString("origin"));
        }, params.toArray());
        // The old scheduler stores assignments in container records, not cloud jobs.
        jdbc.query("SELECT t.id,t.task_name,t.create_time created,t.progress,t.train_status,c.server_id,s.server_name,"
            + "c.instance_status FROM vls_algorithm_training t JOIN vls_container_instance c ON c.training_task_id=t.id"
            + " AND BINARY c.tenant_id=BINARY t.tenant_id AND c.id=(SELECT MAX(c2.id) FROM vls_container_instance c2"
            + " WHERE c2.training_task_id=t.id AND BINARY c2.tenant_id=BINARY t.tenant_id AND c2.instance_type='training' AND c2.is_deleted=0)"
            + " LEFT JOIN vls_remote_servers s ON s.id=c.server_id WHERE BINARY t.tenant_id=BINARY ? AND t.is_deleted=0"
            + " AND c.server_id IS NOT NULL AND c.server_id<>0 AND c.gpu_index IS NOT NULL"
            + " AND NOT EXISTS (SELECT 1 FROM vls_cloud_training_job j WHERE j.training_id=t.id AND BINARY j.tenant_id=BINARY t.tenant_id)",
            (RowCallbackHandler)rs -> {
                Row row = new Row();
                row.kind = row.source = "TRAINING";
                row.id = "training:" + rs.getString("id");
                row.taskName = rs.getString("task_name");
                row.progress = rs.getObject("progress") == null ? null : rs.getInt("progress");
                row.createTime = date(rs);
                row.executionState = normalize(rs.getString("train_status"));
                if ("PENDING".equals(row.executionState)) row.executionState = normalize(rs.getString("instance_status"));
                result.add("legacy:" + rs.getString("server_id"), rs.getString("server_name"), row, null);
            }, tenant);
    }

    private void cameras(Workload result, String tenant, String actor, boolean allowed) {
        jdbc.query("SELECT b.id,b.scope,b.actor_id,b.enabled,b.create_time created,g.node_id,g.revision,"
            + field("g.resource_json", "nodeName") + " server_name," + field("b.camera_json", "name") + " camera,"
            + field("b.rule_json", "name") + " title," + field("b.rule_json", "steps[*].modelName") + " models,"
            + "r.state,r.cancel_requested," + field("r.snapshot_json", "sceneRevision") + " run_revision,"
            + "JSON_CONTAINS(" + field("r.snapshot_json","rules[*].bindingId") + ", JSON_QUOTE(b.id)) included"
            + " FROM vls_cloud_device_binding b JOIN vls_cloud_device_group g ON g.id=b.group_id AND g.scope=b.scope"
            + " AND BINARY g.tenant_id=BINARY b.tenant_id AND g.actor_id=b.actor_id"
            + " LEFT JOIN vls_cloud_device_run r ON r.id=g.run_id AND r.scene_id=g.id AND BINARY r.tenant_id=BINARY g.tenant_id"
            + " WHERE BINARY b.tenant_id=BINARY ? AND b.deleted_at=0 AND b.scope LIKE ?",
            (RowCallbackHandler)rs -> {
                Row row = new Row();
                row.id = "camera:" + rs.getString("id");
                row.source = "CAMERA";
                row.kind = "INFERENCE";
                row.cameraName = rs.getString("camera");
                row.taskName = StringUtils.defaultIfBlank(rs.getString("title"), "持续检测");
                row.modelName = StringUtils.defaultIfEmpty(names(rs.getString("models")), row.taskName);
                row.createTime = date(rs);
                row.canOpen = allowed && ("multi".equals(result.mode) || actor.equals(rs.getString("actor_id")));
                row.executionState = inferenceState(rs.getBoolean("enabled"), rs.getBoolean("included"),
                    rs.getBoolean("cancel_requested"), rs.getInt("revision") == rs.getInt("run_revision"), rs.getString("state"));
                result.add(server(rs.getLong("node_id")), rs.getString("server_name"), row, rs.getString("scope"));
            }, tenant, "%:" + result.mode);
    }

    private void review(Workload result, String tenant, boolean allowed) {
        String gpu = field("f.flow_json", "gpu.nodeId");
        // Several device events may be in flight. Only use a live GPU run of this exact
        // version to classify the configured flow. Event count is not GPU task count.
        String active = "(SELECT IF(r.cancel_requested, 'STOPPING',r.state)"
            + " FROM vls_device_review_execution e JOIN vls_llm_review_task t ON t.id=e.task_id"
            + " AND BINARY t.tenant_id=BINARY e.tenant_id JOIN vls_cloud_device_run r ON BINARY r.id=BINARY e.small_run_id"
            + " AND BINARY r.tenant_id=BINARY e.tenant_id WHERE BINARY e.tenant_id=BINARY f.tenant_id"
            + " AND BINARY e.execution_scope=BINARY " + field("f.flow_json", "executionScope")
            + " AND e.phase<>'DONE' AND BINARY CONCAT('DEVICE:',t.device_id)=BINARY f.scope_key"
            + " AND BINARY e.flow_json=BINARY f.flow_json AND r.node_id=CAST(" + gpu + " AS SIGNED)"
            + " AND r.state NOT IN ('FAILED','COMPLETED','SKIPPED','CANCELLED')"
            + " ORDER BY (r.state IN ('RUNNING','DEGRADED')) DESC, (r.state='PREPARING') DESC, e.task_id DESC LIMIT 1)";
        jdbc.query("SELECT f.scope_key,f.model_id,a.model_name,a.selected,s.device_mode," + gpu + " node_id,"
            + field("f.flow_json","gpu.nodeName") + " server_name," + field("f.flow_json","steps[*].modelName") + " models,"
            + field("f.flow_json","executionScope") + " origin," + field("f.flow_json","configuredAt") + " created_ms"
            + "," + active + " active_state FROM vls_device_review_flow f JOIN vls_llm_review_scope s ON BINARY s.tenant_id=BINARY f.tenant_id"
            + " AND BINARY s.scope_key=BINARY f.scope_key JOIN vls_llm_review_device_algorithm a"
            + " ON BINARY a.tenant_id=BINARY f.tenant_id AND BINARY a.scope_key=BINARY f.scope_key AND BINARY a.model_id=BINARY f.model_id"
            + " WHERE BINARY f.tenant_id=BINARY ? AND " + gpu + " IS NOT NULL AND "
            + field("f.flow_json", "executionScope") + " LIKE ?", (RowCallbackHandler)rs -> {
                Row row = new Row();
                row.id = "review:" + rs.getString("scope_key") + ":" + rs.getString("model_id");
                row.source = "REVIEW";
                row.kind = "INFERENCE";
                row.taskName = rs.getString("model_name");
                row.cameraName = StringUtils.removeStart(rs.getString("scope_key"), "DEVICE:");
                row.modelName = names(rs.getString("models"));
                long ms = rs.getLong("created_ms");
                row.createTime = ms > 0 ? DATE.format(new Timestamp(ms).toLocalDateTime()) : "";
                row.canOpen = allowed;
                boolean enabled = "ALL".equals(rs.getString("device_mode"))
                    || "SELECTED".equals(rs.getString("device_mode")) && rs.getBoolean("selected");
                String activeState = rs.getString("active_state");
                row.executionState = activeState != null ? normalize(activeState) : enabled ? "AWAITING_EVENT" : "DISABLED";
                result.add(server(rs.getLong("node_id")), rs.getString("server_name"), row, rs.getString("origin"));
            }, tenant, "%:" + result.mode);
    }

    private void schedules(Workload result, String tenant, String actor, boolean allowed) {
        jdbc.query("SELECT t.id,t.name,t.enabled,t.actor_id,t.create_time created,s.enabled scene_enabled,"
            + field("t.schedule_json", "executionScope") + " origin," + field("s.config_json", "nodeId") + " node_id,"
            + field("s.config_json", "nodeName") + " server_name," + field("s.config_json", "cameras[*].name") + " cameras,"
            + field("s.config_json", "models[*].name") + " models,r.state,r.cancel_requested"
            + " FROM vls_cloud_ai_task t JOIN vls_cloud_ai_scene s ON s.id=t.scene_id AND BINARY s.tenant_id=BINARY t.tenant_id"
            + " AND s.actor_id=t.actor_id AND s.deleted=0 LEFT JOIN vls_cloud_ai_run r ON r.id=(SELECT r2.id FROM vls_cloud_ai_run r2"
            + " WHERE r2.task_id=t.id AND r2.tenant_id=t.tenant_id AND r2.actor_id=t.actor_id ORDER BY r2.planned_start DESC,r2.id DESC LIMIT 1)"
            + " WHERE BINARY t.tenant_id=BINARY ? AND t.deleted=0 AND " + field("t.schedule_json", "executionScope") + " LIKE ?",
            (RowCallbackHandler)rs -> {
                int i = 0;
                for (JsonNode camera : array(rs.getString("cameras"))) {
                    Row row = new Row();
                    row.id = "schedule:" + rs.getString("id") + ":" + i++;
                    row.source = "SCHEDULE";
                    row.kind = "INFERENCE";
                    row.taskName = rs.getString("name");
                    row.cameraName = camera.asText("");
                    row.modelName = names(rs.getString("models"));
                    row.createTime = date(rs);
                    row.canOpen = allowed && actor.equals(rs.getString("actor_id"));
                    boolean enabled = rs.getBoolean("enabled") && rs.getBoolean("scene_enabled");
                    String state = rs.getString("state");
                    row.executionState = enabled && state == null ? "PENDING"
                        : inferenceState(enabled, true, rs.getBoolean("cancel_requested"), true, state);
                    result.add(server(rs.getLong("node_id")), rs.getString("server_name"), row, rs.getString("origin"));
                }
            }, tenant, "%:" + result.mode);
    }

    private JsonNode array(String value) {
        if (value != null) try {
            JsonNode items = json.readTree(value);
            if (items != null && items.isArray()) return items;
        } catch (IOException ignored) { /* incomplete historical display names */ }
        return json.createArrayNode();
    }

    private String names(String value) {
        List<String> models = new ArrayList<>();
        for (JsonNode item : array(value)) if (item.isTextual()) models.add(item.asText());
        return String.join(" → ", models);
    }

    static String inferenceState(boolean enabled, boolean included, boolean cancelled, boolean current, String state) {
        boolean active = state != null && !CloudDeviceService.TERMINAL.contains(state) && !"STOPPED".equals(state);
        if (!enabled) return active && included ? "STOPPING" : "DISABLED";
        if (active && (cancelled || !current)) return "STOPPING";
        if (!current || state == null || !included && active) return "QUEUED";
        return normalize(state);
    }

    static String normalize(String raw) {
        String state = StringUtils.upperCase(StringUtils.defaultString(raw), Locale.ROOT);
        if (STATES.contains(state)) return state;
        switch (state) {
            case "STOP": return "STOPPED";
            case "TRAINING": return "RUNNING";
            case "ARCHIVE_PENDING": return "ARCHIVING";
            case "STARTING": case "DISPATCHING": case "UPLOADING": return "PREPARING";
            case "CANCELLING": case "CANCEL_REQUESTED": return "STOPPING";
            case "ERROR": return "FAILED";
            default: return "PENDING";
        }
    }
}
