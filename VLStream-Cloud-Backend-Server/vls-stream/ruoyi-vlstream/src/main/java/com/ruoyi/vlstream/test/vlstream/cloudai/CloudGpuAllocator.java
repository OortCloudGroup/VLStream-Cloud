package com.ruoyi.vlstream.test.vlstream.cloudai;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.vlstream.test.vlstream.compute.*;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.io.IOException;
import java.util.*;

/** Admission is rechecked at save. Only the GPU runner may actually claim an idle card. */
@Service
@RequiredArgsConstructor
public class CloudGpuAllocator {
    private final ConfiguredComputeRegistry configured;
    private final ComputeNodeService nodes;
    private final ComputeSharedQueueService shared;
    private final ComputeQueueSnapshotService queues;
    private final ComputeHealthRefreshService health;
    private final ComputeSsh ssh;
    private final CloudModelCatalog models;
    private final ObjectMapper json;

    static boolean eligible(ComputeNode n) {
        return n != null && n.isEnabled() && n.isCatalogAdmissionAllowed() && !n.isConfigurationMigrationPending()
            && !n.isConfigurationReplaced() && n.getPowerOperationId() == null && !Boolean.TRUE.equals(n.getProviderLocked())
            && !Arrays.asList("STARTING", "STOPPING", "STOPPED", "FAILED").contains(n.getPowerState())
            && CloudDeviceService.freeSelf(n);
    }

    private List<ComputeNode> candidates() {
        CloudAiService.tenant();
        CloudAiService.actor();
        Map<Long,ComputeNode> options = new LinkedHashMap<>();
        List<ComputeNode> all = new ArrayList<>(nodes.list());
        all.addAll(configured.published());
        for (ComputeNode n : all) {
            if (!eligible(n)) continue;
            if (shared.isShared(n) ? !"FREE".equals(n.getBillingType()) || shared.viewer().isEmpty() : !nodes.canUsePrivate(n)) continue;
            options.putIfAbsent(configured.canonicalId(n.getId()), n);
        }
        List<ComputeNode> pool = new ArrayList<>(options.values());
        pool.sort(Comparator.comparing(shared::isShared));
        return pool;
    }

    private ComputeNode ready(ComputeNode candidate, boolean preset) {
        Long id = configured.canonicalId(candidate.getId());
        // A busy shared node with valid execution proof can accept queued jobs. It cannot be
        // re-probed while the current job holds its GPU. Admission is still checked below.
        if (!shared.isShared(candidate) || !shared.ready(candidate)
                || preset && !CloudDevicePreset.choice(json, candidate).path("available").asBoolean())
            health.refreshForDetection(candidate, n -> !preset || CloudDevicePreset.choice(json, n).path("available").asBoolean());
        ComputeNode checked = nodes.requireReady(id);
        if (!eligible(checked) || (shared.isShared(checked) ? !"FREE".equals(checked.getBillingType())
                || shared.viewer().isEmpty() : !nodes.canUsePrivate(checked)))
            throw new ServiceException("算力状态已变化");
        return checked;
    }

    public List<ObjectNode> catalog() {
        return models.choices();
    }

    List<ObjectNode> withRegionPreset() {
        List<ObjectNode> rows = new ArrayList<>(catalog());
        rows.add(0, CloudDevicePreset.definition(json));
        return rows;
    }

    public com.fasterxml.jackson.databind.JsonNode labels(Long id) {
        return (Long.valueOf(CloudDevicePreset.MODEL_ID).equals(id)
            ? CloudDevicePreset.definition(json) : models.snapshot(id)).path("labels");
    }

    // Looking at the editor must never start a machine, refresh SSH credentials or reserve capacity.
    String admissionNotice() {
        return candidates().isEmpty() ? unavailableReason() : "";
    }

    private String unavailableReason() {
        return configured.publicMarketOnly()
            ? "当前环境只有算力市场查看权限，且没有已开启的自有算力。可先保存为停用，或在已授权的环境中启用"
            : "当前没有可调度的自有或免费算力，可先保存为停用";
    }

    /** Resolve categories and immutable archive hashes once, before probing any GPU. */
    Map<Long,ObjectNode> weights(List<CloudAiConfiguration.ModelRule> rules) {
        Map<Long,ObjectNode> result = new LinkedHashMap<>();
        for (CloudAiConfiguration.ModelRule rule : rules) {
            if (rule == null || rule.modelId == null) throw new ServiceException("请选择小模型");
            if (rule.modelId == CloudDevicePreset.MODEL_ID) result.put(rule.modelId, null);
            else result.computeIfAbsent(rule.modelId, models::snapshot);
        }
        return result;
    }

    static boolean compatible(Map<Long,ObjectNode> weights, boolean shared) {
        if (!shared) return true;
        for (ObjectNode model : weights.values())
            if (model != null && !model.path("sharedAllowed").asBoolean()) return false;
        return true;
    }

    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public Long select(Map<Long,ObjectNode> weights) {
        models.checkWeights(weights.values());
        boolean preset = weights.containsKey(CloudDevicePreset.MODEL_ID);
        Long fallback = null;
        int shortest = Integer.MAX_VALUE;
        boolean verified = false;
        boolean attempted = false;
        boolean missingPreset = false;
        for (ComputeNode candidate : candidates()) {
            try {
                if (!compatible(weights, shared.isShared(candidate))) continue;
                attempted = true;
                ComputeNode n = ready(candidate, preset);
                if (!compatible(weights, shared.isShared(n))) continue;
                if (preset && !CloudDevicePreset.definition(json).path("labels")
                        .equals(CloudDevicePreset.choice(json, n).path("labels"))) {
                    missingPreset = true;
                    continue;
                }
                verified = true;
                int load = load(n);
                if (load == 0) return n.getId();
                if (load < shortest) {
                    shortest = load;
                    fallback = n.getId();
                }
            } catch (ServiceException unavailable) {
                // No substitute weights, paid power-on or unverified node.
            }
        }
        if (fallback != null) return fallback;
        if (!compatible(weights, true))
            throw new ServiceException("此模型需要已开启的自有算力，当前无可用实例");
        if (verified) throw new ServiceException("暂时无法确认服务器负载，请稍后重试或先保存为停用");
        if (missingPreset) throw new ServiceException("可用服务器尚未通过内置人车模型校验，可先保存为停用");
        if (attempted) throw new ServiceException("算力环境检查未通过，请在算力管理中检查服务器状态或先保存为停用");
        throw new ServiceException(unavailableReason());
    }

    int load(ComputeNode node) {
        try (ComputeSsh.Connection connection = ssh.open(node)) {
            String jobs = connection.execute("nvidia-smi -i " + node.getGpuIndex()
                + " --query-compute-apps=pid --format=csv,noheader,nounits", 10).trim();
            int running = jobs.isEmpty() ? 0 : 1;
            if (!shared.isShared(node)) return running;
            ComputeQueueSnapshot snapshot = queues.snapshot(node.getId());
            if (!"KNOWN".equals(snapshot.getState()) || snapshot.getWaitingCount() == null) return 100000;
            return snapshot.getWaitingCount() + (snapshot.getActivePhase() == null ? running : 1);
        } catch (IOException | ServiceException unavailable) {
            return Integer.MAX_VALUE;
        }
    }
}
