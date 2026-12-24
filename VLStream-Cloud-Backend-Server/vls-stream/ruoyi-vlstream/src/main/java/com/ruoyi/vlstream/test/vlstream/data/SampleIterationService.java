package com.ruoyi.vlstream.test.vlstream.data;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.common.helper.LoginHelper;
import com.ruoyi.vlstream.test.vlstream.data.SampleMediaInspector.Inspection;
import com.ruoyi.vlstream.test.vlstream.data.SmartAnnotationRequests.Box;
import com.ruoyi.vlstream.test.vlstream.mapper.DataSampleMapper;
import com.ruoyi.vlstream.test.vlstream.mapper.VlsAnnotationInstanceMapper;
import com.ruoyi.vlstream.test.vlstream.pojo.entity.AnnotationImage;
import com.ruoyi.vlstream.test.vlstream.pojo.entity.AnnotationInstance;
import com.ruoyi.vlstream.test.vlstream.service.IVlsAnnotationInstanceService;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.multipart.MultipartFile;

import javax.imageio.ImageIO;
import javax.validation.constraints.*;
import java.awt.image.BufferedImage;
import java.io.*;
import java.math.BigDecimal;
import java.util.*;

import static com.ruoyi.vlstream.test.vlstream.data.DataManagementService.map;

@Service
@Slf4j
@RequiredArgsConstructor
public class SampleIterationService {
    private static final int MAX_BYTES = 25 * 1024 * 1024;
    private static final List<String> KINDS = Arrays.asList("false_positive", "false_negative", "hard");
    private final DataManagementService data;
    private final DataSampleMapper samples;
    private final VlsAnnotationInstanceMapper instances;
    private final IVlsAnnotationInstanceService annotations;
    private final SampleMediaInspector inspector;
    private final DataMediaStorage storage;
    private final ObjectMapper json;
    private final JdbcTemplate jdbc;
    private final PlatformTransactionManager transactions;

    @Data public static class ReturnRequest {
        @NotEmpty @Size(max = 500) private List<@NotNull Long> ids;
        @NotBlank private String kind;
    }
    @Data public static class AugmentRequest {
        @NotEmpty @Size(max = 50) private List<@NotNull Long> ids;
        @NotEmpty @Size(max = 10) private List<@NotBlank String> operations;
    }
    @Data public static class Review {
        @NotNull private Boolean realistic;
        @NotNull private Boolean relevant;
        @NotNull @Size(max = 300) private String note = "";
    }

    private void requireVision(Long id) {
        if (AnnotationTaskType.isAudioCode(data.project(id).getAnnotationType()))
            throw new ServiceException("音频数据集不支持图片回流、合成审核或图像增强");
    }

    public Map<String, Object> mark(Long id, ReturnRequest request) {
        requireKind(request.kind);
        return new TransactionTemplate(transactions).execute(tx -> {
            data.lockDatasetForTask(id);
            requireVision(id);
            List<AnnotationImage> selected = data.requireSelection(id, request.ids);
            int count = 0;
            for (AnnotationImage sample : selected) {
                if ("video".equals(sample.getMediaType())) throw new ServiceException("视频请先切图后再回流");
                if (!request.kind.equals(sample.getReturnKind())) {
                    sample.setReturnKind(request.kind);
                    if (samples.updateById(sample) != 1) throw new ServiceException("样本已变化，请刷新");
                    count++;
                }
            }
            if (count > 0) data.beginAnnotationEdit(id);
            return map("created", count, "skipped", selected.size() - count);
        });
    }

    private void requireKind(String kind) {
        if (!KINDS.contains(kind)) throw new ServiceException("请选择误检、漏检或难例");
    }

