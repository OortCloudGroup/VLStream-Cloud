import request from '@/utils/request'

async function call(action, data, signal) {
  const result = await request({
    url: '/vls/assistant/video-square/' + action,
    method: 'post', data, signal, silentError: true, timeout: 155000,
  })
  return result.data
}

export const analyzeVideoWindow = (data, signal) => call('analyze', data, signal)
export const reportVideoAlert = (data, signal) => call('alert', data, signal)
export const synthesizeVideoAlert = (data, signal) => call('speech', data, signal)
