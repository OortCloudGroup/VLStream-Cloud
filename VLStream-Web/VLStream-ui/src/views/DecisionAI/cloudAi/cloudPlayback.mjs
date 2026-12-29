// WVP identifiers may exceed Number.MAX_SAFE_INTEGER. Never substitute the first channel.
const streamId = value => value == null || value === '' ? null : String(value)
export const sourceKey = camera => JSON.stringify([camera.protocol, String(camera.deviceRowId), streamId(camera.streamId)])

export async function resolvePlayback(camera, streams) {
  const protocol = camera.protocol, rowId = String(camera.deviceRowId), id = streamId(camera.streamId)
  if (!/^[1-9][0-9]*$/.test(rowId) || (id !== null && !/^[0-9]+$/.test(id))) return null
  if (['VLSTREAM', 'GB28181', 'EHOME'].includes(protocol) && !id) return null
  const options = await streams(protocol, rowId)
  const source = options.find(option => option.supported && streamId(option.streamId) === id)
  if (!source) return null
  const local = ['ONVIF', 'RTSP'].includes(protocol) && source.type === 'RTSP' && !source.remote
  const square = protocol === 'ONVIF' && (source.remote === true || source.type === 'PLATFORM')
  return { protocol, rowId, streamId: id, name: source.name, local, square }
}

// Closing during a slow start must release the late response too.
export function openChannel(source, api, isCurrent, secure, ready, failed) {
  const selection = { protocol: source.protocol, deviceRowId: source.rowId, streamId: source.streamId }
  let closed = false, sessionId, timer
  function close() {
    closed = true
    clearTimeout(timer)
    if (!sessionId) return
    const id = sessionId
    sessionId = null
    api.closePreview(id, selection).catch(() => { /* WVP expires disconnected viewers. */ })
  }
  function fail() {
    if (closed) return
    close()
    failed()
  }
  async function renew() {
    if (closed) return
    if (!isCurrent()) return fail()
    try {
      await api.renewPreview(sessionId, selection)
      if (!closed) timer = setTimeout(renew, 30000)
    } catch { fail() }
  }
  api.openPreview(selection).then(result => {
    sessionId = result?.sessionId
    if (closed) return close()
    const rtc = secure ? result?.streamInfo?.rtcs : result?.streamInfo?.rtc
    if (!isCurrent() || !sessionId || (!result.flv && !rtc)) return fail()
    timer = setTimeout(renew, 30000)
    ready({ flv: result.flv, rtc })
  }).catch(fail)
  return close
}
