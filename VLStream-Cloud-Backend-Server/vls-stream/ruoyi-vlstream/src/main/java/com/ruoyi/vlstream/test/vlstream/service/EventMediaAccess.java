package com.ruoyi.vlstream.test.vlstream.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.common.helper.TenantContextHolder;
import com.ruoyi.oss.core.OssClient;
import com.ruoyi.oss.factory.OssFactory;
import com.ruoyi.vlstream.test.vlstream.mapper.VlsDeviceMediaUploadMapper;
import com.ruoyi.vlstream.test.vlstream.pojo.entity.DeviceMediaUpload;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.redisson.api.RBucket;
import org.redisson.api.RedissonClient;
import org.redisson.client.codec.StringCodec;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpRange;
import org.springframework.stereotype.Service;
import org.springframework.util.StreamUtils;

import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

/** Short-lived reads for private event objects when browsers cannot reach the S3 endpoint. */
@Slf4j
@Service
@RequiredArgsConstructor
public class EventMediaAccess {
    private static final int CHUNK_BYTES = 2 * 1024 * 1024;
    private final RedissonClient redis;
    private final ObjectMapper json;
    private final VlsDeviceMediaUploadMapper mapper;

    @Data
    static class Grant {
        private String tenantId, mediaId, messageId, sha256, configKey, objectKey, contentType;
        private long size;
        private boolean download;

        static Grant from(DeviceMediaUpload media, boolean download) {
            if (media == null || !"BOUND".equals(media.getUploadStatus())
                || StringUtils.isAnyBlank(media.getTenantId(), media.getMediaId(), media.getBoundEventMessageId(),
                    media.getOssConfigKey(), media.getObjectKey(), media.getSha256())
                || media.getFileSize() == null || media.getFileSize() <= 0) return null;
            String type = media.getContentType();
            if (!DeviceMediaUploadService.isSupportedImageType(type) && !DeviceMediaUploadService.isVideoType(type)
                && !DeviceMediaUploadService.isAudioType(type)) return null;
            Grant grant = new Grant();
            grant.tenantId = media.getTenantId();
            grant.mediaId = media.getMediaId();
            grant.messageId = media.getBoundEventMessageId();
            grant.sha256 = media.getSha256();
            grant.configKey = media.getOssConfigKey();
            grant.objectKey = DeviceMediaUploadService.isVideoType(type)
                ? DeviceMediaUploadService.verifiedVideoKey(media) : media.getObjectKey();
            grant.contentType = type;
            grant.size = media.getFileSize();
            grant.download = download;
            return grant;
        }
    }

    private RBucket<String> ticket(String id) {
        return redis.getBucket("vls:event:media:view:" + id, StringCodec.INSTANCE);
    }

    // Called only after the normal event or media permission check. The client never supplies a storage key.
    String issue(String baseUrl, DeviceMediaUpload media, int seconds, boolean download) {
        URI base = URI.create(baseUrl.trim());
        if (base.getHost() == null || base.getUserInfo() != null || base.getQuery() != null || base.getFragment() != null
            || !("https".equalsIgnoreCase(base.getScheme()) || "http".equalsIgnoreCase(base.getScheme()))) {
            throw new ServiceException("事件媒体访问入口配置无效");
        }
        Grant grant = Grant.from(media, download);
        if (grant == null) throw new ServiceException("事件媒体不存在或尚未绑定");
        String id = UUID.randomUUID().toString().replace("-", "");
        try {
            ticket(id).set(json.writeValueAsString(grant), Math.min(3600, Math.max(60, seconds)), TimeUnit.SECONDS);
        } catch (JsonProcessingException invalid) {
            throw new ServiceException("无法生成事件媒体访问凭证");
        }
        return base.toString().replaceAll("/+$", "") + "/vlsDeviceMedia/public/content?ticket=" + id;
    }