    public Map<String, Object> upload(Long id, String kind, MultipartFile file) throws IOException {
        requireVision(id);
        boolean synthetic = "synthetic".equals(kind);
        if (!synthetic) requireKind(kind);
        String name = DataTransferService.safeName(file.getOriginalFilename());
        if (!name.toLowerCase(Locale.ROOT).matches(".+\\.(jpg|jpeg|png)") || file.isEmpty() || file.getSize() > MAX_BYTES)
            throw new ServiceException("请上传不超过 25 MiB 的 JPG 或 PNG 图片");
        byte[] bytes = file.getBytes();
        Inspection info = inspector.inspect(name, bytes);
        String key = key(id, name.substring(name.lastIndexOf('.')).toLowerCase(Locale.ROOT));
        storage.put(key, bytes, info.getContentType());
        boolean keep = false;
        try {
            keep = Boolean.TRUE.equals(new TransactionTemplate(transactions).execute(tx -> {
                data.lockDatasetForTask(id);
                requireVision(id);
                String tenant = data.tenant();
                if (synthetic) {
                    if (jdbc.queryForObject("SELECT COUNT(*) FROM vls_synthetic_review WHERE tenant_id=? AND dataset_id=? "
                        + "AND sha256=? AND state='pending'", Integer.class, tenant, id, info.getSha256()) > 0) return false;
                    if (samples.selectCount(new QueryWrapper<AnnotationImage>().eq("tenant_id", tenant)
                        .eq("annotation_id", id).eq("content_sha256", info.getSha256())) > 0) return false;
                    jdbc.update("INSERT INTO vls_synthetic_review(id,tenant_id,dataset_id,image_name,object_key,sha256,file_size,width,height) "
                        + "VALUES(?,?,?,?,?,?,?,?,?)", UUID.randomUUID().toString(), tenant, id, name, key, info.getSha256(),
                        bytes.length, info.getWidth(), info.getHeight());
                } else {
                    Map<String, Object> saved = data.register(id, name, key, bytes.length, "样本回流", info);
                    if (Boolean.TRUE.equals(saved.get("duplicate"))) return false;
                    AnnotationImage sample = registered(id, saved);
                    sample.setReturnKind(kind);
                    update(sample);
                }
                return true;
            }));
            return map("created", keep ? 1 : 0, "skipped", keep ? 0 : 1);
        } finally {
            if (!keep) discard(key);
        }
    }

    private AnnotationImage registered(Long id, Map<String, Object> saved) {
        return data.sample(id, Long.valueOf(saved.get("id").toString()));
    }

    private void update(AnnotationImage sample) {
        if (samples.updateById(sample) != 1) throw new ServiceException("保存样本来源失败");
    }

    private String key(Long id, String suffix) {
        return "samples/" + data.tenant() + "/" + id + "/" + UUID.randomUUID() + suffix;
    }

    private void discard(String key) {
        try { storage.remove(key); }
        catch (RuntimeException ex) { log.warn("清理未入库样本失败，需核查临时对象 {}", key); }
    }

    public Map<String, Object> list(Long id, String state, int page, int size) {
        requireVision(id);
        String tenant = data.tenant();
        String filter = " FROM vls_synthetic_review WHERE tenant_id=? AND dataset_id=? AND state=?";
        Long total = jdbc.queryForObject("SELECT COUNT(*)" + filter, Long.class, tenant, id, state);
        List<Map<String, Object>> rows = jdbc.query("SELECT *" + filter + " ORDER BY created_at DESC,id DESC LIMIT ? OFFSET ?",
            (rs, index) -> {
                String url;
                try { url = storage.preview(rs.getString("object_key")); }
                catch (RuntimeException ex) { url = null; }
                return map("id", rs.getString("id"), "imageName", rs.getString("image_name"), "previewUrl", url,
                    "width", rs.getInt("width"), "height", rs.getInt("height"), "createdAt", rs.getString("created_at"),
                    "realistic", rs.getObject("realistic") == null ? null : rs.getBoolean("realistic"),
                    "relevant", rs.getObject("relevant") == null ? null : rs.getBoolean("relevant"),
                    "note", rs.getString("note"), "reviewedBy", rs.getString("reviewed_by"), "reviewedAt", rs.getString("reviewed_at"));
            }, tenant, id, state, size, (page - 1L) * size);
        return map("total", total, "records", rows);
    }

    public void review(Long id, String reviewId, Review request) throws IOException {
        requireVision(id);
        String tenant = data.tenant();
        boolean pass = request.realistic && request.relevant;
        if (!pass && request.note.trim().isEmpty()) throw new ServiceException("驳回时请填写理由");
        String condition = " WHERE tenant_id=? AND dataset_id=? AND id=? AND state='pending'";
        List<Map<String, Object>> rows = jdbc.queryForList("SELECT * FROM vls_synthetic_review" + condition, tenant, id, reviewId);
        if (rows.size() != 1) throw new ServiceException("审核记录不存在或已处理");
        Map<String, Object> row = rows.get(0);
        String name = (String) row.get("image_name"), key = (String) row.get("object_key");
        Inspection info = pass ? inspector.inspect(name, read(key)) : null;
        if (pass && !info.getSha256().equals(row.get("sha256"))) throw new ServiceException("图片内容已改变，请重新上传审核");
        new TransactionTemplate(transactions).execute(tx -> {
            data.lockDatasetForTask(id);
            requireVision(id);
            String actor = LoginHelper.getUsername();
            if (jdbc.update("UPDATE vls_synthetic_review SET state=?,realistic=?,relevant=?,note=?,reviewed_by=?,reviewed_at=NOW()" + condition,
                pass ? "approved" : "rejected", request.realistic, request.relevant, request.note.trim(), actor, tenant, id, reviewId) != 1)
                throw new ServiceException("该图片已审核，请刷新列表");
            if (pass) {
                Map<String, Object> saved = data.registerApproved(id, name, key, ((Number) row.get("file_size")).longValue(), info, reviewId);
                if (Boolean.TRUE.equals(saved.get("duplicate"))) throw new ServiceException("样本库已存在相同图片，请驳回重复项");
                AnnotationImage sample = registered(id, saved);
                sample.setQualityStatus("accepted");
                sample.setQualityReviewedBy(actor);
                sample.setQualityNote(request.note.trim());
                update(sample);
                jdbc.update("UPDATE vls_synthetic_review SET sample_id=? WHERE tenant_id=? AND dataset_id=? AND id=?",
                    sample.getId(), tenant, id, reviewId);
            }
            return null;
        });
    }

