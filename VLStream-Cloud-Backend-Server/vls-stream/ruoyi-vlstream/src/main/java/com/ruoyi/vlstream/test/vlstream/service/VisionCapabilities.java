/* SPDX-License-Identifier: MIT */
package com.ruoyi.vlstream.test.vlstream.service;

import com.ruoyi.common.helper.TenantContextHolder;
import com.ruoyi.vlstream.test.vlstream.pojo.entity.LlmProvider;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import javax.annotation.PreDestroy;
import java.util.concurrent.*;

@Service
@Slf4j
@RequiredArgsConstructor
public class VisionCapabilities {
    private final JdbcTemplate jdbc;
    private final OpenAiVisionClient client;
    private final ThreadPoolExecutor checks = new ThreadPoolExecutor(2, 2, 30, TimeUnit.SECONDS,
        new ArrayBlockingQueue<>(32), task -> {
            Thread thread = new Thread(task, "vision-capability");
            thread.setDaemon(true);
            return thread;
        });
    private final java.util.Set<String> scheduled = ConcurrentHashMap.newKeySet();

    static String signature(LlmProvider p) {
        return ModelArtifactObjectStore.hash(p.getBaseUrl() + "\n" + p.getModelName() + "\n" + p.getApiKeyCiphertext());
    }

    public static String mode(LlmProvider p) {
        if (p == null) return "UNKNOWN";
        if (p.isVisionProvider()) return "VIDEO";
        if (JevDecisionClient.supports(p)) return "JEV";
        if (p.getVisualSignature() != null && p.getVisualSignature().equals(signature(p)))
            return StringUtils.defaultIfEmpty(p.getVisualInput(), "UNKNOWN");
        return OpenAiVisionClient.knownImageModel(p) ? "FRAMES" : "UNKNOWN";
    }

    public static boolean supported(String mode) {
        return "VIDEO".equals(mode) || "FRAMES".equals(mode);
    }

    public void inspect(LlmProvider p) {
        String mode = mode(p);
        p.setMediaCapability(mode);
        if ("JEV".equals(mode) || supported(mode) || p.getId() == null || StringUtils.isBlank(p.getTenantId())
                || !Boolean.TRUE.equals(p.getEnabled()) || Boolean.FALSE.equals(p.getAuthorized())
                || StringUtils.isBlank(p.getApiKeyCiphertext())) return;
        long ttl = "PENDING".equals(mode) ? 180000L : "RETRY".equals(mode) ? 3600000L : 86400000L;
        if (!"UNKNOWN".equals(mode) && p.getVisualCheckedAt() != null &&
                System.currentTimeMillis() - p.getVisualCheckedAt() < ttl) return;
        String key = p.getTenantId() + ":" + p.getId();
        if (!scheduled.add(key)) return;
        LlmProvider snapshot = new LlmProvider();
        org.springframework.beans.BeanUtils.copyProperties(p, snapshot);
        try {
            checks.execute(() -> {
                try {
                    TenantContextHolder.setTenantId(snapshot.getTenantId());
                    detect(snapshot, ttl);
                } catch (Exception ignored) {
                    log.warn("Visual capability check deferred for provider {}", snapshot.getId());
                } finally {
                    scheduled.remove(key);
                    TenantContextHolder.clear();
                }
            });
        } catch (RejectedExecutionException busy) {
            scheduled.remove(key);
        }
    }

    private void detect(LlmProvider p, long ttl) {
        long now = System.currentTimeMillis();
        String signature = signature(p);
        // Claim once across nodes and never attach a late result to changed credentials or a different model.
        String current = " WHERE id=? AND tenant_id=? AND enabled=1 AND is_deleted=0 AND BINARY base_url=?"
            + " AND BINARY model_name=? AND BINARY api_key_ciphertext=?";
        if (jdbc.update("UPDATE vls_llm_provider SET visual_input='PENDING',visual_signature=?,visual_checked_at=?" + current
                + " AND (visual_signature IS NULL OR visual_signature<>? OR (visual_input IN ('PENDING','NONE','RETRY')"
                + " AND visual_checked_at<=? AND visual_input=?))",
                signature, now, p.getId(), p.getTenantId(), p.getBaseUrl(), p.getModelName(), p.getApiKeyCiphertext(),
                signature, now-ttl, p.getVisualInput()) != 1) return;
        String result = "RETRY";
        try { result = client.detectMedia(p); }
        finally {
            jdbc.update("UPDATE vls_llm_provider SET visual_input=?,visual_checked_at=?" + current
                + " AND visual_signature=? AND visual_checked_at=? AND visual_input='PENDING'",
                result, System.currentTimeMillis(), p.getId(), p.getTenantId(), p.getBaseUrl(), p.getModelName(),
                p.getApiKeyCiphertext(), signature, now);
        }
    }

    @PreDestroy public void stop() { checks.shutdownNow(); }
}
