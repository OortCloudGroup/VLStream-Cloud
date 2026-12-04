export const ACCOUNT_CACHE_TTL_MS = 30000
export const STATIC_CATALOG_TTL_MS = 300000

export function resolvePopoverRefreshAction({
  sameSession,
  hasLoadedData,
  hasError,
  lastLoadedAt,
  now = Date.now(),
  force = false,
  ttlMs = ACCOUNT_CACHE_TTL_MS,
} = {}) {
  if (!sameSession || !hasLoadedData) return 'blocking'
  if (force || hasError || !lastLoadedAt || now - lastLoadedAt >= ttlMs) return 'background'
  return 'fresh'
}

export function shouldRefreshStaticCatalog({
  hasData,
  lastLoadedAt,
  now = Date.now(),
  force = false,
  ttlMs = STATIC_CATALOG_TTL_MS,
} = {}) {
  return Boolean(force || !hasData || !lastLoadedAt || now - lastLoadedAt >= ttlMs)
}
