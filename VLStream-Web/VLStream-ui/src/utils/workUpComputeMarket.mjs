const workUp = 'https://workup.oortcloudsmart.com:2443'
const market = workUp + '/bus/apaas-vls-server/vlsCompute/public-market'

export function isPublicOffer(row) {
  return row?.claimState === 'PENDING_CONFIGURATION' && /^public-\d+$/.test(row.id)
}

// A public offer's index is not a node ID. Never issue a local command with a
// remote identifier or assume the two catalogs have the same ordering.
const companyNode = row => row?.configurationManaged === true &&
  ['FREE', 'OCCUPIED', 'OWNED', 'UNKNOWN'].includes(row.executionOccupancy) && /^-[1-9]\d*$/.test(row.id)
const sameOffer = (a, b) => ['name', 'gpuModel', 'billingType', 'schedulingMode']
  .every(key => typeof a[key] === 'string' && a[key] === b[key])

const localDevelopment = (origin, development) =>
  development && ['localhost', '127.0.0.1', '[::1]'].includes(new URL(origin).hostname)

export function workUpComputePage(origin, path, nodes = [], development = false) {
  if (origin === workUp || (localDevelopment(origin, development) && nodes.some(companyNode))) return ''
  return workUp + '/bus/vls-ui/' + (path === '/smart-annotation' ? 'smart-annotation' : 'algorithm-training')
}

export function workUpDestination(row) {
  if (!row?.workUpOffer) return ''
  const base = workUp + '/bus/vls-ui/'
  if (row.billingType === 'FREE') return base + 'algorithm-training'
  return base + 'compute-market' + (/^-[1-9]\d*$/.test(row.workUpNodeId) ? '?nodeId=' + row.workUpNodeId : '')
}

// Compatibility for installed backends which only project specifications.
// Never forward a VLS or platform login to read public availability.
async function liveMarket() {
  const controller = new AbortController()
  const timer = setTimeout(() => controller.abort(), 5500)
  const rows = []
  try {
    for (let page = 1; page <= 100; page++) {
      const response = await fetch(market + '?page=' + page + '&pageSize=20', {
        signal: controller.signal, redirect: 'error', credentials: 'omit',
        referrerPolicy: 'no-referrer', cache: 'no-store'
      })
      if (!response.ok) return []
      const body = await response.json()
      if (body.page !== page || !Number.isInteger(body.total) || !Array.isArray(body.items) || body.items.length > 20) return []
      rows.push(...body.items)
      if (rows.length === body.total) return rows
      if (body.items.length < 20) return []
    }
    return []
  } catch {
    return []
  } finally {
    clearTimeout(timer)
  }
}

export async function withWorkUpMarket(rows, origin, development = false) {
  if (origin === workUp) return rows
  // Local routing only applies to real execution nodes returned by the backend.
  // A public card stays display-only even on a developer machine.
  const local = localDevelopment(origin, development)
  const live = rows.some(row => isPublicOffer(row) && !row.workUpStatusProvided) ? await liveMarket() : []
  return rows.map(row => {
    if (companyNode(row)) return local ? row : { ...row, workUpOffer: true, workUpNodeId: row.id }
    if (!isPublicOffer(row)) return row
    const matches = live.filter(candidate => candidate && sameOffer(row, candidate))
    const state = row.workUpStatusProvided ? row.executionOccupancy
      : matches.length === 1 ? matches[0].executionOccupancy : 'UNKNOWN'
    return {
      ...row, workUpOffer: true,
      executionOccupancy: ['FREE', 'OCCUPIED'].includes(state) ? state : 'UNKNOWN'
    }
  })
}
