export const cameraKey = row => row.protocol + ':' + row.id
export const canConfigureCamera = row => !row.unavailable && (row.protocol !== 'VLSTREAM' || row.state === 'ONLINE')
export const cameraStatus = row => row.unavailable ? '不可用' :
  row.state === 'ONLINE' ? '在线' : row.state === 'OFFLINE' ? '离线' : '待核验取流'

// The roster contains opaque WVP row IDs only. Resolve just the displayed page unless
// searching by name, which needs the current names of all managed rows in this filter.
export async function cameraPage(roster, { protocol, keyword, page, size = 10 }, lookup) {
  const refs = roster.filter(row => !protocol || row.protocol === protocol)
  const search = keyword.trim().toLowerCase()
  const paginate = rows => {
    const current = Math.max(1, Math.min(page, Math.ceil(rows.length / size)))
    return { rows: rows.slice((current - 1) * size, current * size), total: rows.length, page: current }
  }
  const result = paginate(refs)
  const requested = search ? refs : result.rows
  const groups = new Map()
  for (const row of requested) {
    if (!groups.has(row.protocol)) groups.set(row.protocol, [])
    groups.get(row.protocol).push(String(row.id))
  }
  const details = new Map()
  await Promise.all([...groups].map(async ([key, ids]) => {
    for (let start = 0; start < ids.length; start += 50) {
      const rows = await lookup(key, ids.slice(start, start + 50))
      for (const row of rows) details.set(cameraKey({ ...row, protocol: key }), row)
    }
  }))
  const rows = requested.map(ref => {
    const detail = details.get(cameraKey(ref))
    return detail ? { ...detail, ...ref } : { ...ref, unavailable: true }
  })
  if (!search) return { ...result, rows }
  return paginate(rows.filter(row => [row.deviceName, row.deviceId, row.id].some(value =>
    String(value ?? '').toLowerCase().includes(search))))
}
