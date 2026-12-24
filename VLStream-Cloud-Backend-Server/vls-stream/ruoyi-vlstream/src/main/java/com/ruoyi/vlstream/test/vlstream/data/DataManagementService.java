package com.ruoyi.vlstream.test.vlstream.data;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.common.helper.LoginHelper;
import com.ruoyi.common.helper.TenantContextHolder;
import com.ruoyi.vlstream.test.vlstream.enums.AlgorithmAnnotationStatusEnum;
import com.ruoyi.vlstream.test.vlstream.mapper.*;
import com.ruoyi.vlstream.test.vlstream.pojo.entity.*;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;

/** All project/sample/version access is explicitly scoped to the trusted tenant context. */
@Service
@RequiredArgsConstructor
public class DataManagementService {
    private static final int MAX_VERSION_SAMPLES = 100_000;
    private static final int SAMPLE_QUERY_BATCH_SIZE = 500;
    private static final String HAS_ANNOTATION = "EXISTS (SELECT 1 FROM vls_annotation_instance ai WHERE ai.image_id = vls_annotation_image.id "
        + "AND ai.annotation_id = vls_annotation_image.annotation_id AND ai.tenant_id = {0} AND ai.is_deleted = 0)";
    private final VlsAlgorithmAnnotationMapper projects;
    private final DataSampleMapper samples;
    private final VlsAnnotationLabelMapper labels;
    private final VlsAnnotationInstanceMapper instances;
    private final DatasetVersionMapper versions;
    private final ObjectMapper json;
    private final DataMediaStorage storage;

    public String tenant() {
        String tenant = TenantContextHolder.getTenantId();
        if (tenant == null || tenant.trim().isEmpty()) throw new ServiceException("缺少可信租户上下文，请重新登录");
        return tenant;
    }

    public IPage<AlgorithmAnnotation> projects(String keyword, int page, int size, boolean generatedOnly, boolean includeGeneratedStatus) {
        return projects(keyword, page, size, generatedOnly, includeGeneratedStatus, false);
    }

    public IPage<AlgorithmAnnotation> projects(String keyword, int page, int size, boolean generatedOnly,
                                                boolean includeGeneratedStatus, boolean includeLlmAnnotationStatus) {
        QueryWrapper<AlgorithmAnnotation> query = generatedOnly ? generatedProjects() : new QueryWrapper<AlgorithmAnnotation>().eq("tenant_id", tenant());
        if (hasText(keyword)) query.and(q -> q.like("annotation_name", keyword).or().like("project_code", keyword));
        IPage<AlgorithmAnnotation> result = projects.selectPage(new Page<>(Math.max(1, page), Math.max(1, Math.min(100, size))), query.orderByDesc("id"));
        if (includeGeneratedStatus && !result.getRecords().isEmpty()) {
            List<Long> ids = result.getRecords().stream().map(AlgorithmAnnotation::getId).collect(Collectors.toList());
            Set<Long> generatedIds = projects.selectList(generatedProjects().select("id").in("id", ids)).stream()
                .map(AlgorithmAnnotation::getId).collect(Collectors.toSet());
            result.getRecords().forEach(project -> project.setDatasetGenerated(generatedIds.contains(project.getId())));
        }
        if (includeLlmAnnotationStatus) {
            setLlmAnnotationStatuses(result.getRecords());
        }
        return result;
    }

    private void setLlmAnnotationStatuses(List<AlgorithmAnnotation> page) {
        Set<String> types = Arrays.stream(AnnotationTaskType.values()).filter(AnnotationTaskType::isVision).map(AnnotationTaskType::getCode).collect(Collectors.toSet());
        Set<Long> supported = page.stream().filter(project -> types.contains(project.getAnnotationType()))
            .map(AlgorithmAnnotation::getId).collect(Collectors.toSet());
        Set<Long> labeled = annotationEligibleProjects(supported,
            "EXISTS (SELECT 1 FROM vls_annotation_label l WHERE l.annotation_id = vls_algorithm_annotation.id "
                + "AND l.tenant_id = vls_algorithm_annotation.tenant_id AND l.is_deleted = 0)");
        Set<Long> ready = annotationEligibleProjects(labeled,
            "EXISTS (SELECT 1 FROM vls_annotation_image img WHERE img.annotation_id = vls_algorithm_annotation.id "
                + "AND img.tenant_id = vls_algorithm_annotation.tenant_id AND img.is_deleted = 0 "
                + "AND (img.media_type IS NULL OR CAST(img.media_type AS BINARY) = 'image') "
                + "AND (img.quality_status IS NULL OR CAST(img.quality_status AS BINARY) NOT IN ('low', 'excluded')) "
                + "AND NOT " + DatasetPartitioner.auxiliaryFileSql("img.original_name")
                + " AND NOT " + DatasetPartitioner.auxiliaryFileSql("img.image_name")
                + " AND NOT EXISTS (SELECT 1 FROM vls_annotation_instance ai WHERE ai.image_id = img.id "
                + "AND ai.annotation_id = img.annotation_id AND ai.tenant_id = img.tenant_id AND ai.is_deleted = 0))");
        for (AlgorithmAnnotation project : page) {
            Long id = project.getId();
            if (!supported.contains(id)) project.setLlmAnnotationStatus("UNSUPPORTED_TYPE");
            else if (!labeled.contains(id)) project.setLlmAnnotationStatus("MISSING_LABELS");
            else project.setLlmAnnotationStatus(ready.contains(id) ? "READY" : "NO_UNLABELED_IMAGES");
        }
    }

    private Set<Long> annotationEligibleProjects(Set<Long> ids, String filter) {
        if (ids.isEmpty()) return Collections.emptySet();
        return projects.selectList(new QueryWrapper<AlgorithmAnnotation>().select("id")
                .eq("tenant_id", tenant()).in("id", ids).apply(filter))
            .stream().map(AlgorithmAnnotation::getId).collect(Collectors.toSet());
    }

    boolean isDatasetGenerated(Long projectId) {
        return projects.selectCount(generatedProjects().eq("id", projectId)) > 0;
    }

    private QueryWrapper<AlgorithmAnnotation> generatedProjects() {
        String tenant = tenant();
        // The current pointer is cleared on edits even when older READY packages still exist.
        return new QueryWrapper<AlgorithmAnnotation>().eq("tenant_id", tenant)
            .apply("NOT EXISTS (SELECT 1 FROM vls_dataset_cleanup c WHERE c.annotation_id = vls_algorithm_annotation.id AND c.tenant_id = {0})", tenant)
            .apply("((TRIM(dataset_path) LIKE '/%' AND CAST(TRIM(dataset_path) AS BINARY) LIKE '%/dataset.yaml') "
                + "OR EXISTS (SELECT 1 FROM vls_training_dataset_artifact a WHERE a.tenant_id = {0} "
                + "AND a.dataset_id = vls_algorithm_annotation.id AND a.storage_state = 'READY' "
                + "AND CAST(a.annotation_type AS BINARY) = CAST(vls_algorithm_annotation.annotation_type AS BINARY) "
                + "AND CAST(CONCAT('vls-dataset://', a.id) AS BINARY) = CAST(TRIM(vls_algorithm_annotation.dataset_path) AS BINARY)))", tenant);
    }

