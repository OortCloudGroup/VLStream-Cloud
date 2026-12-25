package com.ruoyi.vlstream.test.vlstream.service;

import cn.dev33.satoken.stp.StpUtil;
import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.common.helper.LoginHelper;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.ruoyi.vlstream.test.vlstream.cloudai.CloudAiService;
import com.ruoyi.vlstream.test.vlstream.service.VideoSquareHostingService.Source;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import lombok.Value;
import org.apache.commons.codec.digest.DigestUtils;
import org.apache.commons.lang3.StringUtils;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;
import java.util.function.IntFunction;
import java.util.regex.Pattern;

/** A personal, inert transcript. Tool handles, authentication, images and live jobs never come from history. */
@Service
@RequiredArgsConstructor
public class VlsAssistantHistory {
    private final JdbcTemplate jdbc;
    private final VideoSquareHostingService video;
    private final VlsEventReportApplicationService events;
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String VIDEO = "vls:menu:video-square";
    private static final String WHERE = " WHERE tenant_id=? AND owner_hash=? AND grant_hash=? AND deleted=0";
    private static final Pattern PRIVATE = Pattern.compile("(?iu)(?:[a-z][a-z0-9+.-]*://|www\\.|bearer\\s+|data:(?:image|audio)|-----BEGIN|(?:password|passwd|secret|api[_ -]?key|access[_ -]?key|token|cookie|密码|密钥|令牌|验证码|授权码)\\s*[:=：为是]|[?&](?:sign|credential|authorization)=|[a-z0-9_/+=-]{48,})");

    @Value
    static class Scope {
        String tenant;
        String owner;
        String grant;
    }

    @Data
    public static class Message {
        private String requestId;
        private String question;
        private String answer;
        private Source source;
    }

    Scope scope(String platformId) {
        if (StringUtils.isBlank(platformId)) throw missing();
        String tenant = CloudAiService.tenant();
        String owner = hash(events.eventSink(), tenant, CloudAiService.actor(), platformId);
        String grant = hash(LoginHelper.getLoginUser().getDeptId(), new TreeSet<>(StpUtil.getRoleList()),
            new TreeSet<>(StpUtil.getPermissionList()));
        return new Scope(tenant, owner, grant);
    }

    static String hash(Object... values) {
        return DigestUtils.sha256Hex(JSON.valueToTree(Arrays.asList(values)).toString());
    }

    public List<Map<String, Object>> list(String platformId, int page) {
        Scope s = scope(platformId);
        String filter = StpUtil.hasPermission(VIDEO) ? "" : " AND source_json IS NULL";
        List<Map<String, Object>> rows = jdbc.queryForList("SELECT id,title,updated_at AS updatedAt,source_json"
            + " FROM vls_assistant_conversation" + WHERE + filter + " ORDER BY updated_at DESC,id DESC LIMIT 21 OFFSET ?",
            s.tenant, s.owner, s.grant, (Math.max(1, page) - 1L) * 20);
        IntFunction<JsonNode> pages = video.historyPages();
        boolean unavailable = false;
        for (Map<String, Object> row : rows) {
            String json = (String) row.remove("source_json");
            row.put("kind", json == null ? "business" : "video");
            if (json == null) continue;
            if (!unavailable) {
                try {
                    video.requireSource(s.tenant, parseSource(json), false, pages);
                    continue;
                } catch (ServiceException denied) {
                    unavailable = Integer.valueOf(503).equals(denied.getCode());
                }
            }
            // A revoked source must not reveal the camera name or the first question in the index.
            row.put("title", "视频对话（当前无法核对访问权限）");
        }
        return rows;
    }

    private Source parseSource(String json) {
        try {
            return JSON.readValue(json, Source.class);
        } catch (java.io.IOException invalid) {
            throw missing();
        }
    }

    private Source readableSource(Scope s, String id) {
        String json = find(s, id, false);
        if (json == null) return null;
        StpUtil.checkPermission(VIDEO);
        Source source = parseSource(json);
        video.requireSource(s.tenant, source, false);
        return source;
    }

    public String delivery(String platformId, String id, long eventId) {
        Scope s = scope(platformId);
        if (readableSource(s, id) == null || !events.isMultiTenant() || eventId <= 0
            || jdbc.queryForList("SELECT id FROM vls_assistant_message WHERE conversation_id=? AND event_id=? LIMIT 1",
                Long.class, id, Long.toString(eventId)).isEmpty()) throw missing();
        return events.deliveryProgress(s.tenant, eventId);
    }