    private byte[] read(String key) throws IOException {
        try (InputStream stream = storage.read(key)) { return SmartAnnotationWorker.limited(stream, MAX_BYTES); }
    }

    private List<AnnotationInstance> labels(Long id, Long image) {
        return instances.selectList(new QueryWrapper<AnnotationInstance>().eq("tenant_id", data.tenant())
            .eq("annotation_id", id).eq("image_id", image).orderByAsc("id"));
    }

    private static final class Variant {
        String name, key, operation, origin;
        Inspection info;
        int size;
        List<Box> boxes;
    }

    public Map<String, Object> augment(Long id, AugmentRequest request) throws IOException {
        Set<String> operations = new LinkedHashSet<>(request.operations);
        if (!SampleTransform.OPERATIONS.containsAll(operations) || operations.size() * request.ids.size() > 50)
            throw new ServiceException("增强操作无效或超过每批 50 张的上限");
        requireVision(id);
        String kind = data.project(id).getAnnotationType();
        List<AnnotationImage> sources = data.requireSelection(id, request.ids);
        Map<Long, String> revisions = new HashMap<>();
        Map<Long, String> hashes = new HashMap<>();
        List<Variant> variants = new ArrayList<>();
        Set<String> unused = new HashSet<>();
        try {
            long maskBytes = 0;
            for (AnnotationImage source : sources) {
                List<AnnotationInstance> own = labels(id, source.getId());
                revisions.put(source.getId(), revision(source, own));
                byte[] input = read(source.getLocalPath());
                Inspection info = inspector.inspect(source.getOriginalName(), input);
                if (!"image".equals(info.getMediaType()) || (DataManagementService.hasText(source.getContentSha256())
                    && !source.getContentSha256().equals(info.getSha256()))) throw new ServiceException("原图已改变，请重新检查样本");
                if ((source.getMediaWidth() != null && source.getMediaWidth() > 0 && source.getMediaWidth() != info.getWidth())
                    || (source.getMediaHeight() != null && source.getMediaHeight() > 0 && source.getMediaHeight() != info.getHeight()))
                    throw new ServiceException("原图尺寸已改变，请重新检查标注");
                hashes.put(source.getId(), info.getSha256());
                List<Box> boxes = readTargets(kind, own, info);
                AnnotationPayloads.validate(kind, boxes, info.getWidth(), info.getHeight());
                BufferedImage image = ImageIO.read(new ByteArrayInputStream(input));
                for (String operation : operations) {
                    SampleTransform transform = new SampleTransform(operation, image.getWidth(), image.getHeight());
                    Variant variant = new Variant();
                    variant.boxes = transform.apply(kind, boxes);
                    if (variant.boxes.isEmpty()) continue;
                    for (Box box : variant.boxes) if (box.getMaskData() != null) maskBytes += box.getMaskData().length();
                    if (maskBytes > 64 * 1024 * 1024) throw new ServiceException("增强掩膜数据量过大，请分批生成");
                    variant.operation = operation;
                    variant.origin = info.getSha256();
                    variant.name = source.getId() + "-" + operation + ".png";
                    variant.key = key(id, ".png");
                    ByteArrayOutputStream output = new ByteArrayOutputStream();
                    ImageIO.write(transform.apply(image), "png", output);
                    byte[] bytes = output.toByteArray();
                    variant.info = inspector.inspect(variant.name, bytes);
                    variant.size = bytes.length;
                    unused.add(variant.key);
                    storage.put(variant.key, bytes, "image/png");
                    variants.add(variant);
                }
            }
            // No object I/O while holding the dataset lock. Recheck all inputs before committing the batch.
            Set<String> kept = new TransactionTemplate(transactions).execute(tx -> {
                data.lockDatasetForTask(id);
                requireVision(id);
                if (!kind.equals(data.project(id).getAnnotationType())) throw new ServiceException("标注类型已变更");
                for (AnnotationImage source : data.requireSelection(id, request.ids)) {
                    if (!revision(source, labels(id, source.getId())).equals(revisions.get(source.getId())))
                        throw new ServiceException("原图或标注已变化，请重新生成");
                    if (!DataManagementService.hasText(source.getContentSha256())) {
                        source.setContentSha256(hashes.get(source.getId()));
                        update(source);
                    }
                }
                Set<String> keys = new HashSet<>();
                for (Variant variant : variants) {
                    Map<String, Object> saved = data.register(id, variant.name, variant.key, variant.size, "常规增强", variant.info);
                    if (Boolean.TRUE.equals(saved.get("duplicate"))) continue;
                    AnnotationImage sample = registered(id, saved);
                    sample.setOriginSha256(variant.origin);
                    sample.setAugmentation(variant.operation);
                    if (DatasetPartitioner.usable(sample)) sample.setDatasetSplit("train");
                    update(sample);
                    List<AnnotationInstance> generated = new ArrayList<>();
                    for (Box box : variant.boxes) {
                        AnnotationInstance instance = new AnnotationInstance();
                        instance.setLabelId(box.getLabelId());
                        instance.setAnnotationType(AnnotationPayloads.geometry(kind));
                        instance.setAnnotationData(data.writeJson(AnnotationPayloads.content(kind, box)));
                        instance.setConfidence(box.getConfidence() == null ? BigDecimal.ONE : BigDecimal.valueOf(box.getConfidence()));
                        instance.setVerified(1);
                        generated.add(instance);
                    }
                    if (!annotations.batchSaveAnnotations(id, sample.getId(), generated)) throw new ServiceException("增强标注保存失败");
                    keys.add(variant.key);
                }
                return keys;
            });
            unused.removeAll(kept);
            return map("created", kept.size(), "skipped", operations.size() * sources.size() - kept.size());
        } finally {
            unused.forEach(this::discard);
        }
    }