    public AlgorithmAnnotation project(Long id) {
        AlgorithmAnnotation project = projects.selectOne(new QueryWrapper<AlgorithmAnnotation>().eq("id", id).eq("tenant_id", tenant())
            .apply("NOT EXISTS (SELECT 1 FROM vls_dataset_cleanup c WHERE c.annotation_id = {0} AND c.tenant_id = {1})", id, tenant()));
        if (project == null) throw new ServiceException("数据集不存在、正在删除或无权访问");
        return project;
    }

    public List<AlgorithmAnnotation> projectsNamed(String name) {
        return projects.selectList(new QueryWrapper<AlgorithmAnnotation>().eq("tenant_id", tenant())
            .eq("annotation_name", name).last("LIMIT 2"));
    }

    public void validateTypeChange(AlgorithmAnnotation project, AnnotationTaskType task) {
        if (Objects.equals(project.getAnnotationType(), task.getCode())) return;
        if (instances.selectCount(scope(project.getId())) > 0) throw new ServiceException("已有标注的数据集不能直接更换标注类型");
        if (AnnotationTaskType.isAudioCode(project.getAnnotationType()) != task.isAudio()
                && samples.selectCount(scope(project.getId())) > 0) throw new ServiceException("已有样本的数据集不能切换音频与视觉模态");
    }

    @Transactional(rollbackFor = Exception.class)
    public void renameProject(Long id, String expectedName, String newName) {
        AlgorithmAnnotation project = lock(id);
        if (!Objects.equals(project.getAnnotationName(), expectedName)) throw new ServiceException("数据集名称已变更，请重新选择", 409);
        if (newName == null || newName.trim().isEmpty() || newName.length() > 100) throw new ServiceException("数据集名称须为 1 至 100 个字符");
        // Display-only rename leaves the published training artifact and annotation settings intact.
        if (!Objects.equals(project.getAnnotationName(), newName) && projects.update(null, new UpdateWrapper<AlgorithmAnnotation>()
            .eq("tenant_id", tenant()).eq("id", id).set("annotation_name", newName)) != 1) throw new ServiceException("数据集改名失败");
    }

    private AlgorithmAnnotation lock(Long id) {
        AlgorithmAnnotation project = versions.lockProject(id, tenant());
        if (project == null) throw new ServiceException("数据集不存在、正在删除或无权访问");
        if (versions.cleanupState(id, tenant()) != null) throw new ServiceException("数据集正在清理或清理失败，请重试删除，不能继续编辑或训练");
        return project;
    }

    @Transactional(rollbackFor = Exception.class)
    public void beginAnnotationEdit(Long projectId) {
        lock(projectId);
        invalidate(projectId);
    }

    @Transactional(rollbackFor = Exception.class)
    public void lockDatasetForTask(Long datasetId) {
        lock(datasetId);
    }

    public void validateAnnotationOwner(Long projectId, Long sampleId, Collection<Long> labelIds) {
        sample(projectId, sampleId);
        Set<Long> unique = new HashSet<>(labelIds);
        if (unique.contains(null) || (!unique.isEmpty() && labels.selectCount(this.<AnnotationLabel>scope(projectId).in("id", unique)) != unique.size()))
            throw new ServiceException("标注类别不属于当前数据集");
    }

    @Transactional(rollbackFor = Exception.class)
    public AlgorithmAnnotation saveProject(Long id, DataRequests.Project request) {
        AnnotationTaskType task = AnnotationTaskType.of(request.getAnnotationType());
        AlgorithmAnnotation project = id == null ? new AlgorithmAnnotation() : lock(id);
        QueryWrapper<AlgorithmAnnotation> duplicate = new QueryWrapper<AlgorithmAnnotation>().eq("tenant_id", tenant())
            .eq("project_code", request.getProjectCode().trim()).ne(id != null, "id", id);
        if (projects.selectCount(duplicate) > 0) throw new ServiceException("数据集编号已存在");
        if (id != null) validateTypeChange(project, task);
        project.setAnnotationName(request.getAnnotationName().trim());
        project.setProjectCode(request.getProjectCode().trim());
        project.setProjectType(request.getProjectType().trim());
        project.setAnnotationType(request.getAnnotationType());
        project.setAnnotationRules(request.getAnnotationRules());
        project.setRemark(request.getRemark());
        project.setTenantId(tenant());
        if (id == null) {
            project.setTotalCount(0); project.setAnnotatedCount(0); project.setProgress(0);
            project.setAnnotationStatus(AlgorithmAnnotationStatusEnum.none);
            project.setIsDeleted(0); project.setStatus(1);
            projects.insert(project);
        } else {
            projects.updateById(project);
            invalidate(id);
        }
        return project;
    }

    public IPage<Map<String, Object>> annotationImages(Long projectId, DataRequests.SampleQuery request, Long imageId) {
        request.setMediaType(AnnotationTaskType.isAudioCode(project(projectId).getAnnotationType()) ? "audio" : "image");
        request.setExcludeExcluded(true);
        if (imageId != null) {
            sample(projectId, imageId);
            long preceding = samples.selectCount(sampleQuery(projectId, request).gt("id", imageId));
            request.setPage((int) (preceding / request.getSize()) + 1);
        }
        return samples(projectId, request);
    }

    public IPage<Map<String, Object>> samples(Long projectId, DataRequests.SampleQuery request) {
        project(projectId);
        IPage<AnnotationImage> page = samples.selectPage(new Page<>(request.getPage(), request.getSize()), sampleQuery(projectId, request).orderByDesc("id"));
        List<Long> imageIds = page.getRecords().stream().map(AnnotationImage::getId).collect(Collectors.toList());
        List<AnnotationInstance> annotations = imageIds.isEmpty() ? Collections.emptyList()
            : instances.selectList(this.<AnnotationInstance>scope(projectId).in("image_id", imageIds));
        List<AnnotationLabel> projectLabels = labels.selectList(scope(projectId));
        IPage<Map<String, Object>> result = new Page<>(page.getCurrent(), page.getSize(), page.getTotal());
        result.setRecords(page.getRecords().stream().map(s -> sampleView(s, annotations, projectLabels)).collect(Collectors.toList()));
        return result;
    }

