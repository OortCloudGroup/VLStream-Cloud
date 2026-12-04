const taskId = value => typeof value === 'string' && /^[1-9]\d{0,18}$/.test(value) ? value : null

export function confirmedReviewId(previewId, result) {
    return typeof previewId === 'string' && previewId.startsWith('review-') ? taskId(result?.resourceId) : null
}

export function followupReviewId(question, previous) {
    if (!/^(?:(?:刚才|这次|那个|这个)的?)?(?:复核)?(?:结果出来了吗|结果呢|有结果了吗|进度如何|怎么样了|到哪一步了)[？?。]?$/.test(question.trim())) return null
    return taskId(previous?.reviewTaskId) || taskId(previous?.result?.reviewTaskId)
}

export function reviewFollowupQuestion(question, previous) {
    const deliveryId = taskId(previous?.result?.deliveryEventId)
    if (deliveryId && /^(?:(?:这条|该)(?:告警|事件)|它)?(?:现在)?(?:上报成功了吗|上报了吗|上报结果呢|上报进度如何|有上报回执了吗|投递状态呢|为什么(?:上报)?失败(?:了)?|上报失败的原因是什么)[？?。]?$/.test(question.trim()))
        return '查询事件 ' + deliveryId + ' 的上报状态'
    const statusId = followupReviewId(question, previous)
    if (statusId) return '查询复核任务 ' + statusId + ' 的结果'
    const id = taskId(previous?.reviewTaskId) || taskId(previous?.result?.reviewTaskId)
    const decision = /^(?:请)?(?:(?:把|将)(?:这条|这次|刚才的)(?:告警|事件|复核任务))?(?:人工)?(?:判为|判定为|改判为|标记为|确认为)(误报|真实告警)[。！!]?$/.exec(question.trim())
    return id && decision ? '复核任务 ' + id + ' 人工判定为' + decision[1] : null
}

// Only carry a read-only eligibility question across ordinals in the same displayed event list.
export function listedReviewCheck(question, snapshot, previous) {
    if (!snapshot) return null
    const text = question.trim()
    const position = '(?:[1-9]\\d?|[一二两三四五六七八九十]{1,3})'
    const first = new RegExp('^(?:刚才列表里的?)?第('+position+')(?:条|个)(?:事件|告警)(?:能否|能不能|可以|能|是否可以)(?:做|进行)?(?:视觉|大模型|AI)?复核(?:吗)?[？?。]?$','u')
    const follow = new RegExp('^(?:那|那么)?第('+position+')(?:条|个)(?:告警|事件)?呢[？?。]?$','u')
    const match = first.exec(text) || (previous?.reviewListSnapshot === snapshot && follow.exec(text))
    return match ? '第'+match[1]+'条告警能做视觉复核吗？' : null
}
