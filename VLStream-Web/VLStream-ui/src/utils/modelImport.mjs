import { VISION_TASK_TYPES, AUDIO_TASK_TYPES, isAudioAnnotationType } from './algorithmTaxonomy.mjs'
export { TASK_GROUPS } from './algorithmTaxonomy.mjs'
export const modelImportTypes = [...VISION_TASK_TYPES, ...AUDIO_TASK_TYPES]
export const isAudioModelType = isAudioAnnotationType
export const AUDIO_MODEL_EXTENSIONS = ['pt', 'pth', 'onnx', 'bin', 'safetensors', 'zip']

export function modelImportId(value) {
    if (typeof value === 'number' && !Number.isSafeInteger(value)) return ''
    return /^[1-9]\d*$/.test(String(value ?? '')) ? String(value) : ''
}

export function algorithmModelType(algorithm) {
    return modelImportTypes.find(type => type.categories.includes(algorithm?.category))?.value
}

export function matchesImportAlgorithm(algorithm, { algorithmId, algorithmName, annotationType }) {
    return Boolean(modelImportId(algorithm?.id) && algorithmModelType(algorithm)
        && (!algorithmId || modelImportId(algorithmId) === modelImportId(algorithm.id))
        && (!algorithmName || algorithm.name === algorithmName)
        && (!annotationType || algorithmModelType(algorithm) === annotationType))
}

export function buildModelImport(form) {
    const algorithmId = modelImportId(form.algorithmId)
    const modelName = form.modelName.trim()
    const version = String(form.version)
    if (!modelImportTypes.some(type => type.value === form.annotationType) || !algorithmId || !modelName
        || modelName.length > 100 || !/^[1-9]\d*$/.test(version) || Number(version) > 2147483647) {
        throw new Error('请填写模型类型、所属算法、名称和正整数版本')
    }
    const zipMode = form.mode === 'zip'
    const audio = isAudioModelType(form.annotationType)
    if (audio) {
        const extension = /\.([^.]+)$/.exec(form.file?.name || '')?.[1].toLowerCase()
        if (zipMode ? !/\.zip$/i.test(form.archive?.name || '') : form.mode !== 'files' || !AUDIO_MODEL_EXTENSIONS.includes(extension)) {
            throw new Error('请选择有效的音频模型或 ZIP 文件')
        }
        if (!zipMode && form.dataYaml && !/\.(ya?ml|json)$/i.test(form.dataYaml.name)) throw new Error('配置文件须为 YAML 或 JSON')
    } else if (zipMode && !form.archive?.name.toLowerCase().endsWith('.zip')) {
        throw new Error('请选择包含一份 PT 和一份类别 YAML 的 ZIP 压缩包')
    }
    if (!audio && !zipMode && (form.mode !== 'files' || !form.file?.name.toLowerCase().endsWith('.pt')
        || !/\.ya?ml$/i.test(form.dataYaml?.name || ''))) {
        throw new Error('请选择 .pt 模型和 .yaml/.yml 类别配置')
    }
    const modelFile = zipMode ? form.archive : form.file
    if (modelFile.size > 500 * 1024 * 1024 || (!zipMode && form.dataYaml?.size > 1024 * 1024)) {
        throw new Error(audio ? '音频模型不能超过 500 MiB，配置不能超过 1 MiB' : '模型或 ZIP 不能超过 500 MiB，类别 YAML 不能超过 1 MiB')
    }
    const expected = { algorithmId, modelName, version, annotationType: form.annotationType }
    const payload = new FormData()
    for (const [key, value] of Object.entries(expected)) payload.append(key, value)
    payload.append('description', form.description || '')
    if (zipMode) payload.append('archive', modelFile)
    else {
        payload.append('file', modelFile)
        if (form.dataYaml) payload.append('dataYaml', form.dataYaml)
    }
    return { payload, expected }
}

export function verifiedModelImport(id, expected, detail) {
    const modelId = modelImportId(id)
    if (!modelId || modelImportId(detail?.id) !== modelId || modelImportId(detail.algorithmId) !== expected.algorithmId
        || detail.modelName !== expected.modelName || detail.annotationType !== expected.annotationType
        || String(detail.version) !== expected.version || detail.trainingId) {
        throw new Error('模型详情与本次导入不一致')
    }
    return { id: modelId, algorithmId: expected.algorithmId, annotationType: detail.annotationType,
        name: detail.modelName, modelName: detail.modelName, version: detail.version }
}