    private QueryWrapper<AnnotationImage> sampleQuery(Long projectId, DataRequests.SampleQuery request) {
        QueryWrapper<AnnotationImage> query = scope(projectId);
        query.like(hasText(request.getKeyword()), "image_name", request.getKeyword());
        query.eq(hasText(request.getSource()), "sample_source", request.getSource());
        query.eq(hasText(request.getMediaType()), "media_type", request.getMediaType());
        query.eq(hasText(request.getQualityStatus()), "quality_status", request.getQualityStatus());
        query.eq(hasText(request.getReturnKind()), "return_kind", request.getReturnKind());
        query.eq(hasText(request.getDatasetSplit()), "dataset_split", request.getDatasetSplit());
        query.ne(request.isExcludeExcluded(), "quality_status", "excluded");
        if (request.getLabelId() != null) query.apply("EXISTS (SELECT 1 FROM vls_annotation_instance li "
            + "WHERE li.image_id = vls_annotation_image.id AND li.annotation_id = vls_annotation_image.annotation_id "
            + "AND li.tenant_id = {0} AND li.is_deleted = 0 AND li.label_id = {1})", tenant(), request.getLabelId());
        if ("annotated".equals(request.getAnnotationStatus())) query.apply(HAS_ANNOTATION, tenant());
        if ("unannotated".equals(request.getAnnotationStatus())) query.apply("NOT " + HAS_ANNOTATION, tenant());
        if (hasText(request.getTag())) query.apply("(JSON_CONTAINS(COALESCE(sample_tags, '[]'), JSON_QUOTE({0})) OR EXISTS "
            + "(SELECT 1 FROM vls_annotation_instance ai JOIN vls_annotation_label al ON al.id = ai.label_id "
            + "AND al.tenant_id = ai.tenant_id AND al.is_deleted = 0 WHERE ai.image_id = vls_annotation_image.id "
            + "AND ai.annotation_id = vls_annotation_image.annotation_id AND ai.tenant_id = {1} AND ai.is_deleted = 0 AND al.name = {0}))",
            request.getTag(), tenant());
        return query;
    }

    public AnnotationImage sample(Long projectId, Long id) {
        project(projectId);
        AnnotationImage sample = samples.selectOne(this.<AnnotationImage>scope(projectId).eq("id", id));
        if (sample == null) throw new ServiceException("样本不存在或不属于当前数据集");
        return sample;
    }

    public Map<String, Object> detail(Long projectId, Long id) {
        return sampleView(sample(projectId, id), instances.selectList(scope(projectId)), labels.selectList(scope(projectId)));
    }

    private Map<String, Object> sampleView(AnnotationImage sample, List<AnnotationInstance> annotations, List<AnnotationLabel> projectLabels) {
        Map<String, Object> result = json.convertValue(sample, new TypeReference<Map<String, Object>>() { });
        result.put("id", String.valueOf(sample.getId()));
        result.remove("localPath");
        result.put("tags", tags(sample));
        List<AnnotationInstance> own = annotations.stream().filter(a -> Objects.equals(a.getImageId(), sample.getId())).collect(Collectors.toList());
        Set<Long> labelIds = own.stream().map(AnnotationInstance::getLabelId).collect(Collectors.toSet());
        result.put("labels", projectLabels.stream().filter(l -> labelIds.contains(l.getId())).map(AnnotationLabel::getName).distinct().collect(Collectors.toList()));
        result.put("annotationCount", own.size());
        result.put("annotationStatus", own.isEmpty() ? "unannotated" : "annotated");
        result.put("instances", own);
        try {
            result.put("previewUrl", storage.preview(sample.getLocalPath()));
        } catch (RuntimeException e) {
            result.put("previewError", "暂时无法访问对象存储，请检查存储配置后重试");
        }
        return result;
    }

    @Transactional(rollbackFor = Exception.class)
    public void editSample(Long projectId, Long id, DataRequests.SampleEdit request) {
        lock(projectId);
        AnnotationImage sample = sample(projectId, id);
        String name = request.getImageName().trim();
        if (name.contains("/") || name.contains("\\") || name.contains("..")) throw new ServiceException("样本名称不能包含路径");
        sample.setImageName(name);
        sample.setSampleSource(request.getSampleSource().trim());
        sample.setSampleTags(writeJson(request.getTags().stream().map(String::trim).distinct().collect(Collectors.toList())));
        samples.updateById(sample);
        invalidate(projectId);
    }

    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> register(Long projectId, String filename, String key, long size, String source, SampleMediaInspector.Inspection inspection) {
        AudioMedia.check(lock(projectId).getAnnotationType(), filename, null);
        return registerInspected(projectId, filename, key, size, source, inspection, null);
    }

    // The review service holds the project lock and has conditionally approved this exact content.
    Map<String, Object> registerApproved(Long projectId, String filename, String key, long size,
                                         SampleMediaInspector.Inspection inspection, String reviewId) {
        return registerInspected(projectId, filename, key, size, "合成样本", inspection, reviewId);
    }

    public void requireOrdinaryContent(Long projectId, List<String> hashes) {
        if (!hashes.isEmpty() && samples.hasSyntheticContent(projectId, tenant(), hashes))
            throw new ServiceException("图片已登记为合成样本，请通过合成样本审核入库");
    }

    private Map<String, Object> registerInspected(Long projectId, String filename, String key, long size,
            String source, SampleMediaInspector.Inspection inspection, String reviewId) {
        List<AnnotationImage> duplicate = samples.selectList(this.<AnnotationImage>scope(projectId).eq("content_sha256", inspection.getSha256()).last("LIMIT 1"));
        if (!duplicate.isEmpty()) return map("id", String.valueOf(duplicate.get(0).getId()), "duplicate", true);
        if (reviewId == null) requireOrdinaryContent(projectId, Collections.singletonList(inspection.getSha256()));
        AnnotationImage sample = newImportedSample(projectId, filename, key, size, source, inspection);
        sample.setSyntheticReviewId(reviewId);
        samples.insert(sample);
        invalidate(projectId); refreshProgress(projectId);
        return map("id", String.valueOf(sample.getId()), "duplicate", false);
    }

    private AnnotationImage newImportedSample(Long projectId, String filename, String key, long size, String source, SampleMediaInspector.Inspection inspection) {
        AnnotationImage sample = new AnnotationImage();
        sample.setTenantId(tenant()); sample.setAnnotationId(projectId); sample.setImageName(filename); sample.setOriginalName(filename);
        sample.setLocalPath(key); sample.setFileSize(size); sample.setIsImported(1); sample.setImportTime(new Date());
        sample.setMediaType(inspection.getMediaType()); sample.setSampleSource(source); sample.setSampleTags("[]");
        sample.setQualityStatus("image".equals(inspection.getMediaType()) && hasText(inspection.getIssues()) ? "low" : "pending");
        sample.setQualityNote(""); sample.setQualityReviewedBy(""); sample.setDatasetSplit("unassigned");
        applyInspection(sample, inspection);
        sample.setIsDeleted(0); sample.setStatus(1);
        return sample;
    }

