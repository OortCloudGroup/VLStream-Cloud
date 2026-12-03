const reply = answer => ({data:{answer, sources:['VLS 数据管理 · 版本对比'], tools:[]}})
const current = '当前工作集'
const splitName = value => ({train:'训练集',val:'验证集',unassigned:'未划分'})[value] || value || '未划分'
const pageSize = 12

function references(command) {
    const tokens = command.match(/当前(?:工作(?:数据|集|区)|版本|数据集)|(?:[Vv]\s*|(?:版本|快照)\s*)[1-9]\d*|#[1-9]\d{0,18}/gu) || []
    return tokens.map(value => value.startsWith('当前') ? current : value.replace(/^(?:版本|快照|v)\s*/iu,'V'))
}

export function matchVersionDiff(command) {
    if (/删除|回退|恢复|保存|创建|如果|不要|无需|不想|别(?:对比|比较)|模型|固件|设备|算法版本|训练包|软件|系统版本|镜像/u.test(command)) return null
    if (!/比较|对比|差异|区别|有何不同|有什么不同|哪里不一样/u.test(command) ||
        !/版本|快照|工作集|[Vv]\s*\d/u.test(command)) return null
    return references(command)
}

function verifyDifference(diff) {
    if (!Array.isArray(diff?.added) || !Array.isArray(diff.removed) || !Array.isArray(diff.changed) ||
        typeof diff.configurationChanged !== 'boolean' || typeof diff.labelsChanged !== 'boolean' ||
        !diff.changed.every(row => Array.isArray(row.fields))) throw Error('未取得完整的版本对比结果。')
}

function summarize(from, to, diff) {
    verifyDifference(diff)
    const fieldsCount = field => diff.changed.filter(row => row.fields.includes(field)).length
    const header = from + ' → ' + to
    let summary = header + '：新增 ' + diff.added.length + ' 个、移除 ' + diff.removed.length + ' 个、修改 ' + diff.changed.length +
        ' 个样本。其中划分改变 ' + fieldsCount('数据集划分') + ' 个、标注内容改变 ' + fieldsCount('标注内容') + ' 个、样本标签改变 ' + fieldsCount('标签') +
        ' 个。类别配置' + (diff.labelsChanged ? '已变更' : '一致') + '，标注类型与规则' + (diff.configurationChanged ? '有变更' : '一致') + '。'
    if (diff.labelsChanged && Array.isArray(diff.before?.distribution) && Array.isArray(diff.after?.distribution)) {
        const before = new Set(diff.before.distribution.map(label => label.name))
        const after = new Set(diff.after.distribution.map(label => label.name))
        const addedNames = [...after].filter(name => !before.has(name))
        const removedNames = [...before].filter(name => !after.has(name))
        if (addedNames.length) summary += ' 新增类别名称：' + addedNames.join('、') + '。'
        if (removedNames.length) summary += ' 移除类别名称：' + removedNames.join('、') + '。'
    }
    const rows = []
    for (const [kind, entries] of [['新增',diff.added],['移除',diff.removed],['修改',diff.changed]]) {
        for (const row of entries) {
            let detail = ''
            if (kind === '修改') detail = '：' + row.fields.map(field => field === '数据集划分'
                ? splitName(row.beforeSplit) + ' → ' + splitName(row.afterSplit) : field).join('、')
            rows.push(header + ' · ' + kind + '「' + row.name + '」 #' + row.id + detail)
        }
    }
    return {summary,rows}
}

function page(flow) {
    const start = flow.diffOffset
    const end = Math.min(start + pageSize, flow.diffRows.length)
    const lines = start ? [] : ['数据集「' + flow.project.annotationName + '」', ...flow.diffSummary]
    lines.push(...flow.diffRows.slice(start,end))
    flow.diffOffset = end
    if (end < flow.diffRows.length) lines.push('已显示 ' + end + '/' + flow.diffRows.length + ' 条样本差异。回复“下一页”继续。')
    return reply(lines.join('\n') || '样本差异已全部列出。')
}

export async function handleVersionDiff(flow, text, api, check, idOf) {
    if (flow.stage === 'diffDetails') return text === '下一页' ? page(flow) : null
    const projectId = idOf(flow.project)
    if (!flow.diffVersions) {
        const versions = await api.listDataVersions(projectId)
        check()
        flow.diffVersions = versions.filter(row => idOf(row) && (!row.annotationId || String(row.annotationId) === projectId))
        if (!flow.diffVersions.length) return reply('此数据集尚未保存版本。')
    }
    let refs = flow.stage === 'diffSelection' ? references(text) : flow.refs
    if (flow.stage === 'diffSelection' && refs.length === 1 && flow.refs.length === 1) refs = [...flow.refs,...refs]
    const unique = [...new Set(refs)]
    const lookup = ref => ref === current ? {label:current} : flow.diffVersions.find(row =>
        ref === 'V' + row.versionNumber || ref === '#' + idOf(row))
    const versions = unique.map(lookup)
    const ids = new Set(versions.map(version => version?.label === current ? current : idOf(version)))
    if (unique.length < 2 || unique.length > 3 || versions.some(version => !version) || ids.size !== unique.length) {
        flow.stage = 'diffSelection'
        flow.refs = unique.length === 1 && versions[0] ? unique : []
        return reply('请指定两个要比较的版本，例如“V1 和 V2”或“V1 和当前工作集”。也可同时指定两个版本和当前工作集。\n' +
            flow.diffVersions.slice(0,20).map(row => 'V' + row.versionNumber + ' · ' + row.versionName).join('\n'))
    }
    const pairs = []
    for (let a = 0; a < versions.length; a++) {
        for (let b = a+1; b < versions.length; b++) {
            let [from,to] = [versions[a],versions[b]]
            // The business API always compares a frozen version to another version or the current dataset.
            if (from.label === current) [from,to] = [to,from]
            const diff = await api.compareDataVersion(projectId,idOf(from),to.label === current ? undefined : idOf(to))
            check()
            pairs.push(summarize('V' + from.versionNumber,to.label === current ? current : 'V' + to.versionNumber,diff))
        }
    }
    flow.stage = 'diffDetails'
    flow.diffSummary = pairs.map(pair => pair.summary)
    flow.diffRows = pairs.flatMap(pair => pair.rows)
    flow.diffOffset = 0
    return page(flow)
}
