import { ref } from 'vue'
import { redactCacheError } from './cacheErrorPresentation.mjs'

export const assistantKey = Symbol('vls-assistant')

export function assistantErrorMessage(error, fallback = '业务查询失败') {
    const message = error?.response?.data?.msg || error?.response?.data?.message || error?.message
    if (typeof message !== 'string' || !message.trim()) return fallback
    if (/SQLException|JDBC Connection|MyBatis|org\.springframework\.|### (?:SQL|Error querying database)|Communications link failure/i.test(message)) {
        return '业务数据库暂时不可用。请稍后查询原记录，核对这次操作的结果。'
    }
    if (/Handler dispatch failed|nested exception is|java\.lang\.(?:NoSuchMethodError|LinkageError|NoClassDefFoundError)|com\.ruoyi\./i.test(message))
        return '业务服务暂时无法返回结果。请先查询原记录，避免重复提交操作。'
    return redactCacheError(message)
}

// Tool responses use a blank line between queries and a single newline per list item.
// Only translate report headings. Names and event details are business data.
export function assistantAnswerParagraphs(result, translate = text => text) {
    // The confirmation card already shows the complete impact and target ID.
    if (result.preview?.id && result.preview.summary?.trim() === result.answer.trim()) return []
    return result.answer.split(/\r?\n\s*\r?\n/).map(paragraph => {
        const lines = paragraph.trimEnd().split(/\r?\n/)
        if (result.sources?.length && lines.length > 1 && /^(?:来源|sources?)\s*[:：]/i.test(lines.at(-1))) {
            lines.pop()
        }
        const deviceList = result.tools?.includes('device_list') && /^列出 \d+ 台$/.test(lines[1])
        lines[0] = translate(lines[0])
        if (/^列出(?:最近)? \d+ (台|项|条)$/.test(lines[1])) lines[1] = translate(lines[1])
        if (deviceList) {
            for (let index = 2; index < lines.length; index++) {
                lines[index] = lines[index].replace(/（(在线|离线|状态未知)）$/, status => translate(status))
            }
        }
        return lines.join('\n')
    }).filter(Boolean)
}

const memoryKey = 'vls.assistant.conversation.v1'
const uuidPattern = /^[\da-f]{8}(?:-[\da-f]{4}){3}-[\da-f]{12}$/i

export function uuid() {
    if (globalThis.crypto.randomUUID) return globalThis.crypto.randomUUID()
    const bytes = globalThis.crypto.getRandomValues(new Uint8Array(16))
    bytes[6] = (bytes[6] & 15) | 64
    bytes[8] = (bytes[8] & 63) | 128
    const hex = Array.from(bytes, b => b.toString(16).padStart(2, '0')).join('')
    return [hex.slice(0, 8), hex.slice(8, 12), hex.slice(12, 16), hex.slice(16, 20), hex.slice(20)].join('-')
}

