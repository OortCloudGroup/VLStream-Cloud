package com.ruoyi.vlstream.test.vlstream.audio;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.vlstream.test.vlstream.cloudai.CloudAiService;
import com.ruoyi.vlstream.test.vlstream.data.AnnotationTaskType;
import com.ruoyi.vlstream.test.vlstream.data.SampleMediaInspector;
import com.ruoyi.vlstream.test.vlstream.mapper.VlsAlgorithmModelMapper;
import com.ruoyi.vlstream.test.vlstream.pojo.entity.AlgorithmModel;
import com.ruoyi.vlstream.test.vlstream.service.ModelArtifactObjectStore;
import com.ruoyi.vlstream.test.vlstream.service.ModelArtifactObjectStore.StoredArtifact;
import com.ruoyi.vlstream.test.vlstream.service.ModelClassFileService;
import lombok.RequiredArgsConstructor;
import org.apache.commons.codec.digest.DigestUtils;
import org.apache.commons.compress.archivers.zip.ZipArchiveEntry;
import org.apache.commons.compress.archivers.zip.ZipFile;
import org.apache.commons.lang3.StringUtils;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Service;
import org.springframework.util.FileSystemUtils;
import org.springframework.util.StreamUtils;
import org.springframework.web.multipart.MultipartFile;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FilterOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Enumeration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;

@Service
@RequiredArgsConstructor
public class AudioLocalModelRuntime {
    public static final String WAKEUP = AnnotationTaskType.SPEECH_WAKEUP.getCode();
    public static final String CLASSIFICATION = AnnotationTaskType.SOUND_CLASSIFICATION.getCode();
    public static final String VOICEPRINT = AnnotationTaskType.VOICEPRINT_RECOGNITION.getCode();
    public static final String ASR = AnnotationTaskType.SPEECH_RECOGNITION.getCode();
    public static final String TRANSLATION = AnnotationTaskType.SPEECH_TRANSLATION.getCode();
    public static final String SYNTHESIS = AnnotationTaskType.SPEECH_SYNTHESIS.getCode();
    private static final List<String> ALL_TASKS = Arrays.asList(
        CLASSIFICATION, WAKEUP, VOICEPRINT, ASR, TRANSLATION, SYNTHESIS);
    private static final long MODEL_LIMIT = 500L * 1024 * 1024;
    private static final long TEST_AUDIO_LIMIT = 500L * 1024 * 1024;
    private static final String SCRIPT = "audio_monitor_worker.py";
    private static final ObjectMapper JSON = new ObjectMapper().enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
    private final AudioMonitorProperties props;
    private final ModelArtifactObjectStore store;
    private final VlsAlgorithmModelMapper models;
    private JsonNode cachedProbe;
    private long probeTime;

    public static String task(String category) {
        if (category == null) throw new ServiceException("不支持的音频任务类型");
        for (AnnotationTaskType type : AnnotationTaskType.values()) {
            if (type.isAudio() && (type.getCode().equals(category) || type.getModelTask().equals(category))) {
                return type.getCode();
            }
        }
        throw new ServiceException("不支持的音频任务类型：" + category);
    }

    public Path workDir() throws IOException {
        return Files.createDirectories(Paths.get(props.getWorkDir()).toAbsolutePath().normalize());
    }