    @Transactional(rollbackFor = Exception.class)
    public void batch(Long projectId, DataRequests.Batch request) {
        AlgorithmAnnotation project = lock(projectId);
        if (!Arrays.asList("accepted", "low", "excluded", "pending", "delete").contains(request.getAction())) throw new ServiceException("不支持的样本操作");
        List<AnnotationImage> selected = requireSelection(projectId, request.getIds());
        DataRequests.SampleQualityExpectation expected = request.getExpected();
        if (expected != null) {
            if (selected.size() != 1 || "delete".equals(request.getAction())) throw new ServiceException("质检确认仅适用于单个样本");
            AnnotationImage row = selected.get(0);
            if (!Objects.equals(expected.getImageName(), row.getImageName())
                || !Objects.equals(expected.getQualityStatus(), row.getQualityStatus())
                || !Objects.equals(expected.getQualityNote(), Objects.toString(row.getQualityNote(), ""))
                || !Objects.equals(expected.getDatasetSplit(), Objects.toString(row.getDatasetSplit(), ""))
                || !Objects.equals(expected.getDatasetPath(), Objects.toString(project.getDatasetPath(), ""))) {
                throw new ServiceException("样本或当前训练引用已变化，请重新选择并核对");
            }
        }
        for (AnnotationImage sample : selected) {
            if ("delete".equals(request.getAction())) {
                samples.deleteById(sample.getId());
                instances.delete(this.<AnnotationInstance>scope(projectId).eq("image_id", sample.getId()));
            } else {
                sample.setQualityStatus(request.getAction()); sample.setQualityNote(request.getNote());
                sample.setQualityReviewedBy(LoginHelper.getUsername());
                if (Arrays.asList("low", "excluded").contains(request.getAction())) sample.setDatasetSplit("unassigned");
                samples.updateById(sample);
            }
        }
        invalidate(projectId); refreshProgress(projectId);
    }

    public List<AnnotationImage> requireSelection(Long projectId, List<Long> ids) {
        project(projectId);
        if (ids == null || ids.isEmpty() || ids.size() > 500) throw new ServiceException("每次请选择 1 至 500 个样本");
        Set<Long> unique = new HashSet<>(ids);
        List<AnnotationImage> selected = samples.selectList(this.<AnnotationImage>scope(projectId).in("id", unique));
        if (selected.size() != unique.size()) throw new ServiceException("所选样本包含不存在或不属于当前数据集的记录");
        return selected;
    }

    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> registerArchive(Long projectId, List<PendingSampleImport> files, DatasetSnapshot manifest) {
        return registerArchiveFromSource(projectId, files, manifest, "archive");
    }

    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> registerArchiveFromSource(Long projectId, List<PendingSampleImport> files, DatasetSnapshot manifest, String sourceName) {
        String task = lock(projectId).getAnnotationType();
        for (PendingSampleImport file : files) AudioMedia.check(task, file.getFilename(), null);
        Map<String, Map<String, Object>> imported = new LinkedHashMap<>();
        List<String> hashes = files.stream().map(file -> file.getInspection().getSha256())
            .filter(DataManagementService::hasText).distinct().collect(Collectors.toList());
        Map<String, Long> byHash = new HashMap<>();
        for (int start = 0; start < hashes.size(); start += SAMPLE_QUERY_BATCH_SIZE) {
            List<String> batch = hashes.subList(start, Math.min(start + SAMPLE_QUERY_BATCH_SIZE, hashes.size()));
            samples.selectList(this.<AnnotationImage>scope(projectId).select("id", "content_sha256").in("content_sha256", batch))
                .forEach(sample -> byHash.put(sample.getContentSha256(), sample.getId()));
            requireOrdinaryContent(projectId, batch.stream().filter(hash -> !byHash.containsKey(hash)).collect(Collectors.toList()));
        }
        for (PendingSampleImport file : files) {
            String hash = file.getInspection().getSha256();
            Long duplicateId = byHash.get(hash);
            Map<String, Object> result;
            if (duplicateId != null) result = map("id", String.valueOf(duplicateId), "duplicate", true);
            else {
                AnnotationImage sample = newImportedSample(projectId, file.getFilename(), file.getObjectKey(), file.getSize(), sourceName, file.getInspection());
                samples.insert(sample); byHash.put(hash, sample.getId());
                result = map("id", String.valueOf(sample.getId()), "duplicate", false);
            }
            result.put("filename", file.getFilename()); result.put("success", true);
            imported.put(file.getArchivePath(), result);
        }
        if (manifest != null) {
            Map<Long, Long> ids = new HashMap<>();
            for (AnnotationImage sample : manifest.getSamples()) {
                Map<String, Object> result = imported.get(sample.getLocalPath());
                if (!Boolean.TRUE.equals(result.get("duplicate"))) ids.put(sample.getId(), Long.valueOf(result.get("id").toString()));
            }
            importMetadata(projectId, manifest, ids);
        } else { invalidate(projectId); refreshProgress(projectId); }
        return map("results", new ArrayList<>(imported.values()), "successCount", imported.size());
    }

