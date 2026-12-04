package com.ruoyi.vlstream.test.vlstream.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.vlstream.test.vlstream.cloudai.AssistantEventDeviceId;
import lombok.RequiredArgsConstructor;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/** WVP applies the same per-protocol permission and device scope as the video square. */
@Service
@RequiredArgsConstructor
public class AssistantDeviceDirectory {
    private final AuthorizedVideoCatalog catalog;

    public String answer(String scope, boolean list) {
        JsonNode first = list ? catalog.page(1) : catalog.page(1, 1);
        JsonNode stats = stats(first);
        String summary;
        if ("all".equals(scope)) {
            summary = "你当前可见 " + stats.get("total") + " 台设备，其中在线 " + stats.get("online")
                + " 台、离线 " + stats.get("offline") + " 台、状态未知 " + stats.get("unknown") + " 台。";
        } else {
            summary = "你当前可见的" + label(scope) + "设备有 " + stats.get(scope) + " 台。";
        }
        if (list) {
            List<String> names = new ArrayList<>();
            List<String> ids = new ArrayList<>();
            scan(first, scope, VlsAssistantDataTools.LIST_LIMIT, row -> {
                names.add(VlsAssistantDataTools.display(row.path("deviceName").asText(null)) + "（"
                    + label(row.path("status").asText().toLowerCase(Locale.ROOT)) + "）");
                ids.add(row.path("id").asText());
            });
            VlsAssistantMemory.capture("device_list", ids);
            int total = stats.path("all".equals(scope) ? "total" : scope).asInt();
            rememberPage(scope, "", 0, "", ids);
            if (total > ids.size()) summary += " 可说“继续列出设备”查看余下设备。";
            if (!names.isEmpty()) summary += "\n列出 " + names.size() + " 台\n" + String.join("\n", names);
        }
        return summary + "\n来源：WVP 授权设备目录";
    }

    public String statusForReference(String id, int ordinal) {
        List<String> matches = new ArrayList<>();
        scan(catalog.page(1), "all", Integer.MAX_VALUE, row -> {
            if (id.equals(row.path("id").asText())) {
                String name = VlsAssistantDataTools.display(row.path("deviceName").asText(null));
                String state = label(row.path("status").asText().toLowerCase(Locale.ROOT));
                matches.add("刚才列表的第 " + ordinal + " 台是“" + name + "”，当前" + state + "。");
            }
        });
        if (matches.size() != 1) throw new ServiceException("这台设备已不在当前可见目录中，请重新列出设备。", 404);
        return matches.get(0);
    }

    public List<String> offlineEventIds() {
        Set<String> ids = new LinkedHashSet<>();
        scan(catalog.page(1), "offline", Integer.MAX_VALUE, device -> {
            JsonNode sources = device.path("sources");
            if (!sources.isArray() || sources.size() == 0) throw invalidDirectory();
            for (JsonNode source : sources) {
                ids.add(AssistantEventDeviceId.fromDirectorySource(source));
            }
        });
        return new ArrayList<>(ids);
    }

    public String search(String scope, String keyword, boolean list) {
        String term = keyword.toLowerCase(Locale.ROOT);
        List<String> names = new ArrayList<>();
        List<String> ids = new ArrayList<>();
        int[] counts = new int[3];
        scan(catalog.page(1), scope, Integer.MAX_VALUE, row -> {
            if (!matches(row, term)) return;
            String status = row.path("status").asText();
            switch (status) {
                case "ONLINE": counts[0]++; break;
                case "OFFLINE": counts[1]++; break;
                case "UNKNOWN": counts[2]++; break;
                default: throw invalidDirectory();
            }
            if (list && names.size() < VlsAssistantDataTools.LIST_LIMIT) {
                ids.add(row.path("id").asText());
                names.add(VlsAssistantDataTools.display(row.path("deviceName").asText(null)) + "（"
                    + label(status.toLowerCase(Locale.ROOT)) + "）");
            }
        });
        if (list) {
            VlsAssistantMemory.capture("device_list", ids);
            rememberPage(scope, term, 0, "", ids);
        }
        String answer = "名称或编号包含“" + VlsAssistantDataTools.display(keyword) + "”的"
            + ("all".equals(scope) ? "" : label(scope)) + "设备共 " + (counts[0] + counts[1] + counts[2]) + " 台。";
        if ("all".equals(scope)) answer += "在线 " + counts[0] + " 台、离线 " + counts[1] + " 台、状态未知 " + counts[2] + " 台。";
        if (list && counts[0]+counts[1]+counts[2]>ids.size()) answer += " 可说“继续列出设备”查看余下设备。";
        if (!names.isEmpty()) answer += "\n列出 " + names.size() + " 台\n" + String.join("\n", names);
        return answer + "\n来源：WVP 授权设备目录";
    }

