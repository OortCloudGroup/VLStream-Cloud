import { canCaptureVideoFrame } from './videoSquareCapture.mjs'
import { isBlankCanvasFrame } from './videoSquarePresentation.mjs'

export function liveVideo(video) {
  if (!canCaptureVideoFrame(video) || video.isConnected === false || video.paused || video.ended || video.error) return false
  const stream = video.srcObject
  return !stream?.getVideoTracks || stream.getVideoTracks().some(track => track.readyState === 'live' && !track.muted && track.enabled !== false)
}

export function frameNumber(video) {
  return video.getVideoPlaybackQuality?.().totalVideoFrames || video.webkitDecodedFrameCount || video.currentTime
}

// The caller supplies the exact player in the bound window. Never look up a focused video or a thumbnail.
export function sampleVideo(video, createCanvas = () => document.createElement('canvas')) {
  if (!liveVideo(video)) throw new Error('没有正在播放的实时画面')
  const scale = Math.min(1, 960 / Math.max(video.videoWidth, video.videoHeight))
  const canvas = createCanvas()
  canvas.width = Math.round(video.videoWidth * scale)
  canvas.height = Math.round(video.videoHeight * scale)
  const ctx = canvas.getContext('2d')
  if (!ctx) throw new Error('浏览器无法读取画面')
  try {
    ctx.drawImage(video, 0, 0, canvas.width, canvas.height)
    if (!isBlankCanvasFrame(ctx, canvas.width, canvas.height)) {
      const url = canvas.toDataURL('image/jpeg', .82)
      if (url.startsWith('data:image/jpeg;base64,') && url.length > 23) return url.slice(23)
    }
  } catch {
    throw new Error('浏览器无法读取此视频源，请检查播放权限')
  }
  throw new Error('未取得有效画面，请等视频正常播放后再试')
}

function playClip({ mime, data }, signal) {
  return new Promise((resolve, reject) => {
    if (!data || !['audio/mpeg', 'audio/wav', 'audio/ogg', 'audio/flac'].includes(mime)) return reject(new Error('未收到可播放的语音'))
    const audio = new Audio('data:' + mime + ';base64,' + data)
    const stop = () => finish()
    const timer = setTimeout(() => finish(new Error('本机语音播放超时')), 45000)
    const finish = error => {
      clearTimeout(timer)
      signal.removeEventListener('abort', stop)
      audio.onended = audio.onerror = null
      audio.pause()
      audio.removeAttribute('src')
      if (error) reject(error)
      else resolve()
    }
    signal.addEventListener('abort', stop, { once: true })
    audio.onended = stop
    audio.onerror = () => finish(new Error('本机无法播放合成语音'))
    audio.play().catch(error => finish(new Error(error.name === 'NotAllowedError'
      ? '浏览器阻止了语音播放，请允许此网站播放声音' : '本机语音播放失败')))
  })
}

// All layout dialogs share one speaker. An aborted entry cannot hold the queue or start playback.
export function createSpeaker(play = playClip) {
  let tail = Promise.resolve()
  return (clip, signal, valid) => {
    const next = tail.then(() => {
      if (!signal.aborted && valid()) return play(clip, signal)
    })
    tail = next.catch(() => {})
    return next
  }
}

export const playVideoAlert = createSpeaker()
