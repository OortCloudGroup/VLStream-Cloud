package com.ruoyi.vlstream.test.vlstream.cloudai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.ruoyi.common.helper.TenantContextHolder;
import com.ruoyi.oss.core.OssClient;
import com.ruoyi.oss.factory.OssFactory;
import com.ruoyi.oss.factory.OssFactory.StorageTarget;
import com.ruoyi.vlstream.test.vlstream.service.ModelArtifactObjectStore;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import javax.annotation.PreDestroy;
import javax.imageio.ImageIO;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

/** Sampled camera previews are disposable. Never share alarm object keys or block the inference loop on OSS. */
@Component
@RequiredArgsConstructor
@Slf4j
public class CloudSamplePreviews {
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;
    private final ExecutorService writer = new ThreadPoolExecutor(1, 2, 30, TimeUnit.SECONDS,
        new ArrayBlockingQueue<>(48), task -> new Thread(task, "cloud-preview-write"), new ThreadPoolExecutor.DiscardPolicy());
    private final ExecutorService cleaner = Executors.newSingleThreadExecutor(task -> new Thread(task, "cloud-preview-expire"));
    private final AtomicBoolean cleaning = new AtomicBoolean();
    private final Map<String, Boolean> submitted = new LinkedHashMap<String, Boolean>(256, .75f, true) {
        @Override protected boolean removeEldestEntry(Map.Entry<String,Boolean> e) { return size() > 512; }
    };

    @PreDestroy public void stop() { writer.shutdownNow(); cleaner.shutdownNow(); }

    static String slot(String scope, String tenant, String actor, JsonNode camera, long captured) {
        String device = camera.path("deviceRowId").asText(camera.path("grantId").asText());
        if (device.isEmpty() || captured <= 0) return "";
        return ModelArtifactObjectStore.hash(Arrays.asList(scope, tenant, scope.endsWith(":multi") ? "" : actor,
            camera.path("protocol").asText(), device, camera.path("streamId").asText(), captured / 3000).toString());
    }

    // Only a server-generated hash can be used to address a preview, including on expiry.
    private static String path(String key) {
        if (!key.matches("[a-f0-9]{64}")) throw new IllegalArgumentException();
        return "cloud-detection-previews/" + key.substring(0, 2) + "/" + key + ".jpg";
    }

    StorageTarget target() { return OssFactory.defaultTarget(); }
    OssClient client(StorageTarget target) { return OssFactory.instanceFor(target); }

    void submit(String tenant, String scope, String slot, String key, long at, byte[] image) {
        if (slot.isEmpty() || image == null || image.length == 0 || at < System.currentTimeMillis() - CloudDetectionHistory.DAY) return;
        synchronized (submitted) {
            if (submitted.put(slot, true) != null) return;
        }
        writer.execute(() -> upload(tenant, scope, slot, key, at, image));
    }

    void upload(String tenant, String scope, String slot, String key, long at, byte[] image) {
        String previous = TenantContextHolder.getTenantId();
        try {
            TenantContextHolder.setTenantId(tenant);
            byte[] jpg = thumbnail(image);
            if (jpg == null) return;
            StorageTarget target = target();
            // Persist the cleanup address BEFORE upload. A crashed writer can never orphan a successful PUT.
            int reserved = jdbc.update("UPDATE vls_cloud_detection_sample SET preview_slot=?,preview_target=?,preview_at=?"
                + " WHERE tenant_id=? AND scope=? AND sample_key=? AND preview_slot IS NULL",
                slot, json.writeValueAsString(target), at, tenant, scope, key);
            if (reserved == 0) return;
            client(target).upload(jpg, path(key), "image/jpeg");
            jdbc.update("UPDATE vls_cloud_detection_sample SET preview_ready=1 WHERE scope=? AND sample_key=? AND preview_slot=?", scope, key, slot);
        } catch (DuplicateKeyException otherWriter) {
            // Another node, model or flow already owns this camera's three-second slot.
        } catch (Exception unavailable) {
            log.warn("Sample preview unavailable ({})", unavailable.getClass().getSimpleName());
        } finally {
            restore(previous);
        }
    }

