package com.ruoyi.vlstream.test.vlstream.data;

import com.ruoyi.common.exception.ServiceException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.apache.commons.codec.binary.Hex;
import org.apache.commons.codec.digest.DigestUtils;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

/** Publishes a portable frozen version to object storage without connecting to a compute host. */
@Service
@RequiredArgsConstructor
@Slf4j
public class DataTrainingPublisher {
    private final DataManagementService data;
    private final TrainingDatasetArtifactService artifacts;
    private final DatasetGenerationPreflight preflight;

    public boolean publish(Long projectId) {
        DatasetGenerationReport report = generate(projectId);
        if ("BLOCKED".equals(report.getStatus())) throw new ServiceException("数据集检查发现" + report.getErrors().size() + "项问题，请从算法标注页生成并查看问题清单");
        return "READY".equals(report.getStatus());
    }

    public DatasetGenerationReport generate(Long projectId) {
        DatasetGenerationReport report;
        try {
            DatasetSnapshot snapshot = data.snapshotForVersion(projectId);
            DatasetGenerationPreflight.requireVision(snapshot);
            report = preflight.check(projectId, snapshot);
            if ("BLOCKED".equals(report.getStatus())) return report;
            return publishChecked(projectId, report);
        } catch (IOException e) {
            log.error("训练数据包生成失败 datasetId={}", projectId, e);
            throw new ServiceException("训练数据包保存失败，请检查 MinIO 与样本内容；原有已生成版本未覆盖");
        }
    }

    DatasetGenerationReport checkCurrent(Long projectId, boolean generateIfReady, String expectedFingerprint) throws IOException {
        DatasetSnapshot snapshot = data.snapshotForVersion(projectId);
        DatasetGenerationPreflight.requireVision(snapshot);
        DatasetGenerationReport report;
        try {
            report = preflight.check(projectId, snapshot);
        } catch (ServiceException validation) {
            report = new DatasetGenerationReport();
            report.setDatasetId(projectId.toString());
            report.setStatus("BLOCKED");
            report.setMessage(validation.getMessage());
            return report;
        }
        if ("BLOCKED".equals(report.getStatus())) return report;
        MessageDigest digest = DigestUtils.getSha256Digest();
        digest.update(DigestUtils.sha256(report.getOriginalJson()));
        // Old samples can have no persisted hash until the preflight reads their actual bytes.
        report.getPrepared().getSamples().forEach(sample -> digest.update((sample.getId() + ":" +
            sample.getContentSha256() + ":" + sample.getDatasetSplit() + "\n").getBytes(StandardCharsets.UTF_8)));
        report.setCheckedFingerprint(Hex.encodeHexString(digest.digest()));
        if (expectedFingerprint != null) {
            if (!expectedFingerprint.equals(report.getCheckedFingerprint())) throw new ServiceException("数据集自上次检查后已变化，请重新检查并确认");
            return publishChecked(projectId, report);
        }
        if (generateIfReady && !report.isRepartitioned() && report.getCorrections().isEmpty()) return publishChecked(projectId, report);
        return report;
    }

    private DatasetGenerationReport publishChecked(Long projectId, DatasetGenerationReport report) throws IOException {
        DatasetVersion version = data.savePreparedTrainingVersion(projectId, report);
        TrainingDatasetArtifact artifact = artifacts.ensure(projectId, version);
        data.recordPublishedDataset(projectId, version.getId(), artifact.getReference());
        report.setStatus("READY");
        report.setReference(artifact.getReference());
        report.setVersionId(version.getId().toString());
        return report;
    }
}