    private List<Box> readTargets(String kind, List<AnnotationInstance> own, Inspection info) {
        if (!"object_detection".equals(kind)) return AnnotationPayloads.read(kind, own, json);
        // Resolve legacy circles and normalized coordinates exactly as the training exporter does.
        YoloDatasetWriter writer = new YoloDatasetWriter(json);
        List<Box> boxes = new ArrayList<>();
        for (AnnotationInstance item : own) {
            double[] raw = writer.box(item, info.getWidth(), info.getHeight());
            double[] clipped = YoloDatasetWriter.intersect(raw[0], raw[1], raw[2], raw[3], info.getWidth(), info.getHeight());
            Box box = new Box();
            box.setLabelId(item.getLabelId());
            if (item.getConfidence() != null) box.setConfidence(item.getConfidence().doubleValue());
            box.setX(clipped[0]); box.setY(clipped[1]); box.setWidth(clipped[2]); box.setHeight(clipped[3]);
            boxes.add(box);
        }
        return boxes;
    }

    private String revision(AnnotationImage image, List<AnnotationInstance> own) {
        if (!DatasetPartitioner.usable(image) || "val".equals(image.getDatasetSplit()) || own.isEmpty()
            || image.getAugmentation() != null)
            throw new ServiceException("请选择有标注的原始图片，验证集、增强图、低质量或剔除样本不可增强");
        return DatasetAnnotationEditor.revision(image, own);
    }

    public List<Map<String, Object>> stats(Long id) {
        requireVision(id);
        return jdbc.query("SELECT return_kind,COUNT(*) total,SUM(marked) annotated,"
            + "SUM(CASE WHEN quality_status NOT IN ('low','excluded') THEN marked ELSE 0 END) usable,"
            + "SUM(quality_status='accepted') accepted,SUM(quality_status='pending') pending,"
            + "SUM(quality_status='low') low_count,SUM(quality_status='excluded') excluded_count FROM "
            + "(SELECT s.return_kind,s.quality_status,EXISTS(SELECT 1 FROM vls_annotation_instance a "
            + "WHERE a.tenant_id=s.tenant_id AND a.annotation_id=s.annotation_id AND a.image_id=s.id AND a.is_deleted=0) marked "
            + "FROM vls_annotation_image s WHERE tenant_id=? AND annotation_id=? AND is_deleted=0 AND return_kind IS NOT NULL) q GROUP BY return_kind",
            (rs, i) -> map("kind", rs.getString("return_kind"), "total", rs.getInt("total"), "annotated", rs.getInt("annotated"),
                "usable", rs.getInt("usable"), "accepted", rs.getInt("accepted"), "pending", rs.getInt("pending"),
                "low", rs.getInt("low_count"), "excluded", rs.getInt("excluded_count")), data.tenant(), id);
    }
}
