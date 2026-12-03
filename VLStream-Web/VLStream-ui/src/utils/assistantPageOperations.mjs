// The host page remains the authority for validation, permissions and the final business result.
// Commands operate on an exact visible control. Never evaluate model-generated JS or URLs.
const buttonSelector = 'button,[role="button"],[role="tab"],[role="menuitem"],input[type="button"],input[type="submit"]'
const fieldSelector = 'input:not([type]),input:is([type="text"],[type="number"],[type="search"],[type="email"],[type="url"],[type="date"],[type="datetime-local"],[type="time"],[type="checkbox"],[type="radio"]),textarea,select,[role="combobox"],[role="switch"]'
const sensitive = /密码|密钥|令牌|验证码|password|token|secret|credential/i
const compact = value => (value || '').replace(/\s+/g, ' ').trim()
const clean = value => compact(value).replace(/^[「“"]|[」”"]$/g, '')
const label = el => compact(el.getAttribute('aria-label') || el.innerText || el.title || el.value)
const notice = message => ({ kind: 'notice', summary: message, requiresConfirmation: false, execute: () => message })

function available(el) {
    if (!el?.isConnected || !el.getClientRects().length || getComputedStyle(el).visibility !== 'visible') return false
    return !el.closest('#vls-business-assistant,[inert],[hidden],[aria-hidden="true"],:disabled,[aria-disabled="true"],.is-disabled')
}

function surface() {
    const dialogs = [...document.querySelectorAll('.el-message-box,[role="dialog"],.el-dialog,.el-drawer')].filter(available)
    const layer = el => {
        for (let node = el; node; node = node.parentElement) {
            const z = parseInt(getComputedStyle(node).zIndex, 10)
            if (Number.isFinite(z)) return z
        }
        return 0
    }
    return dialogs.sort((a, b) => layer(a) - layer(b)).at(-1) || document.querySelector('.layout-content')
}

function fieldName(el) {
    const item = el.closest('.el-form-item')
    return compact(item?.querySelector('.el-form-item__label')?.innerText ||
        el.labels?.[0]?.innerText || el.getAttribute('aria-label') || el.placeholder).replace(/[：:*\s]+$/g, '')
}

function fields(root) {
    return [...root.querySelectorAll(fieldSelector)].filter(el => available(el) &&
        !sensitive.test([fieldName(el), el.name, el.autocomplete].join(' ')) &&
        (!el.readOnly || el.getAttribute('role') === 'combobox'))
}

function inRow(root, name) {
    if (!name) return root
    const matches = [...root.querySelectorAll('tr,[role="row"]')].filter(row => available(row) &&
        [...row.querySelectorAll('td,[role="cell"]')].some(cell => compact(cell.innerText) === name))
    return matches.length === 1 ? matches[0] : null
}

function controls(root) {
    return [...root.querySelectorAll(buttonSelector)].filter(available)
}

function formState(root) {
    return [...root.querySelectorAll('input,select,textarea,[role="switch"],[aria-checked]')].filter(el =>
        available(el) && el.type !== 'password' && !sensitive.test([fieldName(el), el.name, el.autocomplete].join(' ')))
        .map(el => [fieldName(el), el.value || '', el.checked ?? el.getAttribute('aria-checked'),
            el.checked ? compact(el.closest('tr')?.innerText) : ''])
}

