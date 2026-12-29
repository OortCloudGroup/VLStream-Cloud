import { frameNumber, liveVideo, playVideoAlert, sampleVideo } from './videoSquareHostingMedia.mjs'
import { uuid } from './assistantConversation.mjs'

export function hostingSource(device, selected) {
  if (!selected?.protocol || selected.rowId == null || !Array.isArray(device?.sources)) return null
  const source = device.sources.find(item => item?.protocol === selected.protocol && item.rowId === selected.rowId)
  const shared = value => value?.shared || value?.deviceRef || value?.access?.readOnly || value?.access?.canControl === false ||
    (value?.viewerAccess != null && value.viewerAccess !== 'OWNER')
  if (!source || !device.id || shared(device) || shared(source) ||
      !['VLSTREAM', 'RTSP', 'ONVIF', 'CUSTOM'].includes(source.protocol) ||
      (source.protocol === 'VLSTREAM' && source.viewerAccess !== 'OWNER')) return null
  return {
    catalogId: String(device.id), protocol: source.protocol, rowId: String(source.rowId),
    deviceId: source.deviceId == null ? null : String(source.deviceId),
    channel: source.channel == null ? null : String(source.channel),
  }
}

export const initialHosting = () => ({
  conversationId: uuid(),
  messages: [], draft: '', proposal: null, rule: null, seconds: 10, asking: false, checking: false,
  visionProvider: false, allowSpeech: false, status: '', warning: '', speechError: '', model: '', checks: 0, alert: '', unread: 0,
})

function messageFor(error) {
  const detail = error?.response?.data?.msg || error?.response?.data?.message || error?.message
  if (error?.code === 'ECONNABORTED') return '等待 OortCloud 超时，请稍后手动重试'
  if (error?.code === 'ERR_NETWORK') return '网络连接失败，请检查网络'
  if (!detail || typeof detail !== 'string' || /https?:|data:image|bearer /i.test(detail)) return '当前服务不可用，请稍后重试'
  return detail.slice(0, 220)
}