    @Transactional(rollbackFor = Exception.class)
    public void importMetadata(Long projectId, DatasetSnapshot manifest, Map<Long, Long> importedIds) {
        String kind = lock(projectId).getAnnotationType();
        if (!Objects.equals(kind, manifest.getAnnotationType())) throw new ServiceException("归档标注类型与当前项目不一致");
        Map<Long, List<AnnotationInstance>> audioRegions = AnnotationTaskType.isAudioCode(kind)
            ? manifest.getInstances().stream().collect(Collectors.groupingBy(AnnotationInstance::getImageId)) : Collections.emptyMap();
        List<AnnotationLabel> existingLabels = labels.selectList(scope(projectId));
        Map<Long, Long> labelIds = new HashMap<>();
        for (AnnotationLabel source : manifest.getLabels()) {
            AnnotationLabel target = existingLabels.stream().filter(l -> l.getName().equals(source.getName())).findFirst().orElse(null);
            if (target == null) {
                target = new AnnotationLabel(); target.setAnnotationId(projectId); target.setTenantId(tenant());
                target.setName(source.getName()); target.setColor(source.getColor()); target.setDescription(source.getDescription());
                target.setSortOrder(source.getSortOrder()); target.setUsageCount(0); target.setIsDeleted(0); target.setStatus(1);
                labels.insert(target); existingLabels.add(target);
            }
            labelIds.put(source.getId(), target.getId());
        }
        for (AnnotationImage source : manifest.getSamples()) {
            Long targetId = importedIds.get(source.getId());
            if (targetId == null) continue;
            AnnotationImage target = sample(projectId, targetId);
            List<AnnotationInstance> regions = audioRegions.get(source.getId());
            if (regions != null) AnnotationPayloads.validateAudio(AnnotationTaskType.of(kind),
                AnnotationPayloads.read(kind, regions, json), target.getMediaDurationMs());
            target.setImageName(source.getImageName());
            target.setSampleTags(writeJson(tags(source)));
            target.setSampleSource(hasText(source.getSampleSource()) ? source.getSampleSource() : "archive");
            // Quality and partition are re-evaluated locally after importing.
            samples.updateById(target);
        }
        for (AnnotationInstance source : manifest.getInstances()) {
            Long targetId = importedIds.get(source.getImageId());
            if (targetId == null) continue;
            Long labelId = labelIds.get(source.getLabelId());
            if (labelId == null) throw new ServiceException("导入标注引用了不存在的类别");
            AnnotationInstance target = new AnnotationInstance(); target.setAnnotationId(projectId); target.setTenantId(tenant());
            target.setImageId(targetId); target.setLabelId(labelId); target.setAnnotationType(source.getAnnotationType());
            target.setAnnotationData(source.getAnnotationData()); target.setConfidence(source.getConfidence()); target.setVerified(0);
            target.setIsDeleted(0); target.setStatus(1); instances.insert(target);
        }
        invalidate(projectId); refreshProgress(projectId);
    }

    @Transactional(rollbackFor = Exception.class)
    public void recordPublishedDataset(Long projectId, Long versionId, String path) {
        lock(projectId);
        version(projectId, versionId);
        // Do not make a stale, concurrently changed working set look ready for training.
        Map<String, Object> differences = compare(projectId, versionId, null);
        boolean changed = !((List<?>) differences.get("added")).isEmpty() || !((List<?>) differences.get("removed")).isEmpty()
            || !((List<?>) differences.get("changed")).isEmpty() || Boolean.TRUE.equals(differences.get("configurationChanged"))
            || Boolean.TRUE.equals(differences.get("labelsChanged"));
        if (changed) throw new ServiceException("生成期间样本或标注发生变化，版本文件已保留，请重新生成");
        projects.update(null, new UpdateWrapper<AlgorithmAnnotation>().eq("id", projectId).eq("tenant_id", tenant()).set("dataset_path", path));
    }

    @Transactional(rollbackFor = Exception.class)
    public void saveInspection(Long projectId, Long id, SampleMediaInspector.Inspection inspection, String failure) {
        lock(projectId);
        AnnotationImage sample = sample(projectId, id);
        if (inspection != null) applyInspection(sample, inspection);
        else { sample.setQualityIssues(failure); sample.setQualityCheckedAt(new Date()); }
        if (!"excluded".equals(sample.getQualityStatus()) && (inspection == null
            || ("image".equals(sample.getMediaType()) && hasText(inspection.getIssues())))) {
            sample.setQualityStatus("low"); sample.setDatasetSplit("unassigned");
        }
        samples.updateById(sample);
        invalidate(projectId);
    }

    private void applyInspection(AnnotationImage sample, SampleMediaInspector.Inspection inspection) {
        sample.setMediaDurationMs(inspection.getDurationMs());
        sample.setAudioSampleRate(inspection.getSampleRate());
        sample.setAudioChannels(inspection.getChannels());
        sample.setContentSha256(inspection.getSha256()); sample.setMediaWidth(inspection.getWidth());
        sample.setMediaHeight(inspection.getHeight()); sample.setFocusScore(inspection.getFocusScore());
        sample.setQualityIssues(inspection.getIssues()); sample.setQualityCheckedAt(new Date());
    }

    public List<Map<String, Object>> review(Long projectId, int count) {
        project(projectId);
        List<AnnotationImage> selected = samples.selectList(this.<AnnotationImage>scope(projectId).ne("quality_status", "excluded").last("ORDER BY RAND() LIMIT " + Math.max(1, Math.min(50, count))));
        List<AnnotationInstance> annotations = instances.selectList(scope(projectId));
        List<AnnotationLabel> projectLabels = labels.selectList(scope(projectId));
        return selected.stream().map(s -> sampleView(s, annotations, projectLabels)).collect(Collectors.toList());
    }

    public Map<String, Object> statistics(Long projectId) {
        return statistics(snapshot(projectId));
    }

    public Map<String, Object> statistics(DatasetSnapshot snapshot) {
        Map<Long, AnnotationImage> byId = snapshot.getSamples().stream().collect(Collectors.toMap(AnnotationImage::getId, Function.identity()));
        Set<Long> annotated = snapshot.getInstances().stream().map(AnnotationInstance::getImageId).collect(Collectors.toSet());
        List<Map<String, Object>> distribution = new ArrayList<>();
        for (AnnotationLabel label : snapshot.getLabels()) {
            Set<Long> ids = snapshot.getInstances().stream().filter(i -> Objects.equals(label.getId(), i.getLabelId()))
                .map(AnnotationInstance::getImageId).filter(byId::containsKey).collect(Collectors.toSet());
            distribution.add(map("name", label.getName(), "total", ids.size(),
                "train", ids.stream().filter(id -> "train".equals(byId.get(id).getDatasetSplit())).count(),
                "val", ids.stream().filter(id -> "val".equals(byId.get(id).getDatasetSplit())).count()));
        }
        boolean audioProject = AnnotationTaskType.isAudioCode(snapshot.getAnnotationType());
        return map("total", byId.size(), "images", snapshot.getSamples().stream().filter(s -> !"video".equals(s.getMediaType()) && !"audio".equals(s.getMediaType())).count(),
            "audios", snapshot.getSamples().stream().filter(s -> "audio".equals(s.getMediaType())).count(),
            "videos", snapshot.getSamples().stream().filter(s -> "video".equals(s.getMediaType())).count(),
            "annotated", annotated.stream().filter(byId::containsKey).count(),
            "eligible", snapshot.getSamples().stream().filter(s -> DatasetPartitioner.usable(s, audioProject)).filter(s -> annotated.contains(s.getId())).count(),
            "quality", snapshot.getSamples().stream().collect(Collectors.groupingBy(s -> Objects.toString(s.getQualityStatus(), "pending"), TreeMap::new, Collectors.counting())),
            "splits", snapshot.getSamples().stream().collect(Collectors.groupingBy(s -> Objects.toString(s.getDatasetSplit(), "unassigned"), TreeMap::new, Collectors.counting())),
            "sources", snapshot.getSamples().stream().map(AnnotationImage::getSampleSource).filter(Objects::nonNull).distinct().sorted().collect(Collectors.toList()),
            "distribution", distribution);
    }