function controlStep(root, rowLabel, wanted) {
    const row = inRow(root, rowLabel)
    if (!row) return notice('无法唯一定位该行，请使用表格中完整且唯一的单元格文字。')
    const candidates = controls(row).filter(el => label(el) === wanted)
    if (candidates.length !== 1) return notice('无法唯一定位可用按钮。可以问“当前页可以做什么”，或指定行再点击。')
    const button = candidates[0]
    const page = location.href
    const context = compact(root.querySelector('.el-dialog__title,.el-message-box__title,.el-drawer__title,h1,h2')?.innerText || document.title)
    const message = compact(root.querySelector('.el-message-box__message')?.innerText)
    const ownerRow = button.closest('tr,[role="row"]')
    const rowText = ownerRow ? compact(ownerRow.innerText) : ''
    const initialFields = formState(root)
    const state = JSON.stringify(initialFields)
    const selected = initialFields.filter(entry => entry[2] === true && entry[3]).map(entry => entry[3])
    const selectedSummary = selected.length ? '当前页勾选 ' + selected.length + ' 行：' + selected.slice(0, 4).map(v => v.slice(0, 80)).join('、') : ''
    const values = root.matches('.el-dialog,.el-drawer,[role="dialog"],.el-message-box') ?
        formState(root).filter(([key,val]) => key && val).slice(0, 15).map(([key,val]) => key + '：' + val.slice(0,100)).join('，') : ''
    const description = [context, rowLabel || rowText.slice(0, 120), selectedSummary, message, values, '点击「' + wanted + '」'].filter(Boolean).join(' · ')
    const safeRead = /^(查询|搜索|刷新|查看|详情|下一页|上一页|Search|Refresh|View)$/i.test(wanted)
    // Unknown actions can submit forms, spend credits, change access or operate devices.
    // Only identified read controls can bypass the action preview.
    return {
        kind: 'click', buttonLabel: wanted, key: JSON.stringify([context, rowLabel || rowText, wanted, state]),
        historyLabel: '点击「' + wanted + '」' + (rowLabel ? '（' + rowLabel + '）' : ''),
        summary: description,
        requiresConfirmation: !safeRead,
        execute() {
            if (location.href !== page || surface() !== root || !available(button) || label(button) !== wanted ||
                inRow(root, rowLabel) !== row || button.closest('tr,[role="row"]') !== ownerRow ||
                (ownerRow && compact(ownerRow.innerText) !== rowText) ||
                compact(root.querySelector('.el-message-box__message')?.innerText) !== message ||
                (!safeRead && state !== JSON.stringify(formState(root)))) {
                throw Error('页面或目标已变化，请重新选择。')
            }
            button.click()
            return '已点击「' + wanted + '」。办理结果以业务页面的回执为准。'
        },
    }
}

function fillStep(root, wanted, value) {
    let matches = fields(root).filter(el => fieldName(el) === wanted)
    if (matches.length && matches.every(el => el.type === 'radio')) {
        matches = matches.filter(el => compact(el.labels?.[0]?.innerText || el.getAttribute('aria-label') || el.value) === value)
    }
    if (matches.length !== 1) return notice('未找到唯一可填写的「' + wanted + '」。可以问“当前页可以做什么”查看字段。')
    const el = matches[0]
    const page = location.href
    return {
        kind: 'fill', key: JSON.stringify(['fill', wanted, value]), historyLabel: '填写「' + wanted + '」',
        summary: '将「' + wanted + '」设为「' + value + '」',
        // A number of inline editors persist changes immediately.
        requiresConfirmation: !!el.closest('tr,[role="row"]') || /权限|角色|价格|费用|金额|算力|配额|授权|状态|开关|地址|端口/.test(wanted),
        async execute(live = () => true) {
            if (location.href !== page || surface() !== root || !fields(root).includes(el) || fieldName(el) !== wanted)
                throw Error('表单已变化，请重新选择字段。')
            if (el.type === 'checkbox' || el.getAttribute('role') === 'switch') {
                if (!/^(是|否|开|关|开启|关闭|选中|取消选中|true|false|on|off)$/i.test(value))
                    throw Error('请指定开启或关闭。')
                const checked = el.type === 'checkbox' ? el.checked : el.getAttribute('aria-checked') === 'true'
                const next = /^(是|开|开启|选中|true|on)$/i.test(value)
                if (checked !== next) el.click()
                return '已操作「' + wanted + '」，请核对页面状态。'
            } else if (el.type === 'radio') {
                el.click()
                return '已选择「' + value + '」。'
            } else if (el.tagName === 'SELECT') {
                const options = [...el.options].filter(opt => !opt.disabled && compact(opt.textContent) === value)
                if (options.length !== 1) throw Error('该选项不可用。')
                el.value = options[0].value
            } else if (el.getAttribute('role') === 'combobox' || el.closest('.el-select')) {
                el.click()
                await new Promise(resolve => requestAnimationFrame(resolve))
                if (!live() || surface() !== root || !available(el)) throw Error('表单已变化，请重新选择字段。')
                const list = document.getElementById(el.getAttribute('aria-controls'))
                const options = list ? [...list.querySelectorAll('[role="option"]')].filter(opt => available(opt) && compact(opt.innerText) === value) : []
                if (options.length !== 1) throw Error('没有找到唯一可用选项，请在页面列表中选择。')
                options[0].click()
                return '已选择「' + value + '」。'
            } else {
                el.value = value
                if (el.value !== value) throw Error('输入值不符合字段格式。')
            }
            el.dispatchEvent(new Event('input', { bubbles: true }))
            el.dispatchEvent(new Event('change', { bubbles: true }))
            return '已填写「' + wanted + '」。'
        },
    }
}