    public void serve(String id, HttpServletRequest request, HttpServletResponse response) throws IOException {
        response.setHeader(HttpHeaders.CACHE_CONTROL, "private, no-store");
        response.setHeader("X-Content-Type-Options", "nosniff");
        String previous = TenantContextHolder.getTenantId();
        try {
            String value = id != null && id.matches("[0-9a-f]{32}") ? ticket(id).get() : null;
            if (value == null) {
                response.setStatus(HttpServletResponse.SC_NOT_FOUND);
                return;
            }
            Grant grant = json.readValue(value, Grant.class);
            if (StringUtils.isBlank(grant.tenantId) || (StringUtils.isNotBlank(previous) && !previous.equals(grant.tenantId))) {
                response.setStatus(HttpServletResponse.SC_NOT_FOUND);
                return;
            }
            TenantContextHolder.setTenantId(grant.tenantId);
            DeviceMediaUpload bound = mapper.selectOne(new LambdaQueryWrapper<DeviceMediaUpload>()
                .eq(DeviceMediaUpload::getTenantId, grant.tenantId).eq(DeviceMediaUpload::getMediaId, grant.mediaId));
            if (!grant.equals(Grant.from(bound, grant.download))) {
                response.setStatus(HttpServletResponse.SC_NOT_FOUND);
                return;
            }
            write(grant, request, response);
        } catch (RuntimeException | IOException failure) {
            if (!response.isCommitted()) {
                response.reset();
                response.setHeader(HttpHeaders.CACHE_CONTROL, "private, no-store");
                response.setStatus(HttpServletResponse.SC_BAD_GATEWAY);
                log.warn("Event media read failed ({})", failure.getClass().getSimpleName());
            } else if (failure instanceof IOException) {
                throw (IOException) failure;
            }
        } finally {
            if (previous == null) TenantContextHolder.clear();
            else TenantContextHolder.setTenantId(previous);
        }
    }

    OssClient storage(String configKey) {
        return OssFactory.instance(configKey);
    }

    private void write(Grant grant, HttpServletRequest request, HttpServletResponse response) throws IOException {
        long start = 0, end = grant.size - 1;
        response.setHeader(HttpHeaders.ACCEPT_RANGES, "bytes");
        String range = request.getHeader(HttpHeaders.RANGE);
        if (StringUtils.isNotBlank(range)) {
            try {
                List<HttpRange> ranges = HttpRange.parseRanges(range);
                if (ranges.size() != 1) throw new IllegalArgumentException();
                start = ranges.get(0).getRangeStart(grant.size);
                end = ranges.get(0).getRangeEnd(grant.size);
                if (start < 0 || start > end || start >= grant.size) throw new IllegalArgumentException();
            } catch (IllegalArgumentException invalid) {
                response.setHeader(HttpHeaders.CONTENT_RANGE, "bytes */" + grant.size);
                response.setStatus(HttpServletResponse.SC_REQUESTED_RANGE_NOT_SATISFIABLE);
                return;
            }
            // Bound open-ended browser reads so seeking never buffers the entire recording at the gateway.
            if (range.trim().endsWith("-")) end = Math.min(end, start + CHUNK_BYTES - 1);
            response.setStatus(HttpServletResponse.SC_PARTIAL_CONTENT);
            response.setHeader(HttpHeaders.CONTENT_RANGE, "bytes " + start + "-" + end + "/" + grant.size);
        }
        response.setContentType(grant.contentType);
        response.setContentLengthLong(end - start + 1);
        if (grant.download) response.setHeader(HttpHeaders.CONTENT_DISPOSITION,
            DeviceMediaUploadService.isVideoType(grant.contentType) ? "attachment; filename=\"event.mp4\"" : "attachment");
        if ("HEAD".equals(request.getMethod())) return;
        try (InputStream in = storage(grant.configKey).getObjectContent(grant.objectKey, start, end)) {
            StreamUtils.copy(in, response.getOutputStream());
        }
    }
}
