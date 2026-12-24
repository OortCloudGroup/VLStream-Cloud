/*
 * SPDX-FileCopyrightText: 2021 RuoYi-Flowable-Plus
 * SPDX-FileCopyrightText: 2026 OortCloud (https://vls.oortcloudsmart.com/en/)
 * SPDX-License-Identifier: MIT
 * Created by: RuoYi-Flowable-Plus
 * Updated by: ChaoQun Lei
 */

package com.ruoyi.vlstream.test.vlstream.enums;

import com.baomidou.mybatisplus.annotation.EnumValue;
import lombok.Getter;

/**
 * algorithm
 *
 * @author Administrator
 */
@Getter
public enum AlgorithmCategoryEnum {
    personDetect("personDetect", "行人检测算法", "vision"),
    detect("detect", "目标检测算法", "vision"),
    segment("segment", "实例分割算法", "vision"),
    semanticSeg("semanticSeg", "语义分割算法", "vision"),
    classify("classify", "图像分类算法", "vision"),
    pose("pose", "关键点检测算法", "vision"),
    obb("obb", "旋转目标检测算法", "vision"),
    faceDetect("faceDetect", "人脸识别算法", "vision"),
    speechRecognition("speechRecognition", "语音识别算法", "audio"),
    speechSynthesis("speechSynthesis", "语音合成算法", "audio"),
    soundClassification("soundClassification", "声音分类算法", "audio"),
    voiceprintRecognition("voiceprintRecognition", "声纹识别算法", "audio"),
    speechWakeup("speechWakeup", "语音唤醒算法", "audio"),
    speechTranslation("speechTranslation", "语音翻译算法", "audio");

	@EnumValue
    private final String code;
    private final String description;

    private final String modality;

    public boolean isAudio() { return "audio".equals(modality); }
    public boolean isVision() { return !isAudio(); }

    public static java.util.List<String> codesByModality(String modality) {
        return java.util.Arrays.stream(values()).filter(item -> item.modality.equals(modality))
            .map(AlgorithmCategoryEnum::getCode).collect(java.util.stream.Collectors.toList());
    }

    public String defaultInputFormat() {
        return isVision() ? "image" : this == speechSynthesis ? "text" : "audio";
    }

    public String defaultOutputFormat() {
        switch (this) {
            case speechRecognition:
            case speechTranslation: return "text";
            case speechSynthesis: return "audio";
            case speechWakeup: return "event";
            default: return isAudio() ? "label" : "json";
        }
    }

    AlgorithmCategoryEnum(String code, String description, String modality) {
        this.modality = modality;
        this.code = code;
        this.description = description;
    }

    /**
     * codeGet
     *
     * @param code
     * @return object
     */
    public static AlgorithmCategoryEnum of(String code) {
        if (code == null) {
            return null;
        }
        for (AlgorithmCategoryEnum algorithmCategoryEnum : values()) {
            if (algorithmCategoryEnum.getCode().equals(code)) {
                return algorithmCategoryEnum;
            }
        }
        return null;
    }
}
