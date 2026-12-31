package com.ruoyi.vlstream.test.vlstream.audio;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.ruoyi.common.helper.TenantContextHolder;
import com.ruoyi.vlstream.test.vlstream.cloudai.CloudAiSources;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.util.FileSystemUtils;

import javax.annotation.PreDestroy;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

@Slf4j
@Component
@RequiredArgsConstructor
public class AudioMonitorWorkerManager {
    private final AudioMonitorProperties props;
    private final AudioMonitorService service;
    private final AudioLocalModelRuntime runtime;
    private final AudioMonitorEvents events;
    private final CloudAiSources sources;
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;
    private final Map<String, Worker> workers = new ConcurrentHashMap<>();
    private volatile boolean closing;

    @org.springframework.scheduling.annotation.Scheduled(fixedDelay = 5000)
    public synchronized void reconcile() {
        if (closing) return;
        Map<String, Map<String, Object>> desired = new LinkedHashMap<>();
        int limit = Math.max(0, props.getMaxConcurrentStreams());
        if (props.isEnabled() && limit > 0) {
            for (Map<String, Object> row : jdbc.queryForList("SELECT * FROM vls_audio_monitor_rule WHERE scope=? AND enabled=1"
                    + " AND is_deleted=0 AND source_mode='CAMERA' AND runtime_state NOT IN ('NO_AUDIO_TRACK','PAUSED_OFFLINE') ORDER BY create_time,id LIMIT ?",
                    service.executionScope(), limit)) {
                desired.put((String) row.get("id"), row);
            }
        }
        for (Worker worker : workers.values()) {
            Map<String, Object> current = desired.get(worker.id);
            if (current == null || !current.get("revision").equals(worker.rule.get("revision")) || worker.stale()) worker.stop();
        }
        for (Map<String, Object> row : desired.values()) {
            if (workers.size() >= limit) break;
            String id = (String) row.get("id");
            if (workers.containsKey(id)) continue;
            Worker worker = new Worker(row);
            workers.put(id, worker);
            worker.thread.start();
        }
    }

    @PreDestroy
    public synchronized void shutdown() {
        closing = true;
        List<Worker> running = new ArrayList<>(workers.values());
        running.forEach(Worker::stop);
        long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(40);
        for (Worker worker : running) {
            try {
                worker.thread.join(Math.max(1, TimeUnit.NANOSECONDS.toMillis(until - System.nanoTime())));
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            }
        }
    }

    private final class Worker implements Runnable {
        private final Map<String, Object> rule;
        private final String id;
        private final String actor;
        private final String tenant;
        private final String grant;
        private final Thread thread;
        private volatile boolean stopped;
        private volatile long lastActivity = System.nanoTime();
        private volatile Process process;
        private Path directory;
        private boolean terminal;

        Worker(Map<String, Object> row) {
            rule = row;
            id = (String) row.get("id");
            actor = (String) row.get("actor_id");
            tenant = (String) row.get("tenant_id");
            grant = (String) row.get("grant_id");
            thread = new Thread(this, "audio-monitor-" + id);
            thread.setDaemon(true);
        }

        boolean stale() {
            return process != null && System.nanoTime() - lastActivity > TimeUnit.SECONDS.toNanos(
                Math.max(75L, 4L * props.getHeartbeatIntervalSeconds()));
        }

        void stop() {
            stopped = true;
            Process child = process;
            if (child == null || !child.isAlive()) return;
            try {
                child.getOutputStream().write("STOP\n".getBytes(StandardCharsets.US_ASCII));
                child.getOutputStream().flush();
                if (!child.waitFor(1, TimeUnit.SECONDS)) child.destroyForcibly();
            } catch (IOException failure) {
                child.destroyForcibly();
            } catch (InterruptedException interrupted) {
                child.destroyForcibly();
                Thread.currentThread().interrupt();
            }
        }