// One instance is owned by one keyed player. Frames and AbortControllers stay out of reactive state.
export function createWindowHosting({ state, source, number, resolveVideo, analyze, speech, report, saveTurn, onAlert,
  capture = sampleVideo, play = playVideoAlert, now = Date.now, schedule = setTimeout, cancel = clearTimeout }) {
  let binding, timer, monitor, controller, previous, pendingQuestion
  let matched = false, unknown = 0, speaking = false
  const history = []
  const mediaEvents = ['pause', 'ended', 'emptied', 'error']
  function append(kind, text) {
    state.messages.push({ kind, text, at: new Date(now()).toLocaleTimeString('zh-CN', { hour12: false }) })
    if (state.messages.length > 60) state.messages.shift()
  }
  function stop(reason = '') {
    cancel(timer)
    cancel(monitor)
    controller?.abort()
    if (binding) for (const event of mediaEvents) binding.video.removeEventListener(event, lost)
    binding = controller = previous = pendingQuestion = null
    speaking = state.asking = state.checking = false
    if (state.rule) append('notice', reason ? '值守已停止，' + reason : '已停止值守')
    state.rule = null
    state.status = ''
    state.warning = reason
  }
  function lost() {
    stop('实时画面已中断，请恢复播放后重试')
  }
  function valid(cycle) {
    if (!cycle || controller !== cycle || cycle.signal.aborted) return false
    const video = resolveVideo()
    if (binding.video !== video || !liveVideo(video) || binding.stream !== (video.srcObject || video.currentSrc)) {
      lost()
      return false
    }
    const current = frameNumber(video)
    if (binding.frame !== current) {
      binding.frame = current
      binding.updated = now()
    } else if (now() - binding.updated > 4000) {
      lost()
      return false
    }
    return true
  }
  function bind() {
    if (controller) return valid(controller) ? controller : null
    const video = resolveVideo()
    if (!source || !liveVideo(video)) {
      state.warning = source ? '没有正在播放的实时画面' : '当前视频源不可使用 AI 托管'
      return null
    }
    const cycle = new AbortController()
    controller = cycle
    binding = { video, stream: video.srcObject || video.currentSrc, frame: frameNumber(video), updated: now() }
    for (const event of mediaEvents) video.addEventListener(event, lost)
    const checkMedia = () => {
      if (valid(cycle)) monitor = schedule(checkMedia, 1000)
    }
    monitor = schedule(checkMedia, 1000)
    return cycle
  }

  async function announce(result, cycle) {
    if (speaking || state.speechError) return
    speaking = true
    try {
      if (!result.ticket) throw new Error('未取得本次播报凭证')
      const clip = await speech({ source, ticket: result.ticket, text: result.text, windowNumber: number() }, cycle.signal)
      if (valid(cycle)) await play(clip, cycle.signal, () => valid(cycle))
    } catch (error) {
      if (!valid(cycle)) return
      const code = Number(error?.response?.data?.code || error?.response?.status)
      state.speechError = messageFor(error)
      append('notice', '仅文字提醒 · ' + state.speechError)
      if (code === 401 || code === 403) stop(state.speechError)
    } finally {
      if (controller === cycle) speaking = false
    }
  }

  async function observe(result, cycle, request) {
    state.checks++
    state.model = result.model
    if (result.kind === 'UNKNOWN') {
      state.status = '无法确定 · ' + result.text
      if (++unknown >= 3) stop('连续三次无法确定，请检查画面或调整条件')
      return
    }
    unknown = 0
    if (result.kind === 'CLEAR') {
      matched = false
      state.status = '未命中 · ' + result.text
    } else if (result.kind === 'MATCH') {
      state.status = (matched ? '持续命中 · ' : '已命中 · ') + result.text
      if (!matched) {
        matched = true
        state.alert = result.text
        state.unread++
        append('alert', '当时窗口 ' + number() + ' · ' + result.text)
        const message = state.messages.at(-1)
        if (request.announce) void announce(result, cycle)
        if (report) {
          try {
            if (!result.alertTicket) throw new Error('未取得本次平台告警凭证')
            const eventId = await report({ source, ticket: result.alertTicket, text: result.text,
              model: result.model, confidence: result.confidence, condition: request.condition,
              conversationId: state.conversationId, frame: request.frame, previous: request.previous }, cycle.signal)
            if (!valid(cycle)) return
            if (!eventId) throw new Error('未收到事件编号')
            message.eventId = String(eventId)
            onAlert?.(message)
          } catch (error) {
            if (!valid(cycle)) return
            const reason = '平台告警未确认，请核对事件管理。' + messageFor(error)
            stop(reason)
            onAlert?.({ text: reason })
          }
        }
      }
    } else throw new Error('模型未返回有效判断')
  }

  async function tick(cycle) {
    if (!valid(cycle) || !state.rule) return
    if (state.asking) {
      timer = schedule(() => tick(cycle), 500)
      return
    }
    const started = now()
    state.checking = true
    try {
      const frame = capture(binding.video)
      const { text, change } = state.rule
      if (change && !previous) state.status = '已记录首帧，等待下一帧比较'
      else {
        const request = { source, visionProvider: state.visionProvider, condition: text, frame, change, previous,
          conversationId: !matched && report ? state.conversationId : undefined,
          announce: (!state.visionProvider || state.allowSpeech) && !matched && !state.speechError && !speaking }
        const result = await analyze(request, cycle.signal)
        if (!valid(cycle)) return
        await observe(result, cycle, request)
      }
      if (change && controller === cycle) previous = frame
    } catch (error) {
      if (controller === cycle) stop(messageFor(error))
    } finally {
      if (controller === cycle) {
        state.checking = false
        timer = schedule(() => tick(cycle), Math.max(500, state.seconds * 1000 - (now() - started)))
        if (pendingQuestion) void ask()
      }
    }
  }

  function start() {
    if (!state.proposal?.text.trim() || state.rule || state.asking) return
    const cycle = bind()
    if (!cycle) return
    state.rule = state.proposal
    state.proposal = null
    state.warning = state.speechError = state.alert = ''
    unknown = state.checks = state.unread = 0
    matched = false
    append('notice', '已开始值守 · 每 ' + state.seconds + ' 秒检查一次')
    void tick(cycle)
  }

  async function ask() {
    const question = pendingQuestion || state.draft.trim()
    if (!question || (state.asking && !pendingQuestion)) return
    const cycle = bind()
    if (!cycle) return
    state.asking = true
    state.warning = ''
    if (!pendingQuestion) {
      append('user', question)
      state.draft = ''
      state.proposal = null
    }
    if (state.checking) {
      pendingQuestion = question
      return
    }
    pendingQuestion = null
    try {
      const result = await analyze({ source, visionProvider: state.visionProvider, question, history: history.slice(-8), frame: capture(binding.video) }, cycle.signal)
      if (!valid(cycle)) return
      state.model = result.model
      if (!['RULE', 'ANSWER'].includes(result.kind)) throw new Error('未收到有效回答')
      const answer = result.kind === 'RULE' ? '值守条件 · ' + result.text : result.text
      append('assistant', answer)
      if (saveTurn) {
        try {
          await saveTurn(state.conversationId, { requestId: uuid(), question, answer, source })
        } catch {
          if (controller === cycle) stop('对话未能保存，请检查权限和网络后重试')
          return
        }
        if (!valid(cycle)) return
      }
      if (result.kind === 'RULE') {
        state.proposal = { text: result.text, change: result.change }
      }
      history.push('用户：' + question, '助手：' + result.text)
      if (history.length > 8) history.splice(0, 2)
      if (!state.rule) stop()
    } catch (error) {
      if (controller === cycle) stop(messageFor(error))
    } finally {
      if (controller === cycle) state.asking = false
    }
  }

  function resume(id = uuid(), messages = []) {
    if (state.rule || state.asking) return false
    stop()
    history.length = 0
    Object.assign(state, initialHosting(), { conversationId: id, visionProvider: state.visionProvider })
    for (const item of messages) {
      if (item.eventId) {
        state.messages.push({ kind: 'alert', text: item.answer, eventId: item.eventId, at: new Date(Number(item.createdAt)).toLocaleString() })
      } else if (item.question) {
        append('user', item.question)
        append('assistant', item.answer)
        history.push('用户：' + item.question, '助手：' + item.answer)
      }
    }
    history.splice(0, Math.max(0, history.length - 8))
    return true
  }
  return { ask, start, stop, resume }
}