    static byte[] thumbnail(byte[] image) throws IOException {
        BufferedImage frame = ImageIO.read(new ByteArrayInputStream(image));
        if (frame == null) return null;
        double scale = Math.min(1., 176. / Math.max(frame.getWidth(), frame.getHeight()));
        int w = Math.max(1, (int)(scale * frame.getWidth())), h = Math.max(1, (int)(scale * frame.getHeight()));
        BufferedImage small = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = small.createGraphics();
        try { g.drawImage(frame, 0, 0, w, h, null); } finally { g.dispose(); }
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        ImageIO.write(small, "jpg", bytes);
        return bytes.toByteArray();
    }

    /** Read a single requested slot, after resolving the caller's flow and grant. Never expose bucket addresses. */
    byte[] read(CloudDataScope access, String slot) {
        List<Map<String,Object>> rows = jdbc.queryForList("SELECT sample_key,preview_target FROM vls_cloud_detection_sample WHERE "
            + access.where() + " AND preview_slot=? AND preview_ready=1 AND preview_at>=?",
            access.args(slot, System.currentTimeMillis() - CloudDetectionHistory.DAY));
        if (rows.size() != 1) return null;
        Map<String,Object> row = rows.get(0);
        try (InputStream in = client(storage(row)).getObjectContent(path(row.get("sample_key").toString()))) {
            byte[] buffer = new byte[32768];
            int pos = 0, length;
            while (pos < buffer.length && (length = in.read(buffer, pos, buffer.length - pos)) > 0) pos += length;
            return pos == 0 || pos == buffer.length ? null : Arrays.copyOf(buffer, pos);
        } catch (Exception unavailable) { return null; }
    }

    void expire(String scope, long cutoff) {
        if (!cleaning.compareAndSet(false, true)) return;
        cleaner.execute(() -> {
            try { clean(scope, cutoff); }
            catch (Exception e) { log.warn("Preview cleanup deferred ({})", e.getClass().getSimpleName()); }
            finally { cleaning.set(false); }
        });
    }

    void clean(String scope, long cutoff) {
        String previous = TenantContextHolder.getTenantId();
        try {
            long now = System.currentTimeMillis();
            for (int batch = 0; batch < 20; batch++) {
                List<Map<String,Object>> rows = jdbc.queryForList("SELECT id,tenant_id,preview_target,sample_key FROM vls_cloud_detection_sample"
                    + " WHERE scope=? AND preview_at<? AND preview_retry<=? ORDER BY preview_at LIMIT 200", scope, cutoff, now);
                for (Map<String,Object> row : rows) {
                    TenantContextHolder.setTenantId(row.get("tenant_id").toString());
                    try {
                        client(storage(row)).delete(path(row.get("sample_key").toString()));
                        jdbc.update("UPDATE vls_cloud_detection_sample SET preview_slot=NULL,preview_target=NULL,preview_at=NULL,preview_ready=0"
                            + " WHERE scope=? AND id=? AND preview_at<?", scope, row.get("id"), cutoff);
                    } catch (Exception failed) {
                        // Keep a deletion ticket, never the expired feedback. Retry with the same pinned storage target.
                        jdbc.update("UPDATE vls_cloud_detection_sample SET preview_retry=?,preview_ready=0,"
                            + "detail_json=CASE WHEN finished_at<? THEN '{}' ELSE detail_json END WHERE scope=? AND id=?",
                            now + 300000, cutoff, scope, row.get("id"));
                    }
                }
                if (rows.size() < 200) break;
            }
        } finally { restore(previous); }
    }

    private StorageTarget storage(Map<String,Object> row) throws IOException {
        return json.readValue((String)row.get("preview_target"), StorageTarget.class);
    }

    private static void restore(String previous) {
        if (previous == null) TenantContextHolder.clear(); else TenantContextHolder.setTenantId(previous);
    }
}
