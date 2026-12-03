const number = value => (typeof value === 'number' || typeof value === 'string' && /^\d+$/.test(value)) &&
    Number.isSafeInteger(Number(value)) && Number(value) >= 0 ? Number(value) : undefined
const id = value => (typeof value === 'string' || Number.isSafeInteger(value)) && /^[1-9]\d{0,18}$/.test(value) ? String(value) : ''

export function annotationRound(detail) {
    const task = detail?.task, round = detail?.round
    const taskId = id(task?.id), datasetId = id(task?.datasetId), roundId = id(round?.id)
    const roundNumber = number(task?.roundNumber)
    if (!taskId || !datasetId || !roundId || id(round.taskId) !== taskId || !roundNumber ||
        roundNumber !== number(round.roundNumber) || !['llm','active','model'].includes(task.mode)) return null
    return {taskId, datasetId, roundId, roundNumber, mode:task.mode}
}

export function sameAnnotationRound(target, detail) {
    const actual = annotationRound(detail)
    return Boolean(target && actual && actual.taskId === target.taskId && actual.datasetId === target.datasetId &&
        actual.roundId === target.roundId && actual.roundNumber === target.roundNumber && actual.mode === target.mode)
}

export function bulkAnnotationReceipt(target, detail) {
    if (!sameAnnotationRound(target, detail))
        return {complete:true, text:'任务或轮次已经变化，请重新查询原标注任务。'}
    const {task, counts} = detail
    const [total, processed, accepted, conflicts] = ['bulkTotal','bulkProcessed','bulkAccepted','bulkConflicts'].map(key => number(task[key]))
    if ([total, processed, accepted, conflicts].includes(undefined) || processed > total || accepted + conflicts !== processed)
        throw Error('尚未取得本轮完整的批量确认计数。')
    const prefix = '任务 #' + target.taskId + ' 第 ' + target.roundNumber + ' 轮'
    const progress = '已处理 ' + processed + '/' + total + ' 张，其中 ' + accepted + ' 张已保存为正式标注，' + conflicts + ' 张有冲突。'
    if (['CONFIRMING','AUTO_CONFIRMING'].includes(task.taskState)) return {complete:false, text:prefix + '正在批量确认。' + progress}
    if (task.taskState !== 'REVIEW') return {complete:true, text:prefix + '当前为 ' + task.taskState + '，请核对该轮结果。'}
    if (counts == null || typeof counts !== 'object' || Array.isArray(counts)) throw Error('尚未取得本轮候选的审核状态。')
    const pending = number(counts.PENDING ?? 0)
    if (pending === undefined) throw Error('尚未取得本轮待审数。')
    const state = task.bulkError || processed !== total ? '批量确认未全部完成。' : '批量处理结束。'
    return {complete:true, text:prefix + state + progress + '本轮仍待审核 ' + pending + ' 张。' + (task.bulkError ? ' ' + task.bulkError : '')}
}