    @Transactional(rollbackFor = Exception.class)
    public DatasetVersion split(Long projectId, DataRequests.Split request) {
        lock(projectId);
        DatasetSnapshot snapshot = snapshot(projectId);
        Map<Long, String> classes = new HashMap<>();
        Map<Long, String> labelNames = snapshot.getLabels().stream().collect(Collectors.toMap(AnnotationLabel::getId, AnnotationLabel::getName));
        snapshot.getInstances().stream().sorted(Comparator.comparing(i -> labelNames.getOrDefault(i.getLabelId(), "")))
            .forEach(i -> classes.putIfAbsent(i.getImageId(), labelNames.getOrDefault(i.getLabelId(), "")));
        boolean audioProject = AnnotationTaskType.isAudioCode(snapshot.getAnnotationType());
        List<AnnotationImage> eligible = snapshot.getSamples().stream().filter(s -> DatasetPartitioner.usable(s, audioProject))
            .filter(s -> classes.containsKey(s.getId())).collect(Collectors.toList());
        if (audioProject && eligible.size() < 2) throw new ServiceException("至少需要两条有标注且未标记低质量/剔除的音频");
        Map<Long, String> partition = DatasetPartitioner.partition(eligible, classes, request);
        // Preserve the state before replacing an existing partition.
        if (snapshot.getSamples().stream().anyMatch(s -> Arrays.asList("train", "val").contains(s.getDatasetSplit())))
            saveVersion(projectId, "划分前自动备份", "重新划分前保留当前数据集", snapshot);
        for (AnnotationImage sample : snapshot.getSamples()) {
            sample.setDatasetSplit(partition.getOrDefault(sample.getId(), "unassigned"));
            samples.updateById(sample);
        }
        invalidate(projectId);
        return saveVersion(projectId, request.getVersionName(), "mode=" + request.getMode() + ", train=" + request.getTrainPercent() + "%, seed=" + request.getSeed(), snapshot);
    }

    @Transactional(rollbackFor = Exception.class)
    public DatasetVersion saveVersion(Long projectId, DataRequests.Version request) {
        lock(projectId);
        return saveVersion(projectId, request.getName(), request.getDescription(), snapshotForVersion(projectId));
    }

    /** Freeze verified metadata and content-group partitions without altering source annotations or the published pointer. */
    @Transactional(rollbackFor = Exception.class)
    public DatasetVersion savePreparedTrainingVersion(Long projectId, DatasetGenerationReport report) {
        lock(projectId);
        if (!writeJson(snapshotForVersion(projectId)).equals(report.getOriginalJson()))
            throw new ServiceException("检查期间样本或标注发生变化，请重新生成");
        DatasetSnapshot prepared = report.getPrepared();
        // Keep an explicit rollback snapshot before automatic partition repair.
        if (report.isRepartitioned()) saveVersion(projectId, "生成前划分备份", "按图片内容重新划分前保留原状态", readSnapshot(report.getOriginalJson()));
        for (AnnotationImage sample : prepared.getSamples()) {
            if (samples.update(null, new UpdateWrapper<AnnotationImage>().eq("tenant_id", tenant()).eq("annotation_id", projectId).eq("id", sample.getId())
                .set("content_sha256", sample.getContentSha256()).set("media_width", sample.getMediaWidth()).set("media_height", sample.getMediaHeight())
                .set("dataset_split", sample.getDatasetSplit())) != 1) throw new ServiceException("样本状态已改变，请重新生成");
        }
        return saveVersion(projectId, "MinIO 训练快照", "原始标注保留；训练框取图片边界交集；相同内容不跨训练/验证", prepared);
    }

    /** The caller must hold the dataset lock before reading and saving the snapshot. */
    DatasetVersion saveVersion(Long projectId, String name, String description, DatasetSnapshot snapshot) {
        validateVersionSize(snapshot.getSamples().size());
        DatasetVersion latest = versions.selectOne(this.<DatasetVersion>scope(projectId).select("version_number").orderByDesc("version_number").last("LIMIT 1"));
        DatasetVersion version = new DatasetVersion();
        version.setAnnotationId(projectId); version.setTenantId(tenant());
        version.setVersionNumber(latest == null ? 1 : latest.getVersionNumber() + 1);
        version.setVersionName(name); version.setDescription(description == null ? "" : description);
        version.setSnapshotJson(writeJson(snapshot)); version.setSampleCount(snapshot.getSamples().size());
        version.setTrainCount((int) snapshot.getSamples().stream().filter(s -> "train".equals(s.getDatasetSplit())).count());
        version.setValidationCount((int) snapshot.getSamples().stream().filter(s -> "val".equals(s.getDatasetSplit())).count());
        version.setIsDeleted(0); version.setStatus(1);
        versions.insert(version);
        return version;
    }

    public List<DatasetVersion> versions(Long projectId) {
        project(projectId);
        return versions.selectList(this.<DatasetVersion>scope(projectId).select("id", "tenant_id", "annotation_id", "version_number", "version_name",
            "description", "sample_count", "train_count", "validation_count", "create_time", "create_user",
            "EXISTS (SELECT 1 FROM vls_training_dataset_artifact a WHERE a.tenant_id=vls_dataset_version.tenant_id "
                + "AND a.dataset_id=vls_dataset_version.annotation_id AND a.version_id=vls_dataset_version.id "
                + "AND a.storage_state='READY') AS training_package_ready").orderByDesc("version_number"));
    }

    public DatasetVersion version(Long projectId, Long versionId) {
        project(projectId);
        DatasetVersion version = versions.selectOne(this.<DatasetVersion>scope(projectId).eq("id", versionId));
        if (version == null) throw new ServiceException("数据集版本不存在或不属于当前数据集");
        return version;
    }

    public Map<String, Object> versionDetail(Long projectId, Long versionId) {
        DatasetVersion version = version(projectId, versionId);
        DatasetSnapshot snapshot = readSnapshot(version.getSnapshotJson());
        List<Map<String, Object>> members = snapshot.getSamples().stream().map(s -> map("id", String.valueOf(s.getId()), "name", s.getImageName(),
            "mediaType", s.getMediaType(), "split", s.getDatasetSplit(), "quality", s.getQualityStatus(), "tags", tags(s))).collect(Collectors.toList());
        return map("version", version, "statistics", statistics(snapshot), "samples", members,
            "annotationType", snapshot.getAnnotationType(), "annotationRules", snapshot.getAnnotationRules());
    }

