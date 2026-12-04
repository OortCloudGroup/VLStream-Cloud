package com.ruoyi.vlstream.test.vlstream.service;

import cn.dev33.satoken.stp.StpUtil;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.vlstream.test.vlstream.cloudai.CloudAiService;
import com.ruoyi.vlstream.test.vlstream.data.DataManagementService;
import com.ruoyi.vlstream.test.vlstream.data.DataRequests;
import com.ruoyi.vlstream.test.vlstream.data.DatasetCleanupService;
import com.ruoyi.vlstream.test.vlstream.pojo.entity.AlgorithmAnnotation;
import com.ruoyi.vlstream.test.vlstream.pojo.entity.AlgorithmRepository;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.RequiredArgsConstructor;
import org.apache.commons.codec.digest.DigestUtils;
import org.apache.commons.lang3.StringUtils;
import org.redisson.api.RBucket;
import org.redisson.api.RedissonClient;
import org.redisson.client.codec.StringCodec;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import com.ruoyi.vlstream.test.vlstream.data.AnnotationTaskType;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class VlsAssistantActionService {
    private final AlgorithmCatalogService catalogs;
    private final DataManagementService datasets;
    private final DatasetCleanupService cleanup;
    private final RedissonClient redis;
    private final ObjectMapper json;

    enum Action {
        category_create(true, false, true), category_create_child(true, false, true),
        category_rename(true, false, false), category_delete(true, true, false),
        dataset_create(false, false, true), dataset_rename(false, false, false), dataset_delete(false, true, false);

        final boolean category;
        final boolean destructive;
        final boolean create;
        Action(boolean category, boolean destructive, boolean create) {
            this.category = category;
            this.destructive = destructive;
            this.create = create;
        }
        static Action parse(String operation) {
            for (Action value : values()) if (value.name().equals(operation)) return value;
            throw new ServiceException("不支持这项业务操作", 422);
        }
        String kind() { return category ? "算法分类" : "数据集"; }
        String permission() {
            if (category) return "vls:menu:algorithm-management";
            return destructive ? "vls:menu:algorithm-standard" : "vls:menu:data-management";
        }
    }

    @Data @AllArgsConstructor
    public static class Preview {
        private final String id;
        private final String summary;
        private final String expiresAt;
    }

    @Data @NoArgsConstructor
    public static class Result {
        private String message;
        private String resourceId;
        private String workOrderRecordId;

        public Result(String message, String resourceId) {
            this.message = message;
            this.resourceId = resourceId;
        }
    }

    @Data @NoArgsConstructor @AllArgsConstructor
    static class Target {
        private Long id;
        private String name;
    }

    @Data @NoArgsConstructor @AllArgsConstructor
    static class Pending {
        private Action action;
        private Target target;
        private String datasetImpact;
    }

    @Data @NoArgsConstructor @AllArgsConstructor
    static class Receipt {
        private String fingerprint;
        private Result result;
    }

    public boolean requiresConfirmation(String operation) { return Action.parse(operation).destructive; }

    public Preview preview(String operation, String target, String name, String code) {
        Action action = Action.parse(operation);
        StpUtil.checkPermission(action.permission());
        if (!action.destructive || StringUtils.isNotBlank(name) || StringUtils.isNotBlank(code)) throw invalid();
        Target selected = resolve(action, target);
        String id = UUID.randomUUID().toString();
        String impact = action.category ? null : cleanup.describeImpact(selected.id);
        String summary = "删除" + action.kind() + "“" + selected.name + "”（ID " + selected.id + "）。" +
            (action.category ? "包含算法或子分类时会拒绝删除。" : impact);
        bucket("pending", id).set(encode(new Pending(action, selected, impact)), 10, TimeUnit.MINUTES);
        return new Preview(id, summary, Instant.now().plusSeconds(600).toString());
    }

    public Result execute(String requestId, String operation, String target, String name, String code) {
        return execute(requestId,operation,target,name,code,null);
    }

    Result execute(String requestId, String operation, String target, String name, String code, AnnotationTaskType type) {
        Action action = Action.parse(operation);
        if (type != null && action != Action.dataset_create) throw invalid();
        StpUtil.checkPermission(action.permission());
        boolean hasTarget = StringUtils.isNotBlank(target);
        boolean needsTarget = !action.create || action == Action.category_create_child;
        if (action.destructive || hasTarget != needsTarget
            || (action != Action.dataset_create && StringUtils.isNotBlank(code))) throw invalid();
        String newName = checkedName(name, action.category ? 50 : 100);
        String projectCode = StringUtils.trimToNull(code);
        if (projectCode != null && !projectCode.matches("[A-Za-z0-9_-]{1,64}")) throw new ServiceException("项目编号只能使用字母、数字、连字符和下划线，最多 64 位", 422);
        String fingerprint = DigestUtils.sha256Hex(encode(type == null || type == AnnotationTaskType.DETECTION
            ? Arrays.asList(operation, target, newName, projectCode) : Arrays.asList(operation, target, newName, projectCode, type.getCode())));
        return executeOnce(requestId, fingerprint, () -> save(action, target, newName, projectCode, requestId, type));
    }

    Result executeOnce(String requestId, String fingerprint, java.util.function.Supplier<Result> work) {
        RBucket<String> receipt = bucket("request", requestId);
        if (!receipt.trySet(encode(new Receipt(fingerprint, null)), 1, TimeUnit.DAYS)) {
            String state = receipt.get();
            Receipt previous = state == null ? null : decode(state, Receipt.class);
            if (previous == null || !fingerprint.equals(previous.fingerprint)) throw new ServiceException("请求已变更，请重新提交", 409);
            if (previous.result == null) throw new ServiceException("该请求已经受理，结果尚未确认，请先核对业务列表", 409);
            return previous.result;
        }
        Result result = work.get();
        receipt.set(encode(new Receipt(fingerprint, result)), 1, TimeUnit.DAYS);
        return result;
    }

    private Result save(Action action, String target, String newName, String projectCode, String requestId, AnnotationTaskType type) {
        Target selected = action.create ? null : resolve(action, target);
        Long id;
        String detail = "";
        if (action.category) {
            AlgorithmRepository row = new AlgorithmRepository();
            row.setId(selected == null ? null : selected.id);
            if (action == Action.category_create_child) {
                Target parent = resolve(action, target);
                row.setParentId(parent.id);
                detail = "，父分类为“" + parent.name + "”（ID " + parent.id + "）";
            }
            row.setName(newName);
            id = catalogs.saveCategory(row, selected == null ? null : selected.name).getId();
        } else if (action.create) {
            DataRequests.Project request = new DataRequests.Project();
            if (type != null) request.setAnnotationType(type.getCode());
            request.setAnnotationName(newName);
            request.setProjectCode(projectCode == null ? "DS-" + requestId : projectCode);
            id = datasets.saveProject(null, request).getId();
            detail = "，项目编号 " + request.getProjectCode() + "，标注类型为" + (type == null ? "目标检测" : type.getLabel());
        } else {
            datasets.renameProject(selected.id, selected.name, newName);
            id = selected.id;
        }
        String change = selected == null ? "已创建" + action.kind() : "已将" + action.kind() + "“" + selected.name + "”改名为";
        return new Result(change + "“" + newName + "”（ID " + id + "）" + detail + "。", String.valueOf(id));
    }

    public Result confirm(String id) {
        String raw = bucket("pending", id).getAndDelete();
        if (raw == null) throw new ServiceException("确认已过期、已使用或不属于当前会话，请重新发起操作", 409);
        Pending pending = decode(raw, Pending.class);
        Action action = pending.action;
        StpUtil.checkPermission(action.permission());
        if (!action.destructive) throw invalid();
        Target target = pending.target;
        boolean removed = action.category ? catalogs.deleteCategories(Collections.singletonList(target.id), target.name)
            : cleanup.delete(target.id, target.name, pending.datasetImpact);
        if (!removed) throw new ServiceException("删除未完成，请核对业务列表");
        String receipt = "已删除" + action.kind() + "“" + target.name + "”（ID " + target.id + "）。";
        return new Result(action.category ? receipt : receipt + "项目清理已完成。", String.valueOf(target.id));
    }

    public void cancel(String id) { bucket("pending", id).delete(); }

    RBucket<String> bucket(String namespace, String id) {
        if (id == null || !id.matches("[a-fA-F0-9]{8}-[a-fA-F0-9]{4}-[a-fA-F0-9]{4}-[a-fA-F0-9]{4}-[a-fA-F0-9]{12}")) throw new ServiceException("缺少有效的操作标识", 400);
        String tenant = CloudAiService.tenant(), actor = CloudAiService.actor(), token = StpUtil.getTokenValue();
        if (StringUtils.isBlank(token)) throw new ServiceException("请先登录", 401);
        String owner = DigestUtils.sha256Hex(encode(Arrays.asList(tenant, actor, token)));
        return redis.getBucket("vls:assistant:action:" + owner + ":" + namespace + ":" + id, StringCodec.INSTANCE);
    }

    private Target resolve(Action action, String target) {
        String query = checkedName(target, 100);
        Long id = null;
        if (query.matches("#[0-9]+")) {
            try { id = Long.valueOf(query.substring(1)); }
            catch (NumberFormatException e) { throw invalid(); }
        }
        if (action.category) {
            final Long wanted = id;
            List<AlgorithmRepository> rows = catalogs.categories().stream().filter(row -> wanted == null ?
                query.equals(row.getName()) : Objects.equals(wanted, row.getId())).limit(2).collect(Collectors.toList());
            AlgorithmRepository row = unique(rows);
            if (Boolean.TRUE.equals(row.getCatalogReadOnly())) throw new ServiceException("系统共享算法分类为只读", 403);
            return new Target(row.getId(), row.getName());
        }
        if (action == Action.dataset_delete && id != null) return new Target(id, cleanup.nameForDeletion(id));
        AlgorithmAnnotation row = id != null ? datasets.project(id) : unique(datasets.projectsNamed(query));
        if (id == null && !query.equals(row.getAnnotationName())) throw new ServiceException("未找到名称完全匹配的可见数据集", 404);
        return new Target(row.getId(), row.getAnnotationName());
    }

    private static <T> T unique(List<T> matches) {
        if (matches.isEmpty()) throw new ServiceException("未找到名称完全匹配的可见对象", 404);
        if (matches.size() != 1) throw new ServiceException("存在同名对象，请指定 #ID", 409);
        return matches.get(0);
    }

    private static String checkedName(String value, int limit) {
        String trimmed = StringUtils.trimToEmpty(value);
        if (trimmed.isEmpty() || trimmed.length() > limit || trimmed.chars().anyMatch(Character::isISOControl)) throw invalid();
        return trimmed;
    }
    private static ServiceException invalid() { return new ServiceException("业务操作参数不完整或超出支持范围", 422); }
    private String encode(Object value) {
        try { return json.writeValueAsString(value); } catch (JsonProcessingException e) { throw new IllegalStateException("操作编码失败", e); }
    }
    private <T> T decode(String value, Class<T> type) {
        try { return json.readValue(value, type); } catch (JsonProcessingException e) { throw new IllegalStateException("操作读取失败", e); }
    }
}
