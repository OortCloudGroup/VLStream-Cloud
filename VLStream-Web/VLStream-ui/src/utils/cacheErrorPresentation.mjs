// Older API instances can return a cache driver's full command arguments.
export function redactCacheError(message) {
    if (typeof message === 'string' && /Redis(?: server)? response timeout|org\.redisson\.client\.|Redis node:|Authorization:login:token/i.test(message))
        return '业务缓存暂时不可用，请稍后核对原记录。'
    return message
}