export function preparePageStep(question) {
    const text = question.trim().replace(/[？?。！!]+$/, '')
    const help = /^(?:(?:当前页(?:面)?|这个页(?:面)?)(?:可以做什么|有哪些操作|能做什么)|页面操作|What can I do on this page)$/i.test(text)
    const click = /^(?:请|帮我)?(?:在(?:当前页(?:面)?的?)?[「“"](.+?)[」”"](?:这|那|的)?(?:一)?行[，,\s]*)?(?:点击|点一下|点按|按下)\s*(?:按钮)?\s*(.+?)$/.exec(text)
    const selectRow = /^(?:请|帮我)?(选中|勾选|取消勾选)\s*[「“"](.+?)[」”"](?:这|那|的)?(?:一)?行$/.exec(text)
    const fill = /^(?:请|帮我)?(?:把|将|填写|选择)\s*[「“"](.+?)[」”"]\s*(?:字段)?\s*(?:填为|填写为|设为|设置为|选为|选择为|填成|为|=)\s*(.+)$/.exec(text)
    if (!help && !click && !fill && !selectRow) return null
    const root = surface()
    if (!root || !available(root)) return notice('当前页面没有可用的业务操作。')
    if (click) return controlStep(root, clean(click[1]), clean(click[2]))
    if (fill) return fillStep(root, clean(fill[1]), clean(fill[2]))
    if (selectRow) {
        const row = inRow(root, selectRow[2])
        const selector = 'td.el-table-column--selection input[type="checkbox"],td:first-child input[type="checkbox"]'
        const box = row?.querySelector(selector)
        if (!box || !available(box)) return notice('无法唯一定位可勾选的记录，请核对完整名称及当前页。')
        const summary = selectRow[1] + '「' + selectRow[2] + '」这一行'
        return { summary, requiresConfirmation: false, execute() {
            if (!available(box) || surface() !== root || inRow(root, selectRow[2]) !== row) throw Error('记录已变化，请重新选择。')
            if (box.checked !== (selectRow[1] !== '取消勾选')) box.click()
            return '已' + summary + '。'
        } }
    }
    const buttons = [...new Set(controls(root).map(label).filter(Boolean))].slice(0, 60)
    const names = [...new Set(fields(root).map(fieldName).filter(Boolean))].slice(0, 40)
    return notice([buttons.length && '可用按钮：' + buttons.join('、'), names.length && '可填字段：' + names.join('、'),
        '例如：点击「搜索」；将「名称」设为「东门」；在「对象名称」这行点击「编辑」。'].filter(Boolean).join('\n'))
}

function visibleChoices(el) {
    if (el.tagName === 'SELECT') return [...el.options].filter(opt => !opt.disabled && opt.value).map(opt => compact(opt.textContent))
    if (el.type === 'radio') return [compact(el.labels?.[0]?.innerText || el.value)]
    const list = el.getAttribute('role') === 'combobox' && document.getElementById(el.getAttribute('aria-controls'))
    return list ? [...list.querySelectorAll('[role="option"]')].filter(available).map(opt => compact(opt.innerText)) : []
}

function emptyRequiredField(el) {
    if (!el.required && el.getAttribute('aria-required') !== 'true' && !el.closest('.el-form-item.is-required')) return false
    if (el.type === 'checkbox' || el.type === 'radio') return !el.checked
    const select = el.closest('.el-select')
    if (select?.querySelector('.el-select__selected-item:not(.el-select__input-wrapper):not(.is-transparent):not(.is-hidden)')) return false
    return !String(el.value ?? '').trim()
}

