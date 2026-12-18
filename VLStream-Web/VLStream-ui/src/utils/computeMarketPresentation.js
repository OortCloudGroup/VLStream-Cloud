// Presentation only: keep stored inventory names and ownership unchanged.
export function marketResourceName(resource, field = 'name') {
  const name = resource?.[field] || ''
  return ['autodl', 'aliyun'].includes(resource?.provider)
    ? name.replace(/^OortCloud(?:[\s·\-_:：]+|(?=RTX|GPU))/i, '').trim()
    : name
}

// pointsPerHour is the configured sale quota, not the supplier's raw cost.
// Cost ×2 belongs to the trusted backend rate snapshot; never apply it twice here
// or label quota as CNY. Missing/zero paid rates do not mean a free offer.
export function marketHourlyPrice(resource) {
  if (resource?.billingType !== 'POINTS') return null
  const price = resource.pointsPerHour
  if (!['number', 'string'].includes(typeof price) || String(price).trim() === '') return null
  const amount = Number(price)
  return Number.isFinite(amount) && amount > 0 ? String(price).trim() : null
}

// Dated display reference, observed read-only in the authenticated AutoDL Pro
// instance console. This is not a live quote, provider API unit conversion,
// billing rate, or authorization to rent/start. Disk daily fees are excluded.
export const verifiedMarketPriceReference = Object.freeze({
  nodeId: '792022144331380001',
  provider: 'autodl',
  serverGroup: 'autodl-pro-7920a22db144',
  gpuAmount: 1,
  currency: 'CNY',
  costUnit: 'PER_INSTANCE_HOUR',
  costCentsPerHour: 646,
  saleMultiplier: 2,
  observedDate: '2026-10-19',
  source: 'https://www.autodl.com/console/instance/pro/list'
})

// Only the market view retires this exact historical card when its configured
// replacement is present. Stored resources, aliases and other pages are unchanged.
export function marketDisplayResources(resources = []) {
  const official = resource => resource?.configurationManaged === true
    && resource.configurationCode === 'official-autodl' && resource.provider === 'autodl'
    && String(resource.id) === '-6000'
  if (!resources.some(official)) return resources
  const legacy = verifiedMarketPriceReference
  const historical = resource => String(resource?.id) === legacy.nodeId
    && resource?.provider === legacy.provider && resource?.billingType === 'POINTS'
    && resource?.configurationManaged === false
    && (resource?.serverGroup === null || resource?.serverGroup === legacy.serverGroup)
  return resources.filter(resource => !historical(resource))
}

// Presentation only: a status hint for the card. The action buttons stay the authority
// for what the viewer may do; this never grants or blocks an operation.
const occupancyStatus = {
  FREE: { tone: 'idle', label: '空闲' },
  OWNED: { tone: 'mine', label: '使用中' },
  OCCUPIED: { tone: 'busy', label: '占用中' }
}
const claimStatus = {
  FREE: { tone: 'idle', label: '空闲' },
  MINE: { tone: 'mine', label: '使用中' },
  OTHER: { tone: 'busy', label: '占用中' },
  ISOLATED: { tone: 'unknown', label: '暂不可用' },
  SHARED_QUEUE: { tone: 'queue', label: '按任务排队' }
}
const unknownStatus = { tone: 'unknown', label: '状态待确认' }
export function marketAvailability(resource) {
  if (resource?.workUpOffer && resource.executionOccupancy === 'UNKNOWN') {
    return { tone: 'unknown', label: '在 WorkUp 确认状态' }
  }
  if (resource?.executionOccupancy) return occupancyStatus[resource.executionOccupancy] || unknownStatus
  if (resource?.claimState) return claimStatus[resource.claimState] || unknownStatus
  if (resource?.powerState === 'RUNNING') return { tone: 'idle', label: '运行中' }
  if (resource?.powerState === 'STOPPED') return { tone: 'unknown', label: '已关机' }
  return unknownStatus
}

export function marketPricePresentation(resource) {
  if (resource?.pricePolicy === 'VLS_FIXED') {
    const amount = resource.userHourlyPrice
    if (resource.currency && resource.currency !== resource.priceCurrency) return null
    if (resource.priceCurrency !== 'CNY' || resource.priceUnit !== 'PER_INSTANCE_HOUR'
      || typeof amount !== 'string' || !/^(0|[1-9]\d*)(\.\d{1,12})?$/.test(amount) || /^0(\.0+)?$/.test(amount)) return null
    return { amount: '￥' + amount, unit: '/整实例小时', reference: false, fixed: true }
  }
  if (resource?.configurationManaged && resource.provider === 'autodl') return null
  const configured = marketHourlyPrice(resource)
  if (configured !== null) return { amount: configured, unit: '额度/小时', reference: false }
  const evidence = verifiedMarketPriceReference
  // Never apply another instance's observation, replace a configured zero/invalid
  // rate, or reprice free stock. Require all existing identity/quota fields.
  if (resource?.billingType !== 'POINTS' || resource.pointsPerHour != null
    || String(resource.id) !== evidence.nodeId || resource.provider !== evidence.provider
    || resource.serverGroup !== evidence.serverGroup || resource.providerGpuAmount !== evidence.gpuAmount) return null
  return {
    amount: '￥' + (evidence.costCentsPerHour * evidence.saleMultiplier / 100).toFixed(2),
    unit: '/小时', reference: true, observedDate: evidence.observedDate,
    sourceNote: 'AutoDL Pro · ' + evidence.observedDate + ' · ￥6.46/小时 × 2'
  }
}