    public Map<String, Object> read(String platformId, String id, long before) {
        Source source = readableSource(scope(platformId), id);
        List<Map<String, Object>> rows = jdbc.queryForList("SELECT CAST(id AS CHAR) AS cursorId,question,answer,event_id AS eventId,"
            + "created_at AS createdAt FROM vls_assistant_message WHERE conversation_id=? AND id<? ORDER BY id DESC LIMIT 51",
            id, before > 0 ? before : Long.MAX_VALUE);
        boolean more = rows.size() > 50;
        if (more) rows.remove(50);
        Collections.reverse(rows);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("source", source);
        result.put("messages", rows);
        result.put("more", more);
        return result;
    }

    @Transactional(rollbackFor = Exception.class)
    public void append(String platformId, String id, Message input) {
        checkId(id);
        checkId(input.requestId);
        Scope s = scope(platformId);
        String question = safeText(input.question, 1000);
        String answer = safeText(input.answer, 32000);
        String title = question;
        String sourceJson = null;
        if (input.source != null) {
            StpUtil.checkPermission(VIDEO);
            String name = video.requireSource(s.tenant, input.source, false).path("deviceName").asText("");
            sourceJson = JSON.valueToTree(input.source).toString();
            title = safeText(StringUtils.defaultIfBlank(name, input.source.getCatalogId()), 256) + " · " + question;
        }
        jdbc.update("INSERT INTO vls_assistant_conversation(id,tenant_id,owner_hash,grant_hash,source_json,title,updated_at)"
            + " VALUES(?,?,?,?,?,?,?) ON DUPLICATE KEY UPDATE id=id", id, s.tenant, s.owner, s.grant, sourceJson,
            StringUtils.truncate(title, 120), System.currentTimeMillis());
        if (!Objects.equals(find(s, id, true), sourceJson)) throw missing();
        insert(id, input.requestId, question, answer, null);
    }

    /** Lock the conversation until both event ingestion and its transcript receipt commit. */
    String lockAlert(Scope s, String id, Source source, String ticket) {
        if (source == null || !Objects.equals(find(s, id, true), JSON.valueToTree(source).toString())) throw missing();
        List<String> prior = jdbc.queryForList("SELECT event_id FROM vls_assistant_message WHERE conversation_id=? AND request_id=?",
            String.class, id, ticket);
        if (prior.isEmpty()) return null;
        if (StringUtils.isBlank(prior.get(0))) throw missing();
        return prior.get(0);
    }

    void recordAlert(String id, String ticket, String message, String eventId) {
        insert(id, ticket, null, safeText(message, 3000), eventId);
    }

    private void insert(String id, String request, String question, String answer, String eventId) {
        jdbc.update("INSERT INTO vls_assistant_message(conversation_id,request_id,question,answer,event_id,created_at)"
            + " VALUES(?,?,?,?,?,?) ON DUPLICATE KEY UPDATE request_id=request_id",
            id, request, question, answer, eventId, System.currentTimeMillis());
        jdbc.update("UPDATE vls_assistant_conversation SET updated_at=? WHERE id=?", System.currentTimeMillis(), id);
    }

    @Transactional(rollbackFor = Exception.class)
    public void delete(String platformId, String id) {
        Scope s = scope(platformId);
        find(s, id, true);
        jdbc.update("DELETE FROM vls_assistant_message WHERE conversation_id=?", id);
        // A delayed browser write cannot recreate this thread. The event and evidence belong to active safety.
        jdbc.update("UPDATE vls_assistant_conversation SET deleted=1,title='',source_json=NULL WHERE id=?", id);
    }

    private String find(Scope s, String id, boolean lock) {
        checkId(id);
        List<String> sources = jdbc.queryForList("SELECT source_json FROM vls_assistant_conversation" + WHERE
                + " AND id=?" + (lock ? " FOR UPDATE" : ""), String.class, s.tenant, s.owner, s.grant, id);
        if (sources.size() != 1) throw missing();
        return sources.get(0);
    }

    static String safeText(String text, int limit) {
        if (StringUtils.isBlank(text) || text.length() > limit) throw new ServiceException("聊天记录为空或过长", 400);
        return PRIVATE.matcher(text).find() ? "该段包含链接或敏感内容，未保存原文。" : text.trim();
    }

    static void checkId(String id) {
        if (id == null || !id.matches("[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}")) throw missing();
    }

    private static ServiceException missing() {
        return new ServiceException("对话已删除或当前账号无权查看", 404);
    }
}
