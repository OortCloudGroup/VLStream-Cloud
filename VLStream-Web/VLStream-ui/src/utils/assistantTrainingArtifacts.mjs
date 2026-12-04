import { artifactReadFailure, verifyArtifactBytes } from './modelArtifactIntegrity.mjs'

const formats = [
    {type:'pt', label:'PT', file:'best.pt', match:/\bpt\b|训练权重|模型权重|权重文件/i},
    {type:'classes', label:'类别文件', file:'data.yaml', match:/类别|类目|data\.ya?ml|标签文件/i},
    {type:'onnx', label:'ONNX', file:'model.onnx', match:/\bonnx\b/i},
    {type:'om', label:'OM', file:'model.om', match:/\bom\b/i},
    {type:'int8-rknn', label:'INT8 RKNN', file:'model-int8.rknn', match:/int8[-\s]*rknn/i},
    {type:'rknn', label:'RKNN', file:'model.rknn', match:/\brknn\b/i},
]

const withoutDeniedDownload = text => text.replace(/(?:不要|不用|别|无需|禁止|不需要)\s*下载/g, '')
export const trainingFileIntent = text => {
    const request = withoutDeniedDownload(text)
    return /(?:下载|验证|校验|验一下)/.test(request) &&
        (/训练/.test(request) || /(?:刚才|本次|这次|上次)(?:的)?\s*(?:OM\s*)?转换/i.test(request)) &&
        /产物|权重|类别|标签文件|\b(?:pt|onnx|om|rknn|yaml)\b/i.test(request)
}
const unquoted = text => text.replace(/[「“"][^」”"]*[」”"]/g,'')
export function selectedArtifactFormats(text) {
    const plain = unquoted(text)
    return formats.filter(f => f.match.test(f.type === 'rknn' ? plain.replace(/int8[-\s]*rknn/gi,'') : plain))
}

function runKey(task) {
    const cfg = typeof task?.configParams === 'string' && task.configParams ? JSON.parse(task.configParams) : task?.configParams
    return [String(task?.id),cfg?.cloudJobId || '',task?.modelOutputPath || '',task?.onnxModelOutputPath || '',
        task?.omModelOutputPath || '',task?.rknnModelOutputPath || '',task?.int8RknnModelOutputPath || ''].join('\n')
}

export async function readTrainingFiles({api, flow, text, guard, done, reply, task, taskId, signal}) {
    const currentKey = runKey(task)
    if (flow.fileRun && flow.fileRun !== currentKey) return done('训练轮次或产物已变化，请重新选择。')
    flow.fileRun = currentKey
    if (!task.modelOutputPath) return done('训练任务「' + task.taskName + '」尚未登记 PT 归档，请先查询训练进度。')
    const files = selectedArtifactFormats(flow.awaiting === 'format' ? text : flow.original)
    if (!files.length) {
        flow.awaiting = 'format'
        return reply('想读取「' + task.taskName + '」的哪个文件？可回复“PT 和类别文件”，也可以指定 ONNX、OM 或 RKNN。')
    }
    const download = withoutDeniedDownload(unquoted(flow.original)).includes('下载')
    const results = []
    for (const format of files) {
        guard()
        if (format.type === 'om' && !task.omModelOutputPath &&
            String(task.omConversionStatus?.code ?? task.omConversionStatus).toLowerCase() === 'converting') {
            results.push({format, failure:'转换仍在处理中，还没有可下载的 OM 文件。可以稍后再问“这次 OM 转换好了吗？”'})
            continue
        }
        let verified, failure
        try {
            const response = await api.readTrainingArtifact(taskId, format.type, signal)
            guard()
            const proof = await verifyArtifactBytes(response, api.hashArtifact, signal)
            guard()
            verified = {...proof, blob:download ? response.blob : undefined}
        } catch (error) {
            guard()
            failure = artifactReadFailure(error, '当前 VLS 下载接口未能读取并校验这份文件。')
        }
        results.push({format, verified, failure})
    }
    const original = (await api.getTrainingTask(taskId)).data
    guard()
    if (runKey(original) !== currentKey) return done('读取期间训练轮次或产物已变化，请重新选择。')
    const lines = ['训练任务「' + task.taskName + '」 #' + taskId + '。']
    for (const {format, verified, failure} of results) {
        if (!verified) { lines.push(format.label + '：' + failure); continue }
        const filename = taskId + '-' + format.file
        if (download) { guard(); await api.download(verified.blob, filename) }
        lines.push(format.label + ' 已从当前 VLS 实际读取 ' + verified.size + ' 字节，SHA-256 ' + verified.digest +
            (download ? '。已交给浏览器下载为 ' + filename + '。' : '。'))
    }
    if (download && results.some(file => file.failure) && results.some(file => file.verified))
        lines.push('本次仅已校验的文件交给浏览器下载，所选文件未全部交付。')
    return done(lines.join('\n'))
}
