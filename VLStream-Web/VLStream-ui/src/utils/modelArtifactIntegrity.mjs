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
