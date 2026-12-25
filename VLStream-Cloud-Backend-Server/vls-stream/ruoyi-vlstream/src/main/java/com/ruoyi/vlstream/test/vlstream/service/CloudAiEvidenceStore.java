package com.ruoyi.vlstream.test.vlstream.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.ruoyi.common.helper.TenantContextHolder;
import com.ruoyi.oss.core.OssClient;
import com.ruoyi.oss.factory.OssFactory;
import com.ruoyi.vlstream.test.vlstream.mapper.VlsDeviceMediaUploadMapper;
import com.ruoyi.vlstream.test.vlstream.pojo.entity.DeviceMediaUpload;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.function.BiConsumer;
import org.apache.commons.codec.digest.DigestUtils;

/** Verified worker evidence uses the same private media store/view contract as active safety. */
@Service
@RequiredArgsConstructor
public class CloudAiEvidenceStore {
    private final VlsDeviceMediaUploadMapper media;

    public String archive(Path local, String runId, String eventId, String role, String deviceId, long expectedSize, String expectedSha) throws IOException {
        if (!Arrays.asList("original", "annotated", "video").contains(role)) throw new IOException("Invalid evidence role");
        String type = "video".equals(role) ? "video/mp4" : "image/jpeg";
        long maximum = "video".equals(role) ? 256L * 1024 * 1024 : 16L * 1024 * 1024;
        return archiveFile(local, runId, eventId, role, deviceId, expectedSize, expectedSha, type, maximum, "cloud-ai:");
    }

    public String archiveAudio(Path local, String ruleId, String eventId, String deviceId, long expectedSize, String expectedSha) throws IOException {
        if (!ruleId.matches("[a-f0-9-]{36}") || !eventId.matches("[a-f0-9-]{36}")) throw new IOException("Invalid audio identity");
        return archiveFile(local, ruleId, eventId, "audio", deviceId, expectedSize, expectedSha, "audio/wav", 16L * 1024 * 1024, "audio-monitor:");
    }

    private String archiveFile(Path local, String runId, String eventId, String role, String deviceId, long expectedSize,
                               String expectedSha, String type, long maximum, String prefix) throws IOException {
        if (expectedSize < 1 || expectedSize > maximum || Files.size(local) != expectedSize || expectedSha == null || !expectedSha.matches("[a-f0-9]{64}")) throw new IOException("Evidence size is invalid");
        try (InputStream input = Files.newInputStream(local)) { if (!expectedSha.equals(ModelArtifactObjectStore.digest(input))) throw new IOException("Evidence checksum mismatch"); }
        return store(runId, eventId, role, deviceId, expectedSize, expectedSha, type, maximum, prefix + eventId,
            (client, key) -> client.uploadFile(local.toFile(), key, type));
    }

    public String archiveHosting(byte[] jpeg, String ticket, String deviceId, boolean previous) throws IOException {
        VlsAssistantHistory.checkId(ticket);
        if (jpeg == null || jpeg.length == 0 || jpeg.length > 786432) throw new IOException("Invalid frame");
        return store("video-square", ticket, previous ? "previous" : "current", deviceId,
            jpeg.length, DigestUtils.sha256Hex(jpeg), "image/jpeg", 786432L, "video-square:" + ticket,
            (client, key) -> client.upload(jpeg, key, "image/jpeg"));
    }

    private String store(String runId, String eventId, String role, String deviceId, long expectedSize,
                         String expectedSha, String type, long maximum, String message,
                         BiConsumer<OssClient, String> upload) throws IOException {
        String tenant = ModelArtifactObjectStore.tenant();
        String id = UUID.nameUUIDFromBytes((tenant + "\n" + eventId + "\n" + role).getBytes(StandardCharsets.UTF_8)).toString();
        DeviceMediaUpload existing = media.selectOne(new LambdaQueryWrapper<DeviceMediaUpload>().eq(DeviceMediaUpload::getTenantId, tenant).eq(DeviceMediaUpload::getMediaId, id));
        if (existing != null) {
            if (!expectedSha.equals(existing.getSha256()) || !deviceId.equals(existing.getDeviceId()) || !message.equals(existing.getBoundEventMessageId())) throw new IOException("Evidence identity changed");
            return id;
        }
        OssClient client = OssFactory.instance();
        boolean audio = DeviceMediaUploadService.isAudioType(type);
        String fileName = role + (audio ? ".wav" : "video".equals(role) ? ".mp4" : ".jpg");
        String object = (audio ? "audio-monitor/" : "cloud-ai/") + ModelArtifactObjectStore.hash(tenant) + "/" + runId + "/" + eventId + "/" + fileName;
        upload.accept(client, object);
        DeviceMediaUpload row = new DeviceMediaUpload(); row.setTenantId(tenant); row.setMediaId(id); row.setDeviceId(deviceId);
        row.setOssConfigKey(client.getConfigKey()); row.setObjectKey(object); row.setFileName(fileName);
        row.setContentType(type); row.setFileSize(expectedSize); row.setSha256(expectedSha);
        row.setUploadStatus("BOUND"); row.setBoundEventMessageId(message);
        row.setCreateTime(new Date()); row.setUpdateTime(new Date()); row.setExpiresAt(new Date());
        if (client.getObjectMetadata(object).getContentLength() != expectedSize) throw new IOException("Stored evidence length mismatch");
        DeviceEventMediaInspector.validate(client, row, maximum);
        try { if (media.insert(row) != 1) throw new IOException("Media was not registered"); }
        catch (org.springframework.dao.DuplicateKeyException duplicate) {
            existing = media.selectOne(new LambdaQueryWrapper<DeviceMediaUpload>().eq(DeviceMediaUpload::getTenantId, tenant).eq(DeviceMediaUpload::getMediaId, id));
            if (existing == null || !expectedSha.equals(existing.getSha256()) || !deviceId.equals(existing.getDeviceId())
                    || !message.equals(existing.getBoundEventMessageId())) throw duplicate;
        }
        return id;
    }
}
