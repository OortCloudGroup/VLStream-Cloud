/* SPDX-License-Identifier: MIT */
// Re-resolve before confirmation so a changed model cannot be applied silently.
export async function reviewModel(api, identity, visionProvider, algorithms = []) {
    const result = await api.getReviewOptions(identity)
    const vision = Boolean(visionProvider)
    const provider = result?.code === 200 && Array.isArray(result.data) && result.data.find(
        item => item.systemProvider && Boolean(item.visionProvider) === vision)
    if (!provider?.available || !provider.id || !provider.modelName) {
        throw Error('所选复核模型不可用，请切换模型或在大模型管理中检查授权。')
    }
    const name = vision ? '内置视觉' : 'OortCloud LLM'
    const billing = vision ? '免费，不消耗 OortCloud 额度' : '可能产生用量费用'
    const overrides = new Set(algorithms.filter(row => row.providerId != null).map(row => String(row.providerId)))
    const extra = Array.from(overrides, id => {
        const option = result.data.find(item => String(item.id) === id)
        if (!option?.available || !option.modelName) throw Error('单独设置的复核模型不可用，请在设备的大模型复核设置中检查。')
        return option.modelName + (option.visionProvider ? '（免费）' : '（可能产生用量费用）')
    })
    return {
        providerId: String(provider.id),
        description: '新告警的画面将交给' + name + '（' + provider.modelName + '）复核，' + billing + '。'
            + (extra.length ? '单独设置的算法仍使用各自的模型，' + extra.join('、') + '。' : '')
    }
}