    public Map<String, Object> compare(Long projectId, Long from, Long to) {
        DatasetSnapshot before = readSnapshot(version(projectId, from).getSnapshotJson());
        DatasetSnapshot after = to == null ? snapshot(projectId) : readSnapshot(version(projectId, to).getSnapshotJson());
        Map<Long, AnnotationImage> left = before.getSamples().stream().collect(Collectors.toMap(AnnotationImage::getId, Function.identity()));
        Map<Long, AnnotationImage> right = after.getSamples().stream().collect(Collectors.toMap(AnnotationImage::getId, Function.identity()));
        List<Map<String, Object>> added = new ArrayList<>(), removed = new ArrayList<>(), changed = new ArrayList<>();
        for (AnnotationImage sample : after.getSamples()) {
            if (!left.containsKey(sample.getId())) added.add(map("id", String.valueOf(sample.getId()), "name", sample.getImageName()));
            else {
                List<String> fields = changedFields(left.get(sample.getId()), sample, before, after);
                if (!fields.isEmpty()) changed.add(map("id", String.valueOf(sample.getId()), "name", sample.getImageName(), "fields", fields,
                    "beforeSplit", left.get(sample.getId()).getDatasetSplit(), "afterSplit", sample.getDatasetSplit()));
            }
        }
        before.getSamples().stream().filter(s -> !right.containsKey(s.getId())).forEach(s -> removed.add(map("id", String.valueOf(s.getId()), "name", s.getImageName())));
        return map("added", added, "removed", removed, "changed", changed,
            "configurationChanged", !Objects.equals(before.getAnnotationRules(), after.getAnnotationRules()) || !Objects.equals(before.getAnnotationType(), after.getAnnotationType()),
            "labelsChanged", !semanticLabels(before).equals(semanticLabels(after)), "before", statistics(before), "after", statistics(after));
    }

    private List<String> changedFields(AnnotationImage before, AnnotationImage after, DatasetSnapshot left, DatasetSnapshot right) {
        List<String> changes = new ArrayList<>();
        if (!Objects.equals(before.getImageName(), after.getImageName())) changes.add("名称");
        if (!Objects.equals(before.getSampleSource(), after.getSampleSource())) changes.add("来源");
        if (!tags(before).equals(tags(after))) changes.add("标签");
        if (!Objects.equals(before.getQualityStatus(), after.getQualityStatus()) || !Objects.equals(before.getQualityNote(), after.getQualityNote())
            || !Objects.equals(before.getQualityIssues(), after.getQualityIssues())) changes.add("质量");
        if (!Objects.equals(before.getDatasetSplit(), after.getDatasetSplit())) changes.add("数据集划分");
        if (!Objects.equals(before.getContentSha256(), after.getContentSha256()) || !Objects.equals(before.getLocalPath(), after.getLocalPath())) changes.add("文件");
        if (!semanticInstances(left, before.getId()).equals(semanticInstances(right, after.getId()))) changes.add("标注内容");
        return changes;
    }

    private List<String> semanticInstances(DatasetSnapshot snapshot, Long id) {
        return snapshot.getInstances().stream().filter(i -> Objects.equals(id, i.getImageId()))
            .map(i -> writeJson(Arrays.asList(i.getLabelId(), i.getAnnotationType(), i.getAnnotationData(), i.getVerified(), i.getConfidence())))
            .sorted().collect(Collectors.toList());
    }

    private List<String> semanticLabels(DatasetSnapshot snapshot) {
        return snapshot.getLabels().stream().map(l -> writeJson(Arrays.asList(l.getId(), l.getName(), l.getColor(), l.getDescription(), l.getSortOrder())))
            .sorted().collect(Collectors.toList());
    }

    @Transactional(rollbackFor = Exception.class)
    public DatasetVersion restore(Long projectId, Long versionId) {
        lock(projectId);
        DatasetVersion target = version(projectId, versionId);
        DatasetSnapshot snapshot = readSnapshot(target.getSnapshotJson());
        validateVersionSize(snapshot.getSamples().size());
        saveVersion(projectId, "回退前自动备份", "回退至 V" + target.getVersionNumber() + " 前保留当前状态", snapshotForVersion(projectId));
        samples.delete(scope(projectId)); labels.delete(scope(projectId)); instances.delete(scope(projectId));
        for (AnnotationImage sample : snapshot.getSamples()) {
            sample.setTenantId(tenant()); sample.setAnnotationId(projectId); sample.setIsDeleted(0);
            if (samples.revive(sample.getId(), projectId, tenant()) == 0) samples.insert(sample);
            else restoreSample(projectId, sample);
        }
        for (AnnotationLabel label : snapshot.getLabels()) {
            label.setTenantId(tenant()); label.setAnnotationId(projectId); label.setIsDeleted(0);
            if (versions.reviveLabel(label.getId(), projectId, tenant()) == 0) labels.insert(label);
            else labels.update(null, new UpdateWrapper<AnnotationLabel>().eq("id", label.getId()).eq("tenant_id", tenant()).eq("annotation_id", projectId)
                .set("name", label.getName()).set("color", label.getColor()).set("description", label.getDescription())
                .set("sort_order", label.getSortOrder()).set("usage_count", label.getUsageCount()).set("update_time", new Date()));
        }
        for (AnnotationInstance instance : snapshot.getInstances()) {
            instance.setTenantId(tenant()); instance.setAnnotationId(projectId); instance.setIsDeleted(0);
            if (versions.reviveInstance(instance.getId(), projectId, tenant()) == 0) instances.insert(instance);
            else instances.update(null, new UpdateWrapper<AnnotationInstance>().eq("id", instance.getId()).eq("tenant_id", tenant()).eq("annotation_id", projectId)
                .set("label_id", instance.getLabelId()).set("image_id", instance.getImageId()).set("annotation_type", instance.getAnnotationType())
                .set("annotation_data", instance.getAnnotationData()).set("confidence", instance.getConfidence()).set("verified", instance.getVerified()).set("update_time", new Date()));
        }
        projects.update(null, new UpdateWrapper<AlgorithmAnnotation>().eq("id", projectId).eq("tenant_id", tenant())
            .set("annotation_type", snapshot.getAnnotationType()).set("annotation_rules", snapshot.getAnnotationRules()));
        invalidate(projectId); refreshProgress(projectId);
        return saveVersion(projectId, "回退至 V" + target.getVersionNumber(), "恢复自：" + target.getVersionName(), snapshot(projectId));
    }