// The browser retains only an opaque per-tab conversation handle. The server owns
// historical context, permissions and the ordered object IDs behind list replies.
export function createAssistantConversation({ auth, query, loadMemory, eraseMemory, storage, saveTurn, loadTranscript, onSaveError }) {
    const turns = ref([])
    const pending = ref(false)
    let identity = auth.getIdentitySnapshot()
    let active
    let reading
    let restored = false
    let conversationId
    let referenceSnapshots = {}
    try {
        storage ??= globalThis.sessionStorage
        conversationId = storage?.getItem(memoryKey)
    } catch { /* Storage may be disabled in embedded browsers. */ }
    if (!uuidPattern.test(conversationId)) rotateId()

    function rotateId() {
        conversationId = uuid()
        // A newly generated handle has no transcript and cannot have legacy questions.
        if (loadTranscript) restored = true
        try { storage?.setItem(memoryKey, conversationId) } catch { /* Current page still works. */ }
    }

    function clear() {
        active?.abort()
        reading?.abort()
        reading = null
        active = null
        restored = false
        referenceSnapshots = {}
        pending.value = false
        turns.value = []
        identity = auth.getIdentitySnapshot()
    }

    function syncIdentity() {
        if (auth.isIdentityCurrent(identity)) return false
        syncScope()
        return true
    }

    function syncScope() {
        clear()
        rotateId()
    }

    async function newConversation() {
        const previous = conversationId
        syncScope()
        // Rotate synchronously so slow responses cannot repopulate the new thread.
        if (eraseMemory) await eraseMemory(previous)
    }

    async function restore() {
        syncIdentity()
        if ((!loadMemory && !loadTranscript) || restored || reading || turns.value.length) return
        const controller = new AbortController()
        reading = controller
        try {
            if (loadTranscript) {
                let saved
                try { saved = await loadTranscript(conversationId, 0, controller.signal) }
                catch (error) {
                    if (controller.signal.aborted || Number(error?.response?.data?.code || error?.response?.status) !== 404) return
                }
                if (reading !== controller || syncIdentity() || turns.value.length) return
                if (saved?.messages?.length && !saved.source) {
                    turns.value = transcriptTurns(saved.messages)
                    restored = true
                    return
                }
                if (saved?.source || !loadMemory) { rotateId(); return }
            }
            const response = await loadMemory(conversationId, controller.signal)
            if (reading !== controller || syncIdentity() || turns.value.length) return
            const questions = response?.data
            if (!Array.isArray(questions)) return
            if (loadTranscript && !questions.length) { rotateId(); return }
            turns.value = questions.filter(q => typeof q === 'string').slice(-64).map(question => ({
                question, result: { answer: '历史提问，可重新查询最新结果。', tools: [], sources: [] },
            }))
            restored = true
        } catch { /* Temporary backend errors must not block fresh queries. */ }
        finally { if (reading === controller) reading = null }
    }

    function transcriptTurns(messages) {
        return messages.filter(item => item.question && item.answer).map(item => ({
            question: item.question, historical: true, result: { answer: item.answer, tools: [], sources: [] },
        }))
    }

    function resume(id, messages) {
        if (pending.value || syncIdentity() || !uuidPattern.test(id)) return false
        clear()
        conversationId = id
        try { storage?.setItem(memoryKey, id) } catch { /* current page only */ }
        turns.value = transcriptTurns(messages)
        restored = true
        return true
    }

    async function send(question) {
        if (syncIdentity() || pending.value || !question.trim() || question.length > 1000) return
        const last = turns.value.at(-1)
        const text = question.trim()
        const retry = last?.retryable && last.question === text
        const requestId = retry ? last.requestId : uuid()
        const clarificationId = retry ? last.clarificationId : last?.result?.clarificationId
        const turn = { question: text, requestId, ...(clarificationId ? {clarificationId} : {}) }
        turns.value.push(turn)
        const controller = new AbortController()
        active = controller
        pending.value = true
        try {
            const response = await query({ question: turn.question, requestId, conversationId, ...(clarificationId ? {clarificationId} : {}),
                referenceSnapshots: { ...referenceSnapshots } }, controller.signal)
            if (active !== controller || syncIdentity()) return
            if (typeof response?.data?.answer !== 'string' || !response.data.answer.trim()) {
                throw new Error('助手服务未返回有效答复')
            }
            turns.value[turns.value.length - 1].result = response.data
            if (saveTurn) {
                const id = conversationId
                try {
                    await saveTurn(id, { requestId, question: turns.value.at(-1).displayQuestion || text, answer: response.data.answer })
                } catch {
                    if (active === controller && !syncIdentity()) onSaveError?.()
                }
                if (active !== controller || syncIdentity()) return
            }
            for (const tool of response.data.tools || []) {
                if (!['device_list', 'dataset_list', 'category_list', 'event_list', 'review_task_list', 'work_order_claimable_list'].includes(tool)) continue
                if (response.data.listSnapshotId === requestId) referenceSnapshots[tool] = requestId
                else delete referenceSnapshots[tool]
            }
        } catch (error) {
            if (active !== controller || syncIdentity()) return
            const status = error?.response?.status
            turns.value[turns.value.length - 1].retryable = !status || status >= 500
            const lastTurn = turns.value[turns.value.length - 1]
            lastTurn.error = assistantErrorMessage(error)
            if (error?.response?.headers?.['x-vls-assistant-recovery'] === 'model-settings') lastTurn.modelUnavailable = true
        } finally {
            if (active === controller) {
                active = null
                pending.value = false
            }
        }
    }

    return { turns, pending, send, clear, restore, resume, currentId: () => conversationId, newConversation, syncScope, syncIdentity }
}