    private static String extend(String hash, String id) {
        return org.apache.commons.codec.digest.DigestUtils.sha256Hex(hash + "\n" + id);
    }

    private static void rememberPage(String scope, String term, int start, String hash, List<String> ids) {
        for (String id : ids) hash = extend(hash, id);
        VlsAssistantMemory.captureDevicePage(java.util.Arrays.asList(scope,term,String.valueOf(start),String.valueOf(start+ids.size()),hash));
    }

    public String nextPage(List<String> cursor) {
        String scope=cursor.get(0), term=cursor.get(1);
        int start=Integer.parseInt(cursor.get(3));
        String[] prefix={""};
        int[] matched={0};
        List<String> names=new ArrayList<>(), ids=new ArrayList<>();
        scan(catalog.page(1),scope,Integer.MAX_VALUE,row -> {
            if (!term.isEmpty() && !matches(row,term)) return;
            String id=row.path("id").asText();
            if (++matched[0]<=start) { prefix[0]=extend(prefix[0],id); return; }
            if (ids.size()>=VlsAssistantDataTools.LIST_LIMIT) return;
            ids.add(id);
            names.add(VlsAssistantDataTools.display(row.path("deviceName").asText(null))+"（"
                +label(row.path("status").asText().toLowerCase(Locale.ROOT))+"）");
        });
        if (matched[0]<start || !prefix[0].equals(cursor.get(4)))
            throw new ServiceException("可见设备或排列顺序已经变化，请重新列出设备。",409);
        if (ids.isEmpty()) return "这份设备列表已经显示完毕。";
        VlsAssistantMemory.capture("device_list",ids);
        rememberPage(scope,term,start,prefix[0],ids);
        String answer="继续上一份设备列表，从第 "+(start+1)+" 台开始。";
        if (matched[0]>start+ids.size()) answer+=" 可说“继续列出设备”查看更多。";
        return answer+"\n列出 "+ids.size()+" 台\n"+String.join("\n",names)+"\n来源：WVP 授权设备目录";
    }

    private static boolean matches(JsonNode row, String term) {
        if (contains(row, "deviceName", term) || contains(row, "deviceId", term) || contains(row, "id", term)) return true;
        for (JsonNode source : row.path("sources")) {
            if (contains(source, "deviceId", term) || contains(source, "serial", term)) return true;
        }
        return false;
    }

    private static boolean contains(JsonNode row, String field, String term) {
        return row.path(field).asText("").toLowerCase(Locale.ROOT).contains(term);
    }

    private void scan(JsonNode first, String scope, int limit, Consumer<JsonNode> visitor) {
        JsonNode firstStats = stats(first);
        long total = firstStats.get("total").asLong();
        long expected = firstStats.get("all".equals(scope) ? "total" : scope).asLong();
        int needed = (int) Math.min(expected, limit);
        if (needed == 0) return;
        Set<String> seen = new HashSet<>();
        int matched = 0;
        long started = System.nanoTime();
        JsonNode page = first;
        for (int pageNo = 1; ; pageNo++) {
            if (!firstStats.equals(stats(page)) || !page.path("rows").isArray() || page.path("rows").size() == 0) throw invalidDirectory();
            for (JsonNode row : page.path("rows")) {
                String id = row.path("id").asText("");
                if (StringUtils.isBlank(id) || !seen.add(id) || seen.size() > total) throw invalidDirectory();
                String state = row.path("status").asText("").toLowerCase(Locale.ROOT);
                if ("all".equals(scope) || scope.equals(state)) {
                    visitor.accept(row);
                    if (++matched == needed) return;
                }
            }
            if (seen.size() >= total) throw invalidDirectory();
            if (System.nanoTime() - started > TimeUnit.SECONDS.toNanos(20)) {
                throw new ServiceException("设备目录查询超时，请重新查询", 503);
            }
            page = catalog.page(pageNo + 1);
        }
    }

    private static JsonNode stats(JsonNode page) {
        JsonNode stats = page.path("stats");
        long total = number(stats.path("total"));
        if (total != number(page.path("total")) || total != number(stats.path("online"))
                + number(stats.path("offline")) + number(stats.path("unknown"))) throw invalidDirectory();
        return stats;
    }

    private static long number(JsonNode value) {
        if (!value.isIntegralNumber() || !value.canConvertToInt() || value.asInt() < 0) throw invalidDirectory();
        return value.asLong();
    }

    private static String label(String scope) {
        switch (scope) {
            case "online": return "在线";
            case "offline": return "离线";
            case "unknown": return "状态未知";
            default: throw invalidDirectory();
        }
    }

    private static ServiceException invalidDirectory() {
        return new ServiceException("设备目录不完整或已变化，请重新查询", 503);
    }
}