    private synchronized Path worker() throws IOException {
        Path path = workDir().resolve(SCRIPT);
        byte[] script;
        try (InputStream input = new ClassPathResource("audio-monitor/" + SCRIPT).getInputStream()) {
            script = StreamUtils.copyToByteArray(input);
        }
        if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS) || Files.size(path) != script.length
                || !Arrays.equals(script, Files.readAllBytes(path))) {
            Path temporary = Files.createTempFile(workDir(), "worker-", ".tmp");
            try {
                Files.write(temporary, script);
                Files.move(temporary, path, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } finally {
                Files.deleteIfExists(temporary);
            }
        }
        return path;
    }

    Process start(List<String> arguments) throws IOException {
        List<String> command = new ArrayList<>(Arrays.asList(props.getPython(), worker().toString()));
        for (String argument : arguments) {
            command.add(File.separatorChar == '\\' ? argument.replaceAll("(\\\\*)\"", "$1$1\\\\\"") : argument);
        }
        ProcessBuilder builder = new ProcessBuilder(command);
        builder.environment().put("PYTHONUTF8", "1");
        builder.environment().put("PYTHONDONTWRITEBYTECODE", "1");
        builder.redirectError(new File(File.separatorChar == '\\' ? "NUL" : "/dev/null"));
        return builder.start();
    }

    private JsonNode execute(List<String> arguments, int seconds) {
        Process process = null;
        try {
            process = start(arguments);
            final InputStream stdout = process.getInputStream();
            FutureTask<JsonNode> result = new FutureTask<>(() -> {
                try (InputStream input = stdout; ByteArrayOutputStream bytes = new ByteArrayOutputStream()) {
                    copy(input, bytes, 1024 * 1024);
                    return JSON.readTree(bytes.toByteArray());
                }
            });
            Thread reader = new Thread(result, "audio-inference-result");
            reader.setDaemon(true);
            reader.start();
            if (!process.waitFor(seconds, TimeUnit.SECONDS)) throw new ServiceException("音频推理超时");
            JsonNode output = result.get(1, TimeUnit.SECONDS);
            if (process.exitValue() != 0 || output == null || !output.isObject()) throw new IOException();
            return output;
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new ServiceException("音频推理已中断");
        } catch (ServiceException failure) {
            throw failure;
        } catch (Exception failure) {
            throw new ServiceException("本地音频处理失败，请检查 Python 依赖、模型、关键词和音频格式");
        } finally {
            if (process != null && process.isAlive()) process.destroyForcibly();
        }
    }

    public JsonNode probe() {
        return probe(false);
    }

    public synchronized JsonNode probe(boolean force) {
        if (force || cachedProbe == null || System.nanoTime() - probeTime > TimeUnit.SECONDS.toNanos(30)) {
            try {
                cachedProbe = execute(Collections.singletonList("probe"), 15);
            } catch (ServiceException unavailable) {
                ObjectNode result = JSON.createObjectNode().put("ready", false).put("pythonVersion", "");
                result.putObject("capabilities").put("kws", false).put("onnxClassifier", false).put("streamDecode", false);
                result.putArray("missing").add("python");
                cachedProbe = result;
            }
            probeTime = System.nanoTime();
        }
        return cachedProbe.deepCopy();
    }

    private static String artifactPath(AlgorithmModel model) {
        if (model == null) return null;
        if (model.getTrainingId() != null) {
            return StringUtils.trimToNull(model.getOnnxModelPath());
        }
        return StringUtils.trimToNull(model.getModelPath());
    }

    private static boolean supported(AlgorithmModel model) {
        if (model == null || !ALL_TASKS.contains(model.getAnnotationType())) return false;
        String path = artifactPath(model);
        if (path == null || path.contains("/../") || path.contains("/./")) return false;
        if (model.getTrainingId() != null) {
            return path.matches("cloud-training/[^/\\\\]+/[^/\\\\]+/weights/best\\.onnx");
        }
        boolean isZip = path.toLowerCase(Locale.ROOT).endsWith(".zip");
        if (isZip) {
            return WAKEUP.equals(model.getAnnotationType())
                && path.matches("imports/[^/\\\\]+/(?:audio/)?[^/\\\\]+\\.(?i:zip)");
        }
        return path.matches("imports/[^/\\\\]+/(?:audio/)?[^/\\\\]+\\.(?i:onnx)");
    }

    private static boolean ready(StoredArtifact artifact) {
        return artifact != null && artifact.getFileSize() > 0 && artifact.getFileSize() <= MODEL_LIMIT
            && artifact.getSha256() != null && artifact.getSha256().matches("[0-9a-f]{64}");
    }

    public AlgorithmModel requireModel(Long id, String taskType) {
        String tenant = CloudAiService.tenant();
        AlgorithmModel model = id == null ? null : models.selectById(id);
        if (model == null || !tenant.equals(model.getTenantId()) || !Integer.valueOf(0).equals(model.getIsDeleted())
                || !task(taskType).equals(model.getAnnotationType()) || !supported(model)) {
            throw new ServiceException("请选择当前租户已训练或导入且任务匹配的 ONNX 模型或音频模型包");
        }
        if (!ready(store.find(tenant, artifactPath(model)))) throw new ServiceException("音频模型归档未就绪");
        return model;
    }

    public List<Map<String, Object>> listLocalModels(String taskType) {
        String tenant = CloudAiService.tenant();
        List<String> types = StringUtils.isBlank(taskType) ? ALL_TASKS
            : Collections.singletonList(task(taskType));
        List<AlgorithmModel> rows = models.selectList(Wrappers.<AlgorithmModel>lambdaQuery()
            .eq(AlgorithmModel::getTenantId, tenant).eq(AlgorithmModel::getIsDeleted, 0)
            .in(AlgorithmModel::getAnnotationType, types).orderByDesc(AlgorithmModel::getId));
        List<Map<String, Object>> result = new ArrayList<>();
        JsonNode capabilities = probe().path("capabilities");
        for (AlgorithmModel model : rows) {
            if (!tenant.equals(model.getTenantId()) || !types.contains(model.getAnnotationType())) continue;
            String path = artifactPath(model);
            if (path == null || !supported(model)) continue;
            boolean isZip = path.toLowerCase(Locale.ROOT).endsWith(".zip");
            boolean archived = ready(store.find(tenant, path));
            boolean available = capabilities.path(isZip ? "kws" : "onnxClassifier").asBoolean();
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", String.valueOf(model.getId()));
            item.put("modelId", String.valueOf(model.getId()));
            item.put("algorithmId", String.valueOf(model.getAlgorithmId()));
            item.put("modelName", model.getModelName());
            item.put("version", model.getVersion());
            item.put("taskType", model.getAnnotationType());
            item.put("modelFormat", model.getTrainingId() != null ? "onnx" : model.getModelFormat());
            item.put("source", model.getTrainingId() != null ? "trained" : "imported");
            item.put("archived", archived);
            item.put("ready", archived && available);
            item.put("message", !archived ? "归档未就绪"
                : !available ? "缺少 Python 依赖" : "已就绪");
            result.add(item);
        }
        return result;
    }

    public synchronized Path prepareModelDir(String tenant, AlgorithmModel model) throws IOException {
        if (model == null || !CloudAiService.tenant().equals(tenant) || !tenant.equals(model.getTenantId()) || !supported(model)) {
            throw new ServiceException("音频模型归属或格式无效", 403);
        }
        String path = artifactPath(model);
        StoredArtifact binary = store.find(tenant, path);
        StoredArtifact config = store.find(tenant, ModelClassFileService.storagePath(path));
        if (config == null && model.getModelPath() != null && !model.getModelPath().equals(path)) {
            config = store.find(tenant, ModelClassFileService.storagePath(model.getModelPath()));
        }
        if (!ready(binary) || (config != null && (!ready(config) || config.getFileSize() > 1024 * 1024))) {
            throw new ServiceException("音频模型归档未就绪");
        }
        boolean zip = path.toLowerCase(Locale.ROOT).endsWith(".zip");
        String key = ModelArtifactObjectStore.hash(tenant + ":" + zip + ":" + binary.getSha256() + ":"
            + (config == null ? "" : config.getSha256()));
        Path cache = Files.createDirectories(workDir().resolve("models"));
        Path target = cache.resolve(key);
        if (Files.isDirectory(target, LinkOption.NOFOLLOW_LINKS)) return target;
        Path stage = Files.createTempDirectory(cache, "extract-");
        try {
            Path weights = stage.resolve(zip ? "archive.zip" : "model.onnx");
            download(binary, weights);
            if (zip) {
                extract(weights, stage);
                Files.delete(weights);
            }
            if (config != null) {
                Files.deleteIfExists(stage.resolve("data.yaml"));
                download(config, stage.resolve("data.yaml"));
            }
            Files.move(stage, target, StandardCopyOption.ATOMIC_MOVE);
            return target;
        } finally {
            FileSystemUtils.deleteRecursively(stage);
        }
    }

    private void download(StoredArtifact artifact, Path file) throws IOException {
        try (OutputStream output = new FilterOutputStream(Files.newOutputStream(file, StandardOpenOption.CREATE_NEW)) {
            private long remaining = artifact.getFileSize();

            @Override
            public void write(byte[] bytes, int offset, int length) throws IOException {
                if ((remaining -= length) < 0) throw new IOException("模型长度超出归档记录");
                out.write(bytes, offset, length);
            }

            @Override
            public void write(int value) throws IOException {
                if (--remaining < 0) throw new IOException("模型长度超出归档记录");
                out.write(value);
            }
        }) {
            store.stream(artifact, output);
        }
        try (InputStream input = Files.newInputStream(file)) {
            if (Files.size(file) != artifact.getFileSize() || !artifact.getSha256().equals(DigestUtils.sha256Hex(input))) {
                throw new IOException("模型归档校验失败");
            }
        }
    }

    static void extract(Path file, Path root) throws IOException {
        long remaining = MODEL_LIMIT;
        int count = 0;
        try (ZipFile zip = new ZipFile(file.toFile())) {
            Enumeration<ZipArchiveEntry> entries = zip.getEntries();
            while (entries.hasMoreElements()) {
                ZipArchiveEntry entry = entries.nextElement();
                String name = entry.getName().replace('\\', '/');
                Path output = root.resolve(name).normalize();
                if (++count > 64 || entry.isUnixSymlink() || name.contains(":") || name.startsWith("/")
                        || Arrays.asList(name.split("/")).contains("..") || !output.startsWith(root) || entry.getSize() > remaining) {
                    throw new IOException("音频模型包路径或大小无效");
                }
                if (entry.isDirectory()) continue;
                Files.createDirectories(output.getParent());
                try (InputStream input = zip.getInputStream(entry);
                     OutputStream destination = Files.newOutputStream(output, StandardOpenOption.CREATE_NEW)) {
                    remaining -= copy(input, destination, remaining);
                }
            }
        }
    }

    private static long copy(InputStream input, OutputStream destination, long limit) throws IOException {
        byte[] buffer = new byte[65536];
        long total = 0;
        int length;
        while ((length = input.read(buffer)) != -1) {
            total += length;
            if (total > limit) throw new IOException("音频处理数据过大");
            destination.write(buffer, 0, length);
        }
        return total;
    }

    public static SampleMediaInspector.Inspection inspect(MultipartFile audio, Path path, SampleMediaInspector inspector) throws IOException {
        if (audio == null || audio.isEmpty() || audio.getSize() > TEST_AUDIO_LIMIT) {
            throw new ServiceException("请上传不超过 500 MiB 的音频");
        }
        String name = StringUtils.defaultString(audio.getOriginalFilename());
        if (!name.matches("(?i).+\\.(wav|mp3|m4a|ogg|flac|webm)")) throw new ServiceException("请上传支持的音频格式");
        try (InputStream input = audio.getInputStream(); OutputStream output = Files.newOutputStream(path)) {
            copy(input, output, TEST_AUDIO_LIMIT);
        }
        SampleMediaInspector.Inspection meta = inspector.inspectFile(name, path);
        if (!"audio".equals(meta.getMediaType())) throw new ServiceException("只能测试音频文件");
        return meta;
    }

    public JsonNode runFileInference(AlgorithmModel model, String taskType, Path inputAudio, String keywordsText,
                                     List<String> targetLabels, double threshold, Path clipOut, int preSec, int postSec) throws IOException {
        if (!task(taskType).equals(model.getAnnotationType()) || !(threshold > 0 && threshold <= 1)) {
            throw new ServiceException("音频模型或置信度无效");
        }
        Path directory = prepareModelDir(CloudAiService.tenant(), model);
        List<String> arguments = new ArrayList<>(Arrays.asList("test-file", "--task", taskType, "--model-dir", directory.toString(),
            "--input", inputAudio.toString(), "--threshold", String.valueOf(threshold), "--pre-sec", String.valueOf(preSec),
            "--post-sec", String.valueOf(postSec)));
        if (StringUtils.isNotBlank(keywordsText)) arguments.add("--keywords-text=" + keywordsText);
        if (targetLabels != null && !targetLabels.isEmpty()) arguments.add("--target-labels-json=" + JSON.writeValueAsString(targetLabels));
        if (clipOut != null) Collections.addAll(arguments, "--clip-out", clipOut.toString());
        JsonNode result = execute(arguments, 180);
        if (!result.path("triggered").isBoolean() || !result.path("matches").isArray() || !result.path("durationMs").isIntegralNumber()) {
            throw new ServiceException("音频推理返回格式错误");
        }
        return result;
    }

    public JsonNode runTextSynthesis(AlgorithmModel model, String text, Path wavOut) throws IOException {
        if (!SYNTHESIS.equals(model.getAnnotationType()) || StringUtils.isBlank(text) || text.length() > 4000) {
            throw new ServiceException("语音合成模型或文本无效");
        }
        Path directory = prepareModelDir(CloudAiService.tenant(), model);
        List<String> arguments = Arrays.asList("synthesize", "--model-dir", directory.toString(),
            "--text=" + text.trim(), "--wav-out", wavOut.toString());
        JsonNode result = execute(arguments, 120);
        if (!result.path("wavSize").isIntegralNumber() || result.path("wavSize").asLong() <= 0 || !Files.isRegularFile(wavOut)) {
            throw new ServiceException("语音合成未生成有效 WAV 音频");
        }
        return result;
    }
}
