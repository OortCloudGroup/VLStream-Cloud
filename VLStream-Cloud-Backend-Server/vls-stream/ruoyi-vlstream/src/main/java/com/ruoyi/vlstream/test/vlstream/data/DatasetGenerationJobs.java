package com.ruoyi.vlstream.test.vlstream.data;

import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.common.helper.TenantContextHolder;
import org.springframework.stereotype.Service;
import javax.annotation.PreDestroy;
import java.util.*;
import java.util.concurrent.*;

/** Bounded, tenant-scoped request progress. Immutable versions/artifacts remain the durable source of truth. */
@Service
public class DatasetGenerationJobs {
    private final DataManagementService data;
    private final DataTrainingPublisher publisher;
    private final DataMediaStorage media;
    private final TrainingDatasetArtifactService artifacts;
    private final Map<String, Job> jobs = new ConcurrentHashMap<>();
    private final ThreadPoolExecutor executor = new ThreadPoolExecutor(1,1,0,TimeUnit.SECONDS,new ArrayBlockingQueue<>(8), task -> {
        Thread thread = new Thread(task,"dataset-generation-worker"); thread.setDaemon(true); return thread;
    });
    public DatasetGenerationJobs(DataManagementService data, DataTrainingPublisher publisher, DataMediaStorage media, TrainingDatasetArtifactService artifacts) {
        this.data=data; this.publisher=publisher; this.media=media; this.artifacts=artifacts;
    }
    public synchronized DatasetGenerationReport submit(Long datasetId) {
        data.project(datasetId); String tenant = data.tenant();
        return enqueue(new Job(tenant, datasetId, Mode.GENERATE, null));
    }

    public synchronized DatasetGenerationReport checkCurrent(Long datasetId, boolean generateIfReady) {
        data.project(datasetId);
        return enqueue(new Job(data.tenant(), datasetId, generateIfReady ? Mode.GENERATE_IF_READY : Mode.CHECK, null));
    }

    public synchronized DatasetGenerationReport generateFromCheck(Long datasetId, String checkId) {
        data.project(datasetId);
        String tenant = data.tenant();
        Job checked = jobs.get(checkId);
        if (checked == null || !checked.matches(tenant, datasetId) || (checked.mode != Mode.CHECK && checked.mode != Mode.GENERATE_IF_READY)
            || !"CHECKED".equals(checked.report.getStatus()) || checked.report.getCheckedFingerprint() == null)
            throw new ServiceException("未找到本项目可用的当前检查，请重新检查");
        if (checked.continuation != null) {
            Job previous = jobs.get(checked.continuation);
            if (previous == null) throw new ServiceException("生成回执已过期，请核对原项目的训练包");
            return previous.report;
        }
        if (System.currentTimeMillis() - checked.created > TimeUnit.HOURS.toMillis(1))
            throw new ServiceException("本次检查已过期，请重新检查");
        Job next = new Job(tenant, datasetId, Mode.CONFIRMED, checked.report.getCheckedFingerprint());
        DatasetGenerationReport result = enqueue(next);
        checked.continuation = result.getJobId();
        return result;
    }

    public synchronized DatasetGenerationReport review(Long datasetId) {
        data.project(datasetId); String tenant = data.tenant();
        Optional<Job> cached = jobs.values().stream().filter(job -> job.matches(tenant, datasetId) && job.mode != Mode.CHECK
            && job.completed != 0 && Arrays.asList("READY", "BLOCKED").contains(job.report.getStatus()))
            .max(Comparator.comparingLong(job -> job.completed));
        if (cached.isPresent()) return get(datasetId, cached.get().id);
        for (Job job : jobs.values()) if (job.mode == Mode.REPORT && job.matches(tenant, datasetId) && job.completed == 0) return job.report;
        TrainingDatasetArtifact saved = artifacts.latestReady(datasetId);
        return enqueue(new Job(tenant, datasetId, Mode.REPORT, saved.getReference()));
    }

