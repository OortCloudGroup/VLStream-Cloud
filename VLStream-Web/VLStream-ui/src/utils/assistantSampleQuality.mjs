const statusNames = { pending:'待审核', accepted:'合格', low:'低质量', excluded:'已剔除' }
const statuses = {
    待审核:'pending', 待质检:'pending', 待复核:'pending', 待检查:'pending', 合格:'accepted', 可用:'accepted',
    已通过:'accepted', 低质量:'low', 低质:'low', 不合格:'low', 已剔除:'excluded', 剔除:'excluded',
}
const splitNames = {train:'训练集', val:'验证集', validation:'验证集', unassigned:'未划分'}
const reply = (answer, more = {}) => ({data:{answer, sources:['VLS 数据管理'], tools:[], sampleQuality:true, ...more}})
const numeral = '[零一二两三四五六七八九十\\d]+'
function numberOf(text) {
    if (/^\d+$/.test(text)) return Number(text)
    const digit = c => c === '两' ? 2 : '零一二三四五六七八九'.indexOf(c)
    if (/^[一二两三四五六七八九]?十[一二三四五六七八九]?$/.test(text)) {
        const [tens, units] = text.split('十')
        return 10 * (tens ? digit(tens) : 1) + (units ? digit(units) : 0)
    }
    return text.length === 1 ? digit(text) : NaN
}
export function matchQualityRequest(command) {
    const draw = command.match(new RegExp('^(?:随机)?(?:抽检|抽查|抽样检查)(?:随机)?\\s*(' + numeral + ')?\\s*(?:张|个|份)?(?:数据集)?(?:样本|素材)?$'))
    if (draw) return { mode:'random', count:draw[1] && numberOf(draw[1]) }
    const list = command.match(/^(?:查看|列出|筛选|查找|看看|找出)?(待审核|待质检|待复核|待检查|低质量|已剔除|合格)(?:的)?(?:样本|图片)(列表)?$/)
    if (list) return { mode:'list', status:statuses[list[1]], images:command.includes('图片') }
    if (/^(?:检查样本质量|检查数据集质量|样本质检|样本质量检查|质检样本)$/.test(command)) return {mode:'list'}
}
const describe = row => '「' + row.imageName + '」 #' + row.id + ' · ' + (statusNames[row.qualityStatus] || '未记录')
const prompt = '回复序号、完整文件名或 #样本编号查看原始素材，也可以说“把第一个标为低质量，原因：画面模糊”。'
function tier(sample) { return splitNames[sample.datasetSplit] || sample.datasetSplit || '未划分' }
function snapshot(row) {
    return [row.imageName, row.qualityStatus, row.qualityNote ?? '', row.datasetSplit, row.qualityIssues ?? '', row.qualityCheckedAt, row.qualityReviewedBy]
}
async function listSamples(flow, api, check, idOf, page) {
    const query = flow.quality
    const project = idOf(flow.project)
    const result = query.mode === 'random' ? await api.reviewDataSamples(project, query.count) :
        await api.listDataSamples(project, { page, size:20, qualityStatus:query.status, mediaType:query.images ? 'image' : undefined })
    check()
    const rows = query.mode === 'random' ? result : result?.records
    if (!Array.isArray(rows) || rows.some(row => !idOf(row)) || new Set(rows.map(idOf)).size !== rows.length) throw Error('未取得可准确定位的样本列表，请重新查询。')
    flow.sampleRows = rows.map(row => ({id:idOf(row), imageName:row.imageName, qualityStatus:row.qualityStatus}))
    flow.page = page
    flow.hasNext = query.mode === 'list' && page * 20 < Number(result.total)
    flow.stage = 'qualitySelect'
    if (!rows.length) return reply('「' + flow.project.annotationName + '」没有符合条件的样本。')
    const heading = query.mode === 'random' ? '随机抽到 ' + rows.length + ' 个样本' :
        (query.status ? statusNames[query.status] : '全部') + '样本共 ' + result.total + ' 个，第 ' + page + ' 页'
    return reply(['「' + flow.project.annotationName + '」' + heading + '。', ...flow.sampleRows.map((r,i) => (i+1) + '. ' + describe(r)),
        prompt, flow.hasNext ? '回复“下一页”继续。' : ''].filter(Boolean).join('\n'))
}
function selectRow(rows, selector) {
    const choice = selector.replace(/^(?:查看|看看|看一下|看|选择|选中|选)\s*/, '').trim()
    const ordinal = new RegExp('^第?\\s*(' + numeral + ')\\s*(?:张|个|份|号)?(?:图片|样本)?$').exec(choice)
    if (ordinal) return rows[numberOf(ordinal[1]) - 1]
    const matches = rows.filter(row => '#' + row.id === choice || row.imageName === choice)
    return matches.length === 1 ? matches[0] : null
}
function markRequest(text) {
    const match = /^(?:(?:请)?(?:把|将)?(.+?)\s*)?(?:标记为|标为|设为|改为|改成)\s*(待审核|待质检|待复核|合格|已通过|可用|低质量|低质|不合格|已剔除|剔除)(?:[，,；;\s]+(?:(?:原因|备注)[：:\s]+(.+)|(清空备注)))?$/.exec(text)
    return match && { selector:match[1]?.trim(), action:statuses[match[2]], note:match[4] ? '' : match[3]?.trim() }
}
async function detail(flow, id, api, check, idOf) {
    const row = await api.getDataSample(idOf(flow.project), id)
    check()
    if (idOf(row) !== id || !Object.hasOwn(statusNames, row.qualityStatus)) throw Error('未能核对样本编号或质检状态，请重新查询。')
    return row
}
function describeDetail(row) {
    return [describe(row), '划分：' + tier(row), row.qualityIssues && '自动检查：' + row.qualityIssues,
        row.qualityNote && '人工备注：' + row.qualityNote].filter(Boolean).join('\n')
}
async function execute(flow, api, check, idOf) {
    const {sample, change} = flow
    const id = sample.id, project = idOf(flow.project)
    flow.stage = 'qualityBusy'
    try {
        const [fresh, dataset] = await Promise.all([detail(flow, id, api, check, idOf), api.getDataProject(project)])
        check()
        if (idOf(dataset) !== project || dataset.annotationName !== flow.project.annotationName ||
            (dataset.datasetPath || '') !== flow.publishedPath || JSON.stringify(snapshot(fresh)) !== JSON.stringify(sample.before)) {
            flow.stage = 'qualitySelect'
            return reply('样本资料或训练引用已变化。请重新选择并核对。\n' + describeDetail(fresh))
        }
        let inspection
        if (change.action === 'inspect') {
            const result = await api.checkDataSamples(project, [id])
            check()
            if (result?.results?.length !== 1 || idOf(result.results[0]) !== id) throw Error('未收到此样本的自动检查回执。')
            inspection = result.results[0]
        } else {
            await api.batchDataSamples(project, {ids:[id], action:change.action, note:change.note, expected:{
                imageName:fresh.imageName, qualityStatus:fresh.qualityStatus, qualityNote:fresh.qualityNote || '',
                datasetSplit:fresh.datasetSplit || '', datasetPath:flow.publishedPath,
            }})
            check()
        }
        const saved = await detail(flow, id, api, check, idOf)
        if (change.action === 'inspect' ? !saved.qualityCheckedAt || (saved.qualityIssues ?? '') !== (inspection.issues ?? '') :
            (saved.qualityStatus !== change.action || (saved.qualityNote ?? '') !== change.note ||
                (['low','excluded'].includes(change.action) && saved.datasetSplit !== 'unassigned'))) {
            throw Error('提交后回读的样本与本次操作不符，请查询当前状态。')
        }
        flow.sampleRows.find(row => row.id === id).qualityStatus = saved.qualityStatus
        flow.stage = 'qualitySelect'
        return reply((inspection ? (inspection.success ? '已从原样本回读自动检查结果。' : '自动检查读取素材失败，原样本已记录问题。') : '已从原样本核实人工质检结果。') +
            '\n' + describeDetail(saved) + '\n可继续选择本页其他样本。')
    } finally {
        flow.sample = null
        flow.change = null
        if (flow.stage === 'qualityBusy') flow.stage = 'qualitySelect'
    }
}
export async function handleQualityTurn(flow, text, api, check, idOf) {
    if (flow.stage === 'project' || flow.stage === 'qualityCount') {
        if (flow.stage === 'qualityCount') {
            const count = text.match(new RegExp('^\\s*(' + numeral + ')\\s*(?:张|个|份)?(?:样本)?$'))
            flow.quality.count = count && numberOf(count[1])
        }
        if (flow.quality.mode === 'random' && !(flow.quality.count >= 1 && flow.quality.count <= 50)) {
            flow.stage = 'qualityCount'
            return reply('想从「' + flow.project.annotationName + '」随机抽检多少个样本？可选 1 至 50 个。')
        }
        return listSamples(flow, api, check, idOf, 1)
    }
    if (flow.stage === 'qualityBusy') return reply('正在处理所选样本，请稍候。')
    if (flow.stage === 'qualityConfirm') {
        if (/^(?:确认执行|确认|确定执行|确定)$/.test(text)) return execute(flow, api, check, idOf)
        flow.stage = 'qualitySelect'
        flow.sample = flow.change = null
    }
    if (text === '下一页' || text === '上一页') {
        if ((text === '下一页' && !flow.hasNext) || (text === '上一页' && flow.page === 1)) return reply('没有更多样本页。')
        flow.sample = null
        return listSamples(flow, api, check, idOf, flow.page + (text === '下一页' ? 1 : -1))
    }
    const mark = markRequest(text)
    const inspect = /^(?:自动质检|自动检查|重新检测|重新质检)\s*(.*)$/.exec(text)
    const selector = mark ? mark.selector : inspect ? inspect[1] : text
    const row = (!selector || /^(?:它|这张|这个样本)$/.test(selector)) && flow.sample ?
        flow.sample : selectRow(flow.sampleRows, selector || '')
    if (!row) return reply(prompt)
    const sample = await detail(flow, row.id, api, check, idOf)
    if (sample.imageName !== row.imageName) { flow.sample = null; return reply('样本名称已变化，请重新查询样本列表。') }
    if ((inspect || mark) && flow.sample?.id === row.id && JSON.stringify(snapshot(sample)) !== JSON.stringify(flow.sample.before)) {
        flow.sample = null
        return reply('样本与刚才预览的内容已有差异，请重新选择并核对。\n' + describeDetail(sample))
    }
    flow.sample = {id:row.id, imageName:sample.imageName, before:snapshot(sample)}
    if (!mark && !inspect) return reply(describeDetail(sample) + '\n可回复“标为合格”“标为低质量，原因：…”或“自动质检”。',
        {qualitySample:{project:idOf(flow.project), sample:row.id}})
    if (mark?.note?.length > 1000) return reply('请将质检备注控制在 1000 个字以内。')
    flow.change = inspect ? {action:'inspect'} : {action:mark.action, note:mark.note ?? sample.qualityNote ?? ''}
    if (mark && sample.qualityStatus === mark.action && (sample.qualityNote ?? '') === flow.change.note) {
        flow.change = null
        return reply('原样本已是这个状态。\n' + describeDetail(sample))
    }
    const project = await api.getDataProject(idOf(flow.project))
    check()
    if (idOf(project) !== idOf(flow.project) || project.annotationName !== flow.project.annotationName) throw Error('数据集已变化，请重新选择。')
    flow.publishedPath = project.datasetPath || ''
    if (inspect || project.datasetPath || ['low','excluded'].includes(mark.action)) {
        flow.stage = 'qualityConfirm'
        return reply((inspect ? '自动检查' : '将样本标为“' + statusNames[mark.action] + '”') +
            '：' + describe(sample) + '。' + (inspect ? '系统将读取原文件和标注，发现问题可能标为低质量并清除训练划分。' :
            ['low','excluded'].includes(mark.action) ? '该样本将退出训练划分。' : '') +
            (project.datasetPath ? '当前训练引用将失效，已冻结的版本仍保留。' : '') + '回复“确认执行”继续。')
    }
    return execute(flow, api, check, idOf)
}
