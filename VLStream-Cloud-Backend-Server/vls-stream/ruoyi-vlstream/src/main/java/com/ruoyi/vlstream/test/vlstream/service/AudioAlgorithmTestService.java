package com.ruoyi.vlstream.test.vlstream.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.vlstream.test.vlstream.audio.AudioLocalModelRuntime;
import com.ruoyi.vlstream.test.vlstream.cloudai.CloudAiService;
import com.ruoyi.vlstream.test.vlstream.pojo.entity.AlgorithmModel;
import com.ruoyi.vlstream.test.vlstream.pojo.entity.LlmProvider;
import lombok.RequiredArgsConstructor;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Service;
import com.ruoyi.vlstream.test.vlstream.pojo.entity.Algorithm;
import com.ruoyi.vlstream.test.vlstream.enums.AlgorithmCategoryEnum;
import com.ruoyi.vlstream.test.vlstream.data.SampleMediaInspector;
import org.springframework.web.multipart.MultipartFile;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class AudioAlgorithmTestService {
    private static final ObjectMapper JSON = new ObjectMapper();
    private final IVlsAlgorithmService algorithms;
    private final SharedAlgorithmCatalog shared;
    private final LlmReviewManagementService management;
    private final LlmSystemProviderService system;
    private final OpenAiVisionClient vision;
    private final OpenAiAudioClient audio;
    private final SampleMediaInspector inspector;
    private final AudioLocalModelRuntime runtime;

    @lombok.Data
    public static class TestRequest {
        private String engine = "relay";
        private Long modelId;
        private Double confidence;
        private Long providerId;
        private String modelName;
        private String text;
        private String voice;
        private String responseFormat;
        private String language;
        private String targetLanguage;
        private String wakeWord;
        private String candidateLabels;
        private String prompt;
        private MultipartFile file;
    }

    public List<LlmProvider> listProviders() {
        return management.listProviders().stream().filter(provider -> !provider.isVisionProvider()).collect(Collectors.toList());
    }

    public Map<String, Object> localModels(String category) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("runtime", runtime.probe());
        result.put("models", runtime.listLocalModels(category));
        return result;
    }

    public List<String> listModels(Long providerId) {
        LlmProvider selected = provider(providerId);
        selected.setBaseUrl(OpenAiAudioClient.normalizeApiRoot(selected.getBaseUrl()));
        return vision.listModels(selected);
    }

    private LlmProvider provider(Long id) {
        if (id == null) throw new ServiceException("请选择中转服务");
        if (LlmSystemProviderService.VISION_ID.equals(id)) throw new ServiceException("视觉模型不支持音频输入或语音合成");
        LlmProvider provider = management.getProvider(id);
        if (provider == null || !Boolean.TRUE.equals(provider.getEnabled())) throw new ServiceException("中转服务不存在或未启用");
        if ((system.isSystemProvider(provider) || Boolean.TRUE.equals(provider.getSystemProvider())) && !system.isAuthorized(provider))
            throw new ServiceException("请先授权 OortCloud 中转服务");
        if (StringUtils.isBlank(provider.getApiKeyCiphertext())) throw new ServiceException("请配置中转 API Key");
        return provider;
    }

    public Map<String, Object> runTest(Long algorithmId, TestRequest request) {
        Algorithm algorithm = algorithms.getById(algorithmId);
        if (algorithm == null) algorithm = shared.visible(algorithmId);
        if (algorithm == null || algorithm.getCategory() == null || !algorithm.getCategory().isAudio())
            throw new ServiceException("请选择有权访问的音频算法");
        if ("local".equals(request.engine)) return local(algorithm, request);
        if (!"relay".equals(StringUtils.defaultIfBlank(request.engine, "relay"))) throw new ServiceException("音频测试引擎无效");
        LlmProvider provider = provider(request.providerId);
        String model = StringUtils.trimToEmpty(StringUtils.defaultIfBlank(request.modelName, provider.getModelName()));
        if (model.isEmpty() || model.length() > 200) throw new ServiceException("模型名称须为 1 至 200 个字符");
        AlgorithmCategoryEnum task = algorithm.getCategory();
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("task", task.getCode());
        result.put("providerName", provider.getName());
        result.put("modelName", model);
        long start = System.nanoTime();
        if (task == AlgorithmCategoryEnum.speechSynthesis) {
            String text = StringUtils.trimToEmpty(request.text);
            if (text.isEmpty() || text.length() > 4000) throw new ServiceException("合成文本须为 1 至 4000 个字符");
            String format = StringUtils.defaultIfBlank(request.responseFormat, "mp3").trim().toLowerCase(Locale.ROOT);
            if (!Arrays.asList("mp3", "wav", "opus", "flac").contains(format)) throw new ServiceException("不支持的音频输出格式");
            OpenAiAudioClient.SpeechResult speech = audio.synthesize(provider, model, text, StringUtils.defaultIfBlank(request.voice, "alloy"), format);
            result.put("audioBase64", Base64.getEncoder().encodeToString(speech.getBytes()));
            result.put("audioMimeType", speech.getMimeType());
            result.put("audioFilename", speech.getFilename());
        } else {
            analyze(task, request, provider, model, result);
        }
        result.put("durationMs", (System.nanoTime() - start) / 1000000);
        return result;
    }

    private Map<String, Object> local(Algorithm algorithm, TestRequest request) {
        String category = algorithm.getCategory().getCode();
        String task = AudioLocalModelRuntime.task(category);
        String tenant = CloudAiService.tenant();
        if (algorithm.getTenantId() != null && !tenant.equals(algorithm.getTenantId())
                && !Boolean.TRUE.equals(algorithm.getCatalogSeed())) {
            throw new ServiceException("算法不属于当前租户", 403);
        }
        AlgorithmModel model = runtime.requireModel(request.modelId, task);
        if (AudioLocalModelRuntime.SYNTHESIS.equals(task)) {
            String text = StringUtils.trimToEmpty(request.text);
            if (text.isEmpty() || text.length() > 4000) throw new ServiceException("合成文本须为 1 至 4000 个字符");
            try {
                Path wavOut = Files.createTempFile(runtime.workDir(), "tts-", ".wav");
                try {
                    long start = System.nanoTime();
                    JsonNode output = runtime.runTextSynthesis(model, text, wavOut);
                    byte[] wavBytes = Files.readAllBytes(wavOut);
                    Map<String, Object> result = new LinkedHashMap<>();
                    result.put("engine", "local");
                    result.put("task", category);
                    result.put("modelName", model.getModelName());
                    result.put("audioBase64", Base64.getEncoder().encodeToString(wavBytes));
                    result.put("audioMimeType", "audio/wav");
                    result.put("audioFilename", "synthesis.wav");
                    result.put("audioDurationMs", output.path("durationMs").asInt());
                    result.put("durationMs", (System.nanoTime() - start) / 1000000);
                    return result;
                } finally {
                    Files.deleteIfExists(wavOut);
                }
            } catch (IOException failure) {
                throw new ServiceException("本地语音合成失败，请检查模型归档与依赖");
            }
        }
        double confidence = request.confidence == null ? 0.5 : request.confidence;
        if (!(confidence > 0 && confidence <= 1)) throw new ServiceException("置信度须大于 0 且不超过 1");
        if (StringUtils.length(request.wakeWord) > 500 || StringUtils.length(request.candidateLabels) > 4000) {
            throw new ServiceException("关键词或候选标签过长");
        }
        List<String> labels = Arrays.stream(StringUtils.defaultString(request.candidateLabels).split("[,，\\r\\n]"))
            .map(String::trim).filter(StringUtils::isNotBlank).distinct().collect(Collectors.toList());
        try {
            Path input = Files.createTempFile(runtime.workDir(), "test-", ".audio");
            try {
                SampleMediaInspector.Inspection meta = AudioLocalModelRuntime.inspect(request.file, input, inspector);
                JsonNode output = runtime.runFileInference(model, task, input, request.wakeWord, labels, confidence, null, 5, 5);
                Map<String, Object> result = new LinkedHashMap<>();
                result.put("engine", "local");
                result.put("task", category);
                result.put("modelName", model.getModelName());
                result.put("durationMs", output.path("durationMs").asLong());
                result.put("triggered", output.path("triggered").asBoolean());
                result.put("matches", output.path("matches"));
                result.put("audioMeta", meta);
                if (AudioLocalModelRuntime.WAKEUP.equals(task)) {
                    Set<String> words = new LinkedHashSet<>();
                    output.path("matches").forEach(match -> words.add(match.path("label").asText()));
                    result.put("matchedWords", new ArrayList<>(words));
                } else if (AudioLocalModelRuntime.ASR.equals(task)) {
                    result.put("transcript", output.path("transcript").asText(""));
                } else if (AudioLocalModelRuntime.TRANSLATION.equals(task)) {
                    result.put("transcript", output.path("transcript").asText(""));
                    result.put("translatedText", output.path("translatedText").asText(""));
                    if (output.hasNonNull("targetLanguage")) result.put("targetLanguage", output.path("targetLanguage").asText());
                } else if (AudioLocalModelRuntime.VOICEPRINT.equals(task)) {
                    result.put("predictions", output.path("matches"));
                    if (output.hasNonNull("speaker")) result.put("speaker", output.path("speaker").asText());
                } else {
                    result.put("predictions", output.path("matches"));
                }
                return result;
            } finally {
                Files.deleteIfExists(input);
            }
        } catch (IOException failure) {
            throw new ServiceException("无法读取音频或本地模型归档");
        }
    }

    private void analyze(AlgorithmCategoryEnum task, TestRequest request, LlmProvider provider, String model, Map<String, Object> result) {
        MultipartFile file = request.file;
        if (file == null || file.isEmpty() || file.getSize() > 25 * 1024 * 1024) throw new ServiceException("请上传不超过 25 MiB 的音频");
        String name = StringUtils.defaultString(file.getOriginalFilename());
        if (!name.matches("(?i).+\\.(wav|mp3|m4a|ogg|flac|webm)")) throw new ServiceException("请上传 WAV、MP3、M4A、OGG、FLAC 或 WebM 音频");
        byte[] bytes;
        try {
            bytes = file.getBytes();
        } catch (IOException ex) {
            throw new ServiceException("无法读取音频文件");
        }
        SampleMediaInspector.Inspection meta = inspector.inspect(name, bytes);
        if (!"audio".equals(meta.getMediaType())) throw new ServiceException("只能测试音频文件");
        result.put("audioMeta", meta);
        String mime = meta.getContentType();
        switch (task) {
            case speechRecognition:
                result.put("transcript", audio.transcribe(provider, model, bytes, name, mime, request.language, request.prompt));
                break;
            case speechWakeup:
                String words = StringUtils.trimToEmpty(request.wakeWord);
                if (words.length() > 200) throw new ServiceException("唤醒词不能超过 200 字符");
                List<String> candidates = Arrays.stream(words.split("[,，]")).map(String::trim)
                    .filter(word -> !normalize(word).isEmpty()).distinct().collect(Collectors.toList());
                if (candidates.isEmpty()) throw new ServiceException("请输入有效唤醒词");
                String transcript = audio.transcribe(provider, model, bytes, name, mime, request.language, request.prompt);
                String normalized = normalize(transcript);
                List<String> matches = candidates.stream().filter(word -> normalized.contains(normalize(word))).collect(Collectors.toList());
                result.put("transcript", transcript);
                result.put("wakeWords", candidates);
                result.put("matchedWords", matches);
                result.put("triggered", !matches.isEmpty());
                break;
            case speechTranslation:
                String target = StringUtils.defaultIfBlank(request.targetLanguage, "zh-CN").trim();
                result.put("targetLanguage", target);
                if (target.matches("(?i)en|en-US|en-GB|english|英语|英文") && StringUtils.containsIgnoreCase(model, "whisper")) {
                    result.put("transcript", "");
                    result.put("translatedText", audio.translateAudio(provider, model, bytes, name, mime, request.prompt));
                } else {
                    String source = audio.transcribe(provider, model, bytes, name, mime, request.language, request.prompt);
                    result.put("transcript", source);
                    result.put("translatedText", audio.translateText(provider, model, source, target));
                }
                break;
            case soundClassification:
            case voiceprintRecognition:
                String instruction = task == AlgorithmCategoryEnum.soundClassification ? "分析声音类别。" : "分析说话人声学特征，无参考声纹时不能推断真实身份。";
                String raw = audio.analyzeAudioChat(provider, model, instruction
                    + "仅返回 JSON 对象，含 labels 数组、speaker、confidence 和 summary。无法判断时说明原因，不编造结论。",
                    "候选标签：" + StringUtils.defaultString(request.candidateLabels) + "。" + StringUtils.defaultString(request.prompt),
                    bytes, name.substring(name.lastIndexOf('.') + 1).toLowerCase(Locale.ROOT));
                predictions(raw, result);
                break;
            default: throw new ServiceException("不支持的音频任务");
        }
    }

    private String normalize(String value) {
        return value.toLowerCase(Locale.ROOT).replaceAll("[\\p{P}\\p{Z}\\s]+", "");
    }

    private void predictions(String raw, Map<String, Object> result) {
        result.put("rawText", raw);
        result.put("summary", raw);
        result.put("predictions", Collections.emptyList());
        try {
            JsonNode parsed = JSON.readTree(raw.trim().replaceFirst("(?i)^```(?:json)?", "").replaceFirst("```$", ""));
            JsonNode labels = parsed.isArray() ? parsed : parsed.path("labels");
            if (labels.isArray()) result.put("predictions", labels);
            if (parsed.path("summary").isTextual()) result.put("summary", parsed.get("summary").textValue());
            if (parsed.path("speaker").isTextual()) result.put("speaker", parsed.get("speaker").textValue());
            if (parsed.path("confidence").isNumber()) result.put("confidence", parsed.get("confidence").doubleValue());
        } catch (IOException ignored) { }
    }
}
