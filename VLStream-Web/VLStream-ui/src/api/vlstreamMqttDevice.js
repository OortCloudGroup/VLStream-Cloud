/*
 * SPDX-FileCopyrightText: 2026 OortCloud (https://vls.oortcloudsmart.com/en/)
 * SPDX-License-Identifier: MIT
 * Created by: ChaoQun Lei
 * Updated by: ChaoQun Lei
 */

import request from '@/utils/wvpRequest'

// VLStream page WVP device、 and can , VLS interface.
export const getMqttDevicePage = params => request({
  url: '/vlstream/device/list',
  method: 'get',
  params: {
    ...params,
    pageNum: params.pageNum ?? params.current,
    pageSize: params.pageSize ?? params.size
  }
})

// Count-only read of the same list (one row per page) for the online/offline stat tiles.
export const getMqttDeviceOnlineCount = params => request({
  url: '/vlstream/device/list',
  method: 'get',
  silentError: true,
  params: { ...params, pageNum: 1, pageSize: 1 }
})

export const getMqttDeviceStreams = (deviceRowId, { silentError = false } = {}) => request({
  url: `/vlstream/device/${deviceRowId}/streams`,
  method: 'get',
  silentError
})

export const getMqttDeviceDetail = (deviceRowId, options = {}) => request({
  url: `/vlstream/device/${deviceRowId}/detail`,
  method: 'get',
  silentError: options.silentError === true
})

// Status and stream listings omit original source URLs. The square handles failures in the affected tile.
export const getMqttSquareStatus = deviceRowId => request({ url: `/vlstream/device/${deviceRowId}/square-status`, method: 'get', silentError: true })
export const getMqttSquareStreams = deviceRowId => request({ url: `/vlstream/device/${deviceRowId}/square-streams`, method: 'get', silentError: true })
export const createMqttSquarePreview = (deviceRowId, streamId) => request({
  url: `/vlstream/device/${deviceRowId}/square-preview`, method: 'post', data: { streamId }, silentError: true
})

export const deployMqttDeviceFirmware = (deviceRowId, firmwareId) => request({
  url: `/vlstream/device/${deviceRowId}/firmware-upgrades`,
  method: 'post',
  data: { firmwareId }
})

export const cancelMqttDeviceFirmwareTask = (deviceRowId, requestId) => request({
  url: `/vlstream/device/${deviceRowId}/firmware-upgrades/${requestId}/cancel`,
  method: 'post'
})

export const createMqttDevicePreview = (deviceRowId, streamId, { silentError = false } = {}) => request({
  url: `/vlstream/device/${deviceRowId}/preview`,
  method: 'post',
  data: { streamId },
  silentError
})

export const getMqttDeviceMediaStatus = () => request({
  url: '/vlstream/device/media/status',
  method: 'get'
})
