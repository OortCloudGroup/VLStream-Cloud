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
