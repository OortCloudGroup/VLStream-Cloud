export function modelArtifactResponse(blob, headers, status) {
    const sha256 = headers?.get?.('x-model-sha256')
    if (status !== 200 || !sha256) return blob
    return { blob, sha256, size: Number(headers.get('content-length')) }
}

export async function verifyArtifactBytes(response, hashArtifact, signal) {
    if (!(response?.blob instanceof Blob) || response.blob.size <= 0 || !/^[\da-f]{64}$/i.test(response.sha256 || '')
        || response.size !== response.blob.size) throw new ArtifactIntegrityError('文件长度或服务端摘要缺失，无法核实。')
    const digest = await hashArtifact(response.blob, signal)
    if (digest !== response.sha256.toLowerCase()) throw new ArtifactIntegrityError('实际字节的 SHA-256 与归档摘要不一致。')
    return { size: response.size, digest }
}
export class ArtifactIntegrityError extends Error {}

export function artifactReadFailure(error, fallback) {
    if (error instanceof ArtifactIntegrityError) return error.message
    const status = Number(error?.httpStatus ?? error?.response?.status)
    if (status === 403) return '当前账号没有读取该文件的权限。'
    if (status === 404) return '当前任务或文件未找到，请核对原记录和文件类型。'
    if (status === 502) return '下载服务返回 HTTP 502，本次没有取得可校验的文件。请检查下载服务与原归档存储的连接，无需重新提交训练。'
    if (status >= 500 && status <= 599) return '下载服务返回 HTTP ' + status +
        '，未核实文件字节。请检查本环境能否读取原归档位置，无需重新提交训练。'
    if (error?.code === 'ECONNABORTED' || error?.code === 'ETIMEDOUT')
        return '读取原归档文件超时，暂时无法验证。可以稍后重查，无需重新训练。'
    if (error?.code === 'ERR_NETWORK') return '未收到下载服务的响应。可以稍后重查，当前无法确认原文件是否可读。'
    return fallback
}