export async function planPageStep({ question, replies = [], history = [], deepReasoning, highReasoningModels }, signal) {
    const root = surface()
    const supplied = [question, ...replies]
    if (!root || !available(root) || supplied.some(text => sensitive.test(text))) return null
    // Page rows and the assistant's last list can be sorted or filtered differently.
    if (supplied.some(text => /(?:第[0-9一二两三四五六七八九十]+[条行台个项]|刚才那|上面那|这些|它们|those|the (?:second|third|first) one)/i.test(text)))
        return null
    const page = location.href
    const labels = items => [...new Set(items.filter(s => s && s.length <= 100 && !sensitive.test(s)))].slice(0, 80)
    const buttons = labels(controls(root).map(label))
    const inputs = fields(root)
    const names = labels(inputs.map(fieldName))
    const required = names.filter(name => inputs.filter(el => fieldName(el) === name).every(emptyRequiredField))
    const choices = Object.create(null)
    for (const name of names) {
        const options = labels(inputs.filter(el => fieldName(el) === name).flatMap(visibleChoices)).slice(0, 20)
        if (options.length && Object.keys(choices).length < 20) choices[name] = options
    }
    if (!buttons.length && !names.length) return null
    const { default: request } = await import('@/utils/request')
    const response = await request({ url: '/vls/assistant/page-plan', method: 'post', silentError: true, signal,
        data: { question, replies, history, required, choices, deepReasoning, highReasoningModels,
            page: compact(root.querySelector('h1,h2,.el-dialog__title,.el-message-box__title')?.innerText || document.title).slice(0, 100), buttons, fields: names } })
    if (signal?.aborted || page !== location.href || surface() !== root) return null
    const step = response?.data
    if (step?.kind === 'ask' && step.label && !sensitive.test(step.label)) return { kind: 'ask', label: step.label }
    if (step?.kind === 'stop') return { kind: 'stop' }
    if (step?.kind === 'fill' && names.includes(step.label) && step.value && supplied.some(t => t.includes(step.value))) {
        const fieldStep = fillStep(root, step.label, step.value)
        if (!root.matches('.el-dialog,.el-drawer,[role="dialog"],.el-message-box') && !supplied.some(text => text.includes(step.label))) {
            fieldStep.requiresConfirmation = true
        }
        return fieldStep
    }
    if (step?.kind === 'click' && buttons.includes(step.label) && (!step.row || supplied.some(t => t.includes(step.row)))) {
        // A named record must be resolved against a specific visible row even if only one button is on this page.
        if (!step.row && controls(root).some(el => label(el) === step.label && el.closest('tr,[role="row"]'))) return null
        return controlStep(root, step.row, step.label)
    }
    return required.length ? { kind: 'ask', label: '请补充「' + required[0] + '」' +
        (choices[required[0]]?.length ? '，可选 ' + choices[required[0]].join('、') : '') + '。' } : null
}

function pageMessages() {
    return new Map([...document.querySelectorAll('.el-message,.el-notification')].filter(available)
        .map(el => [el, compact(el.querySelector('.el-message__content,.el-notification__content')?.textContent || el.innerText)]))
}

// A click, a closed dialog or an accepted request cannot by itself prove business completion.
// Display feedback verbatim from the host page; never let a model declare an action successful.
export async function performPageStep(step, signal, live) {
    if (!live()) throw Error('页面办理已失效。')
    const before = surface()
    const notices = pageMessages()
    const formLabels = root => root ? fields(root).map(fieldName).join('\n') : ''
    const previousForm = formLabels(before)
    const dispatched = await step.execute(live)
    if (step.kind !== 'click') return { message: dispatched, terminal: false }
    return new Promise(resolve => {
        let timer, observer
        function finish(result) {
            clearTimeout(timer)
            observer?.disconnect()
            signal.removeEventListener('abort', check)
            resolve(result)
        }
        function check() {
            if (!live()) return finish({ message: '办理页面或登录身份已变化。', terminal: true })
            const root = surface()
            const invalid = root && [...root.querySelectorAll('.el-form-item__error')].find(available)
            if (invalid) {
                const name = compact(invalid.closest('.el-form-item')?.querySelector('.el-form-item__label')?.innerText)
                return finish({ message: '页面校验：' + compact(invalid.innerText), question: '请补充' + (name ? '「' + name + '」' : '表单中需要更正的内容') + '。' })
            }
            const fresh = [...pageMessages()].filter(([el, msg]) => msg && notices.get(el) !== msg)
            if (fresh.length) return finish({ message: '业务页面提示：' + fresh.map(([, msg]) => msg.slice(0, 300)).join('；'), terminal: true })
            if (root && (root !== before || formLabels(root) !== previousForm) &&
                (root.matches('.el-dialog,.el-drawer,[role="dialog"],.el-message-box') || root === before)) {
                return finish({ message: '已点击页面上的「' + step.buttonLabel + '」。', terminal: false })
            }
        }
        observer = new MutationObserver(check)
        observer.observe(document.body, { childList: true, subtree: true, characterData: true, attributes: true,
            attributeFilter: ['class', 'aria-hidden', 'aria-disabled', 'open'] })
        timer = setTimeout(() => finish({ message: dispatched, terminal: true }), step.requiresConfirmation ? 12000 : 2000)
        signal.addEventListener('abort', check, { once: true })
        check()
    })
}
