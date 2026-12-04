// Build navigation from the same filtered tree rendered in the console.
export function assistantMenuPages(groups, translate = value => value) {
    const pages = []
    function visit(item, parents) {
        const title = item.meta.title
        const titles = [...parents, title]
        if (item.children?.length) {
            item.children.forEach(child => visit(child, titles))
        } else if (/^\/(?!\/)/.test(item.path)) {
            pages.push({ path: item.path, titles, localized: titles.map(translate) })
        }
    }
    groups.forEach(group => visit(group, []))
    return pages
}

export const personalWorkOrderQuestions = [
    ['pending', '查看我的待办', '我有多少条待办工单？'],
    ['my', '查看我发起的工单', '我发起了多少条工单？'],
    ['completed', '查看我的已办', '我已处理的工单有多少条？'],
    ['claimable', '查看待签收工单', '我有多少条待签收工单？'],
].map(([scope, label, question]) => ({path:'/active-safety/work-orders/' + scope, label, question}))

export function visibleAssistantStarters(starters, pages, currentPath) {
    const available = new Set(pages.map(page => page.path))
    const allowed = starters.filter(item => available.has(item.path))
    return [...allowed.filter(item => item.path === currentPath),
        ...allowed.filter(item => item.path !== currentPath)].slice(0, 5)
}

// Keep model examples tied to visible destinations. A menu grant alone only
// establishes navigation, so generic examples never advertise write access.
export function assistantCapabilityExamples(pages, currentPath, starters) {
    const known = new Map(starters.map(item => [item.path, item.question]))
    const examples = new Set()
    const ordered = [...pages.filter(page => page.path === currentPath),
        ...pages.filter(page => page.path !== currentPath && known.has(page.path)),
        ...pages.filter(page => page.path !== currentPath && !known.has(page.path))]
    for (const page of ordered) {
        const labels = page.localized || page.titles || []
        const leaf = labels.at(-1)
        const duplicate = pages.some(other => other.path !== page.path && (other.localized || other.titles || []).at(-1) === leaf)
        const title = duplicate ? labels.join('的') : leaf
        const example = known.get(page.path) || (title && ('打开' + title))
        if (example && example.length <= 100) examples.add(example)
        if (examples.size === 12) break
    }
    return [...examples]
}

const normalize = text => text.trim().toLowerCase().replace(/[\s/›>·]/g, '')

export function assistantPromptExample(canSee, narrow) {
    if (canSee('/video-square')) return narrow ? '问 VLS：有几台设备在线？' : '问 VLS 助手：现在有多少台设备在线？'
    if (canSee('/event-management')) return '问 VLS：今天有多少告警？'
    if (canSee('/algorithm-training')) return '问 VLS：有多少训练任务？'
    if (canSee('/data-management')) return '问 VLS：有多少个数据集？'
    return '问 VLS：我能使用哪些功能？'
}

export function matchAssistantNavigation(question, pages) {
    const command = question.trim().replace(/[。.!！?？]+$/, '').match(
        /^(?:(?:请|麻烦)?(?:帮我|给我)?(?:打开|进入|前往|跳转到|带我去|切换到)\s*(.+?)(?:的?页面|界面)?|(?:please\s+)?(?:go to|open|navigate to)\s+(.+?)(?:\s+page)?)$/i)
    if (!command) return []
    const target = normalize(command[1] || command[2])
    if (!target) return []
    const exact = [], related = []
    for (const page of pages) {
        for (const titles of [page.titles, page.localized]) {
            const label = normalize(titles.at(-1))
            if (label === target || titles.some((_, index) => {
                const suffix = titles.slice(index)
                return normalize(suffix.join('')) === target || normalize(suffix.join('的')) === target
            })) {
                exact.push(page)
                break
            }
            if (target.length >= 2 && (label.includes(target) || titles.some(part => normalize(part) === target))) {
                related.push(page)
                break
            }
        }
    }
    return [...new Set(exact.length ? exact : related)]
}

// Quoted names and values may refer to records. Only a named menu in an
// action request should move the operation to a different page.
export function actionMenuPages(question, pages) {
    if (/多少|有几|哪些|数量|统计|how many|how much/i.test(question)) return []
    if (!/打开|进入|点击|填写|选择|刷新|新建|新增|创建|添加|修改|编辑|删除|移除|设置|提交|启动|停止|重启|禁用|启用|下发|办理|撤销|审批|取消|导入|导出|保存|分配|\b(?:open|click|fill|refresh|create|add|edit|update|delete|start|stop|submit)\b/i.test(question)) return []
    const text = normalize(question.replace(/[「“"]([^」”"]+)[」”"](?=页面|界面)/g, '$1')
        .replace(/[「“"][^」”"]*[」”"]/g, ''))
    const matches = pages.filter(page => [page.titles, page.localized].some(labels => {
        const title = normalize(labels.at(-1))
        return title.length >= 2 && text.includes(title)
    }))
    if (matches.length <= 1) return matches
    const qualified = matches.filter(page => [page.titles, page.localized].some(labels =>
        labels.length > 1 && text.includes(normalize(labels.at(-2))) && text.includes(normalize(labels.at(-1)))))
    return qualified.length ? qualified : matches
}

// These two business pages live in the platform capability center.
export function platformCatalogDestination(question) {
    const match=/^(?:(?:请|帮我|麻烦|我想)\s*)*(?:打开|进入|前往|跳转到)(?:统一平台|平台|能力中心)?(?:的)?(物模型|协议解析器|解析器)(?:管理|目录)?(?:页面|页)?[。！!]?$/u.exec(question.trim())
    return match ? (match[1] === '物模型' ? 'thingModel' : 'parser') : null
}

export function platformCatalogLink(destination, platformLoginUrl) {
    if (!['thingModel','parser'].includes(destination)) return ''
    try {
        const base=new URL(platformLoginUrl)
        if (!['https:','http:'].includes(base.protocol) || base.username || base.password) return ''
        return new URL('../supplier_manage/index.html#/'+destination,base).href
    } catch { return '' }
}