    private void restoreSample(Long projectId, AnnotationImage sample) {
        // Set nullable fields explicitly; generated updateById otherwise preserves values from the newer version.
        samples.update(null, new UpdateWrapper<AnnotationImage>().eq("id", sample.getId()).eq("tenant_id", tenant()).eq("annotation_id", projectId)
            .set("image_name", sample.getImageName()).set("original_name", sample.getOriginalName()).set("local_path", sample.getLocalPath())
            .set("file_size", sample.getFileSize()).set("last_modified", sample.getLastModified()).set("is_imported", sample.getIsImported()).set("import_time", sample.getImportTime())
            .set("media_duration_ms", sample.getMediaDurationMs()).set("audio_sample_rate", sample.getAudioSampleRate())
            .set("audio_channels", sample.getAudioChannels())
            .set("media_type", sample.getMediaType()).set("sample_source", sample.getSampleSource()).set("sample_tags", sample.getSampleTags())
            .set("return_kind", sample.getReturnKind()).set("augmentation", sample.getAugmentation())
            .set("origin_sha256", sample.getOriginSha256()).set("synthetic_review_id", sample.getSyntheticReviewId())
            .set("quality_status", sample.getQualityStatus()).set("quality_note", sample.getQualityNote()).set("quality_issues", sample.getQualityIssues())
            .set("quality_checked_at", sample.getQualityCheckedAt()).set("quality_reviewed_by", sample.getQualityReviewedBy())
            .set("media_width", sample.getMediaWidth()).set("media_height", sample.getMediaHeight()).set("focus_score", sample.getFocusScore())
            .set("content_sha256", sample.getContentSha256()).set("dataset_split", sample.getDatasetSplit()).set("update_time", new Date()));
    }

    List<AnnotationLabel> datasetLabels(Long projectId) {
        return labels.selectList(this.<AnnotationLabel>scope(projectId).orderByAsc("id"));
    }

    List<AnnotationImage> sampleMetadataBatch(Long projectId, Long afterId) {
        return samples.selectList(this.<AnnotationImage>scope(projectId)
            .select("id", "image_name", "original_name", "media_type", "quality_status")
            .gt(afterId != null, "id", afterId).orderByAsc("id").last("LIMIT " + SAMPLE_QUERY_BATCH_SIZE));
    }

    public DatasetSnapshot snapshot(Long projectId) {
        return snapshot(projectId, false);
    }

    DatasetSnapshot snapshotForVersion(Long projectId) {
        return snapshot(projectId, true);
    }

    private DatasetSnapshot snapshot(Long projectId, boolean forVersion) {
        AlgorithmAnnotation project = project(projectId);
        QueryWrapper<AnnotationImage> query = this.<AnnotationImage>scope(projectId).orderByAsc("id");
        if (forVersion) query.last("LIMIT " + (MAX_VERSION_SAMPLES + 1));
        List<AnnotationImage> members = samples.selectList(query);
        if (forVersion) validateVersionSize(members.size());
        DatasetSnapshot snapshot = new DatasetSnapshot();
        snapshot.setIterationTracked(true);
        snapshot.setAnnotationType(project.getAnnotationType()); snapshot.setAnnotationRules(project.getAnnotationRules()); snapshot.setSamples(members);
        snapshot.setLabels(datasetLabels(projectId));
        Set<Long> ids = members.stream().map(AnnotationImage::getId).collect(Collectors.toSet());
        snapshot.setInstances(instances.selectList(this.<AnnotationInstance>scope(projectId).orderByAsc("id")).stream()
            .filter(i -> ids.contains(i.getImageId())).collect(Collectors.toList()));
        return snapshot;
    }

    private static void validateVersionSize(int sampleCount) {
        if (sampleCount > MAX_VERSION_SAMPLES) {
            throw new ServiceException("单数据集版本最多支持 " + MAX_VERSION_SAMPLES + " 个样本，请按业务拆分数据集");
        }
    }

    public DatasetSnapshot exportSnapshot(Long projectId, DataRequests.SampleQuery request, List<Long> ids) {
        DatasetSnapshot snapshot = snapshot(projectId);
        Set<Long> selected = ids == null || ids.isEmpty() ? samples.selectList(sampleQuery(projectId, request).select("id")).stream()
            .map(AnnotationImage::getId).collect(Collectors.toSet()) : requireSelection(projectId, ids).stream().map(AnnotationImage::getId).collect(Collectors.toSet());
        snapshot.setSamples(snapshot.getSamples().stream().filter(s -> selected.contains(s.getId())).collect(Collectors.toList()));
        snapshot.setInstances(snapshot.getInstances().stream().filter(i -> selected.contains(i.getImageId())).collect(Collectors.toList()));
        if (snapshot.getSamples().isEmpty()) throw new ServiceException("没有可导出的样本");
        return snapshot;
    }

    private void invalidate(Long projectId) {
        projects.update(null, new UpdateWrapper<AlgorithmAnnotation>().eq("id", projectId).eq("tenant_id", tenant()).set("dataset_path", null));
    }

    private void refreshProgress(Long projectId) {
        QueryWrapper<AnnotationImage> active = this.<AnnotationImage>scope(projectId).ne("media_type", "video").ne("quality_status", "excluded");
        long total = samples.selectCount(active);
        long annotated = total == 0 ? 0 : samples.selectCount(active.apply(HAS_ANNOTATION, tenant()));
        int progress = total == 0 ? 0 : (int) (annotated * 100 / total);
        projects.update(null, new UpdateWrapper<AlgorithmAnnotation>().eq("id", projectId).eq("tenant_id", tenant())
            .set("total_count", total).set("annotated_count", annotated).set("progress", progress)
            .set("annotation_status", progress == 100 ? "completed" : progress == 0 ? "none" : "partial"));
    }

    private <T> QueryWrapper<T> scope(Long projectId) {
        return new QueryWrapper<T>().eq("tenant_id", tenant()).eq("annotation_id", projectId);
    }

    List<String> tags(AnnotationImage sample) {
        if (!hasText(sample.getSampleTags())) return Collections.emptyList();
        try { return json.readValue(sample.getSampleTags(), new TypeReference<List<String>>() { }); }
        catch (Exception e) { return Collections.emptyList(); }
    }

    public String writeJson(Object value) {
        try { return json.writeValueAsString(value); }
        catch (Exception e) { throw new ServiceException("数据序列化失败"); }
    }

    public DatasetSnapshot readSnapshot(String value) {
        try {
            DatasetSnapshot snapshot = json.readValue(value, DatasetSnapshot.class);
            if (snapshot.getSchemaVersion() != 1 || snapshot.getSamples() == null || snapshot.getLabels() == null || snapshot.getInstances() == null)
                throw new IllegalArgumentException();
            return snapshot;
        } catch (Exception e) { throw new ServiceException("数据集快照格式无效"); }
    }

    static boolean hasText(String value) { return value != null && !value.trim().isEmpty(); }

    public static Map<String, Object> map(Object... pairs) {
        Map<String, Object> result = new LinkedHashMap<>();
        for (int i = 0; i < pairs.length; i += 2) result.put(pairs[i].toString(), pairs[i + 1]);
        return result;
    }
}
