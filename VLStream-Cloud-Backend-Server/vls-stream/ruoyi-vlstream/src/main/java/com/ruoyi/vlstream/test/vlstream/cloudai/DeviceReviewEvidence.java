package com.ruoyi.vlstream.test.vlstream.cloudai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.common.helper.TenantContextHolder;
import com.ruoyi.vlstream.test.vlstream.mapper.LlmReviewTaskMapper;
import com.ruoyi.vlstream.test.vlstream.pojo.entity.LlmReviewTask;
import com.ruoyi.vlstream.test.vlstream.service.DeviceMediaUploadService;
import com.ruoyi.vlstream.test.vlstream.service.VisionWindow;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.*;
import java.util.*;

/** Never open a new live stream for a historical device alarm. Only read that report's bound media. */
@Service
@RequiredArgsConstructor
class DeviceReviewEvidence {
    private final DeviceMediaUploadService media;
    private final LlmReviewTaskMapper tasks;
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;

    @lombok.Value
    static class Window {
        List<byte[]> frames;
        byte[] video;
    }

    byte[] forGpu(long taskId, String runId) throws IOException {
        String tenant = TenantContextHolder.getTenantId();
        LlmReviewTask task = tasks.selectById(taskId);
        if (task == null || !task.getTenantId().equals(tenant) || !task.getReviewStatus().startsWith("FLOW_")
                || !Integer.valueOf(1).equals(jdbc.queryForObject("SELECT COUNT(*) FROM vls_device_review_execution"
                    + " WHERE tenant_id=? AND task_id=? AND small_run_id=? AND phase<>'DONE'", Integer.class,
                    tenant, taskId, runId))) throw new IOException("REVIEW_NO_LONGER_ACTIVE");
        try {
            List<byte[]> selected = load(task, "JEV").getFrames();
            return selected.get(selected.size() - 1);
        } catch (Exception e) { throw new IOException("REVIEW_FRAME_UNAVAILABLE"); }
    }

    Window load(LlmReviewTask task, String inputMode) throws Exception {
        if (!task.getTenantId().equals(TenantContextHolder.getTenantId())) throw new ServiceException("复核证据租户不匹配");
        JsonNode event = json.readTree(task.getEventPayloadJson());
        String videoId = event.path("deviceVideoId").asText("");
        boolean videoOnly = task.getMediaId().equals(videoId);
        if (!videoId.isEmpty() && (videoOnly || !"JEV".equals(inputMode))) {
            try (InputStream in = media.readBoundVideo(videoId, task.getTenantId(), task.getDeviceId(), task.getSourceMessageId());
                    VisionWindow window = new VisionWindow()) {
                window.recorded(in, -1);
                return new Window(window.frames(), "VIDEO".equals(inputMode) ? window.clip() : null);
            }
        }
        byte[] original = media.readBoundImage(task.getMediaId(), task.getTenantId(), task.getDeviceId(),
            task.getSourceMessageId(), 10 * 1024 * 1024);
        return new Window(Collections.singletonList(jpeg(original)), null);
    }

    static byte[] jpeg(byte[] bytes) throws IOException {
        if (bytes == null || bytes.length < 3) throw new IOException("EMPTY_REVIEW_FRAME");
        if (bytes[0] == -1 && bytes[1] == (byte)0xd8 && bytes[2] == -1 && bytes.length <= 8 * 1024 * 1024) return bytes;
        BufferedImage source = ImageIO.read(new ByteArrayInputStream(bytes));
        if (source == null) throw new IOException("UNSUPPORTED_REVIEW_FRAME");
        double ratio = Math.min(1.0, 1920.0 / Math.max(source.getWidth(), source.getHeight()));
        BufferedImage target = new BufferedImage(Math.max(1, (int)(source.getWidth() * ratio)),
            Math.max(1, (int)(source.getHeight() * ratio)), BufferedImage.TYPE_INT_RGB);
        java.awt.Graphics2D g = target.createGraphics();
        try { g.drawImage(source, 0, 0, target.getWidth(), target.getHeight(), null); }
        finally { g.dispose(); }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        if (!ImageIO.write(target, "jpeg", out)) throw new IOException("REVIEW_FRAME_ENCODING_FAILED");
        return out.toByteArray();
    }
}