        @Override
        public void run() {
            TenantContextHolder.setTenantId(tenant);
            boolean resolved = false;
            try {
                if (stopped || !status("STARTING", "正在准备音频监听")) return;
                Path model = runtime.prepareModelDir(tenant, service.modelFor(rule));
                if (stopped) return;
                directory = Files.createTempDirectory(runtime.workDir(), "stream-");
                JsonNode source = sources.resolve(grant, tenant, actor, id);
                resolved = true;
                if (stopped) return;
                if (source.path("url").asText("").trim().isEmpty()) throw new IOException();
                Path config = Files.createTempFile(directory, "input-", ".json");
                Files.write(config, configuration(source.path("url").asText(), model).toString().getBytes(StandardCharsets.UTF_8));
                lastActivity = System.nanoTime();
                process = runtime.start(Arrays.asList("stream", "--config", config.toString()));
                if (stopped || closing) return;
                try (BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
                    String line;
                    while (!stopped && (line = reader.readLine()) != null) {
                        if (line.length() > 1024 * 1024) throw new IOException();
                        lastActivity = System.nanoTime();
                        handle(json.readTree(line));
                        if (terminal) break;
                    }
                }
                if (!stopped && !terminal) {
                    if (process.waitFor(1, TimeUnit.SECONDS) && process.exitValue() == 20) noAudio();
                    else status("FAILED", "音频监听进程已退出");
                }
            } catch (Exception failure) {
                if (!stopped && !terminal) status("FAILED", "音频监听启动或处理失败，请检查授权、模型及运行环境");
            } finally {
                try {
                    stop();
                    if (directory != null) FileSystemUtils.deleteRecursively(directory);
                } catch (IOException failure) {
                    log.warn("Audio worker cleanup failed for rule {}", id);
                } finally {
                    try {
                        if (resolved) sources.release(grant, tenant, actor, id);
                    } catch (RuntimeException failure) {
                        log.warn("Audio grant release failed for rule {}", id);
                    } finally {
                        TenantContextHolder.clear();
                        workers.remove(id, this);
                    }
                }
            }
        }

        private ObjectNode configuration(String url, Path model) {
            ObjectNode config = json.createObjectNode().put("url", url).put("task", (String) rule.get("task_type"))
                .put("modelDir", model.toString()).put("keywordsText", (String) rule.get("keywords_text"))
                .put("threshold", ((Number) rule.get("confidence")).doubleValue())
                .put("cooldownSeconds", ((Number) rule.get("cooldown_seconds")).intValue())
                .put("preSeconds", ((Number) rule.get("pre_seconds")).intValue())
                .put("postSeconds", ((Number) rule.get("post_seconds")).intValue())
                .put("clipDir", directory.toString()).put("heartbeatIntervalSeconds", props.getHeartbeatIntervalSeconds());
            config.set("targetLabels", service.parse(rule.get("target_labels_json")));
            return config;
        }

        private void handle(JsonNode message) throws IOException {
            String type = message.path("type").asText();
            if ("alert".equals(type)) {
                String eventId = message.path("eventId").asText();
                if (!eventId.matches("[a-f0-9-]{36}")) throw new IOException();
                Path clip = directory.resolve(eventId + ".wav");
                if (!clip.toString().equals(message.path("clipPath").asText()) || !Files.isRegularFile(clip, LinkOption.NOFOLLOW_LINKS)) {
                    throw new IOException();
                }
                try {
                    events.ingest(rule, "STREAM", message, clip);
                } finally {
                    Files.deleteIfExists(clip);
                }
            } else if ("heartbeat".equals(type)) {
                if (!status("RUNNING", "正在监听音频轨")) stopped = true;
            } else if ("status".equals(type)) {
                String state = message.path("state").asText();
                if ("NO_AUDIO_TRACK".equals(state)) noAudio();
                else if ("RUNNING".equals(state)) stopped = !status(state, "正在监听音频轨");
                else if ("RECONNECTING".equals(state)) stopped = !status(state, "音频流中断，正在重新连接");
                else if ("FAILED".equals(state)) {
                    status(state, "音频处理失败，请检查依赖、模型和关键词配置");
                    terminal = true;
                }
            }
        }

        private void noAudio() {
            status("NO_AUDIO_TRACK", "该摄像机通道未包含音频轨，请检查设备麦克风与音频编码设置");
            terminal = true;
        }

        private boolean status(String state, String message) {
            return jdbc.update("UPDATE vls_audio_monitor_rule SET runtime_state=?,runtime_message=?,last_heartbeat_at=?"
                + AudioMonitorService.OWNER + " AND revision=? AND enabled=1 AND runtime_state NOT IN ('NO_AUDIO_TRACK','PAUSED_OFFLINE')", state,
                message, System.currentTimeMillis(), id, tenant, actor, rule.get("scope"), rule.get("revision")) == 1;
        }
    }
}
