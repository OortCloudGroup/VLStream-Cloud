export const VIDEO_PRESENTATIONS = ['default', 'bottom', 'grid']

export function applyVideoPresentation(dialog, mode) {
    if (!VIDEO_PRESENTATIONS.includes(mode)) throw new RangeError('Invalid video presentation')
    if (mode === 'default' && dialog.layoutCount > 1) {
        const preferred = dialog.activeWindowIndex || 0
        const selectedIndex = dialog.cameras[preferred] ? preferred : Math.max(0, dialog.cameras.findIndex(Boolean))
        const selected = dialog.cameras[selectedIndex] || null
        dialog.cameras = [selected]
        if (dialog.windowIds) dialog.windowIds = [dialog.windowIds[selectedIndex]]
        dialog.layoutCount = 1
        dialog.layoutVariant = 'grid'
        dialog.activeWindowIndex = 0
    }
    dialog.presentationMode = mode
}

export function hasLiveVideoTrack(stream) {
    return Boolean(
        stream &&
        typeof stream.getVideoTracks === 'function' &&
        stream.getVideoTracks().some(track => track && track.readyState !== 'ended')
    )
}

export function isBlankCanvasFrame(context, width, height) {
    if (typeof context?.getImageData !== 'function' || width <= 0 || height <= 0) return false
    const { data } = context.getImageData(0, 0, width, height)
    if (!data?.length) return false
    const pixels = Math.floor(data.length / 4)
    const stride = Math.max(1, Math.floor(pixels / 512))
    for (let index = 0; index < pixels; index += stride) {
        const offset = index * 4
        if (data[offset + 3] > 0 && (data[offset] > 8 || data[offset + 1] > 8 || data[offset + 2] > 8)) {
            return false
        }
    }
    return true
}

export function captureThumbnailFrame(video, createCanvas = () => document.createElement('canvas'), { allowBlank = false } = {}) {
    if (!video || video.readyState < 2 || !video.videoWidth || !video.videoHeight) return null
    try {
        const canvas = createCanvas()
        const scale = Math.min(280 / video.videoWidth, 280 / video.videoHeight)
        canvas.width = Math.max(1, Math.round(video.videoWidth * scale))
        canvas.height = Math.max(1, Math.round(video.videoHeight * scale))
        const context = canvas.getContext('2d')
        if (!context) return null
        context.drawImage(video, 0, 0, canvas.width, canvas.height)
        if (!allowBlank && isBlankCanvasFrame(context, canvas.width, canvas.height)) return null
        return canvas.toDataURL('image/jpeg', .75)
    } catch {
        // A cross-origin or unavailable frame keeps its real placeholder.
        return null
    }
}

export function createThumbnailFrameCapturer({
    capture = captureThumbnailFrame,
    hasFrame = () => false,
    onFrame,
    maxAttempts = 12,
    intervalMs = 250,
    setTimeoutFn = globalThis.setTimeout,
    clearTimeoutFn = globalThis.clearTimeout,
} = {}) {
    const jobs = new Map()

    const cancel = id => {
        const job = jobs.get(id)
        if (!job) return
        job.cancelled = true
        jobs.delete(id)
        if (job.timer != null) clearTimeoutFn(job.timer)
        if (job.frameId != null && typeof job.video.cancelVideoFrameCallback === 'function') {
            job.video.cancelVideoFrameCallback(job.frameId)
        }
    }

    const captureNow = (id, video, { force = false } = {}) => {
        if (!id || !video) return false
        if (!force && hasFrame(id)) {
            cancel(id)
            return true
        }
        const frame = capture(video)
        if (!frame) return false
        cancel(id)
        onFrame?.(id, frame)
        return true
    }

    const schedule = (id, video, { force = false } = {}) => {
        if (captureNow(id, video, { force })) return
        if (!id || !video || video.isConnected === false || maxAttempts <= 0) return
        if (!force && hasFrame(id)) return
        cancel(id)
        const job = { timer: null, frameId: null, video, attempts: 0, cancelled: false }
        jobs.set(id, job)

        const runAttempt = () => {
            if (job.cancelled || jobs.get(id) !== job) return
            job.timer = null
            job.frameId = null
            if (video.isConnected === false || (!force && hasFrame(id))) {
                cancel(id)
                return
            }
            job.attempts += 1
            const frame = capture(video)
            if (frame) {
                cancel(id)
                onFrame?.(id, frame)
                return
            }
            if (job.attempts >= maxAttempts) {
                cancel(id)
                return
            }
            scheduleNext()
        }

        const scheduleNext = () => {
            if (job.cancelled || jobs.get(id) !== job) return
            job.timer = setTimeoutFn(() => {
                job.timer = null
                if (job.cancelled || jobs.get(id) !== job) return
                if (video.isConnected === false || (!force && hasFrame(id))) {
                    cancel(id)
                    return
                }
                if (typeof video.requestVideoFrameCallback === 'function') {
                    job.frameId = video.requestVideoFrameCallback(() => {
                        job.frameId = null
                        runAttempt()
                    })
                } else {
                    runAttempt()
                }
            }, intervalMs)
        }

        scheduleNext()
    }

    const dispose = () => {
        for (const id of [...jobs.keys()]) cancel(id)
    }

    return { captureNow, schedule, cancel, dispose }
}