    private DatasetGenerationReport enqueue(Job next) {
        for (Job pending : jobs.values()) {
            if (!pending.matches(next.tenant, next.dataset) || !pending.active()) continue;
            if (pending.mode == next.mode && Objects.equals(pending.input, next.input)) return pending.report;
            if (pending.mode.writes && next.mode.writes) throw new ServiceException("本项目已有训练包生成任务，请先核对该任务结果");
        }
        long now = System.currentTimeMillis();
        jobs.values().removeIf(job -> job.completed != 0 && now-job.completed > TimeUnit.HOURS.toMillis(1));
        if (jobs.size() >= 200) jobs.values().stream().filter(job -> job.completed != 0).min(Comparator.comparingLong(job -> job.completed)).ifPresent(job -> jobs.remove(job.id));
        jobs.put(next.id, next);
        try { executor.execute(() -> execute(next)); }
        catch (RejectedExecutionException ex) { jobs.remove(next.id); throw new ServiceException("训练包队列已满，请稍后重试"); }
        return next.report;
    }
    private List<Map<String, Object>> previews(Long datasetId, List<Map<String, Object>> issues) {
        List<Map<String, Object>> result = new ArrayList<>();
        for (Map<String, Object> issue : issues) {
            Map<String, Object> row = new LinkedHashMap<>(issue);
            try { row.put("previewUrl",media.preview(data.sample(datasetId,Long.valueOf(row.get("imageId").toString())).getLocalPath())); }
            catch (Exception ignored) { row.remove("previewUrl"); }
            result.add(row);
        }
        return result;
    }
    public DatasetGenerationReport get(Long datasetId, String id) {
        data.project(datasetId); Job job = jobs.get(id);
        if (job == null || !job.tenant.equals(data.tenant()) || !job.dataset.equals(datasetId))
            throw new ServiceException("生成进度已过期、服务已重启或无权访问，请刷新数据集查看已生成版本");
        DatasetGenerationReport response = new DatasetGenerationReport();
        org.springframework.beans.BeanUtils.copyProperties(job.report, response);
        response.setCorrections(previews(datasetId, response.getCorrections()));
        response.setErrors(previews(datasetId, response.getErrors()));
        return response;
    }
    private void execute(Job job) {
        try {
            TenantContextHolder.setTenantId(job.tenant);
            DatasetGenerationReport running = new DatasetGenerationReport(); running.setStatus("RUNNING"); running.setJobId(job.id); running.setDatasetId(job.dataset.toString()); job.report=running;
            DatasetGenerationReport result;
            switch (job.mode) {
                case REPORT: result = artifacts.readGenerationReport(job.dataset, job.input); break;
                case GENERATE: result = publisher.generate(job.dataset); break;
                default: result = publisher.checkCurrent(job.dataset, job.mode == Mode.GENERATE_IF_READY, job.input);
            }
            result.setJobId(job.id); result.setOriginalJson(null); result.setPrepared(null); job.report=result;
        } catch (Exception ex) {
            DatasetGenerationReport failed = new DatasetGenerationReport(); failed.setStatus("FAILED"); failed.setJobId(job.id); failed.setDatasetId(job.dataset.toString());
            failed.setMessage(ex instanceof ServiceException ? ex.getMessage() : job.mode == Mode.REPORT ? "生成检查清单读取失败，请稍后重试；原训练包未改动" : "未能完成训练包检查或生成，请核对原项目"); job.report=failed;
        } finally { job.completed=System.currentTimeMillis(); TenantContextHolder.clear(); }
    }
    @PreDestroy public void close() { executor.shutdown(); }
    private enum Mode {
        GENERATE(true), REPORT(false), CHECK(false), GENERATE_IF_READY(true), CONFIRMED(true);
        final boolean writes;
        Mode(boolean writes) { this.writes = writes; }
    }
    private static class Job {
        final String id=UUID.randomUUID().toString(); final String tenant; final Long dataset;
        volatile DatasetGenerationReport report; volatile long completed;
        final Mode mode;
        final String input;
        final long created = System.currentTimeMillis();
        String continuation;
        boolean matches(String tenant, Long dataset) { return this.tenant.equals(tenant) && this.dataset.equals(dataset); }
        boolean active() { String state = report.getStatus(); return "QUEUED".equals(state) || "RUNNING".equals(state); }
        Job(String tenant, Long dataset, Mode mode, String input) {
            this.mode=mode; this.input=input;
            this.tenant=tenant; this.dataset=dataset; report=new DatasetGenerationReport(); report.setStatus("QUEUED"); report.setJobId(id); report.setDatasetId(dataset.toString());
        }
    }
}
