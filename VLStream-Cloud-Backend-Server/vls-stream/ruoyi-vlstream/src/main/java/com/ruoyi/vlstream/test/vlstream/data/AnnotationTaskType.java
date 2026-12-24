package com.ruoyi.vlstream.test.vlstream.data;

import com.ruoyi.common.exception.ServiceException;
import java.util.Arrays;

/** Dataset task semantics are distinct from the geometry stored in each annotation instance. */
public enum AnnotationTaskType {
    CLASSIFICATION("image_classification", "classify", "图像分类", "vision"),
    DETECTION("object_detection", "detect", "物体检测", "vision"),
    INSTANCE_SEGMENTATION("instance_segmentation", "segment", "实例分割", "vision"),
    SEMANTIC_SEGMENTATION("semantic_segmentation", "semanticSeg", "语义分割", "vision"),
    SPEECH_RECOGNITION("speech_recognition", "speechRecognition", "语音识别", "audio"),
    SPEECH_SYNTHESIS("speech_synthesis", "speechSynthesis", "语音合成", "audio"),
    SOUND_CLASSIFICATION("sound_classification", "soundClassification", "声音分类", "audio"),
    VOICEPRINT_RECOGNITION("voiceprint_recognition", "voiceprintRecognition", "声纹识别", "audio"),
    SPEECH_WAKEUP("speech_wakeup", "speechWakeup", "语音唤醒", "audio"),
    SPEECH_TRANSLATION("speech_translation", "speechTranslation", "语音翻译", "audio");

    private final String code;
    private final String modelTask;
    private final String label;

    private final String modality;

    public String getModality() { return modality; }
    public boolean isAudio() { return "audio".equals(modality); }
    public boolean isVision() { return !isAudio(); }
    public boolean isAudioText() {
        return this == SPEECH_RECOGNITION || this == SPEECH_SYNTHESIS || this == SPEECH_TRANSLATION;
    }
    public boolean isAudioLabel() { return isAudio() && !isAudioText(); }
    public static boolean isAudioCode(String code) {
        return Arrays.stream(values()).anyMatch(task -> task.isAudio() && task.code.equals(code));
    }

    AnnotationTaskType(String code, String modelTask, String label, String modality) {
        this.modality = modality;
        this.code = code;
        this.modelTask = modelTask;
        this.label = label;
    }

    public String getCode() { return code; }
    public String getModelTask() { return modelTask; }
    public String getLabel() { return label; }
    public boolean isMask() { return this == INSTANCE_SEGMENTATION || this == SEMANTIC_SEGMENTATION; }

    public static AnnotationTaskType of(String code) {
        return Arrays.stream(values()).filter(type -> type.code.equals(code)).findFirst()
            .orElseThrow(() -> new ServiceException("不支持的标注任务类型"));
    }
}
