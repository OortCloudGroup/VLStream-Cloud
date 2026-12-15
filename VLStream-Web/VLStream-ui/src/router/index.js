/*
 * SPDX-FileCopyrightText: 2026 OortCloud (https://vls.oortcloudsmart.com/en/)
 * SPDX-License-Identifier: MIT
 * Created by: ChaoQun Lei
 * Updated by: ChaoQun Lei
 */

import { safeAuthReturnPath } from '@/utils/authRedirect.mjs'
import { beginAuthCheck, failAuthCheck } from '@/utils/authCheckState'
import { LOCAL_EVENT_AUTH_SCOPE, isLocalEventRoute, selectRouteAuthScope } from '@/utils/localEventAccess.mjs'
import { createRouter, createWebHistory } from 'vue-router'
import { AuthManager } from '@/utils/auth'
import { capturePendingModelHubCallback } from '@/utils/modelHubAuth'
import { initializeLocalPlatformRealm } from '@/utils/localPlatformRealm'
import { stripAuthCallbackParams } from '@/utils/authCallbackParams.mjs'
import { logSafeRequestError } from '@/utils/safeRequestError.mjs'
import { canAccessPage, isSingleTenantPage } from '@/utils/menuAccess.mjs'
import { sampleTools } from '@/utils/sampleTools.mjs'
import { clearMenuPermissions, setMenuPermissions } from '@/utils/menuAccessState'
import { ElMessage } from 'element-plus'
import { translatePhrase } from '@/i18n'

const authManager = new AuthManager()

const routes = [
  {
    path: '/login',
    name: 'Login',
    component: () => import('@/views/Login.vue'),
    meta: { title: '登录', hideInMenu: true }
  },
  {
    path: '/',
    component: () => import('@/layout/index.vue'),
    redirect: '/workspace',
    meta: { requiresAuth: true },
    children: [
      {
        path: '/workspace',
        name: 'Workspace',
        component: () => import('@/views/Workspace.vue'),
        meta: { title: '工作台', icon: '工作台' }
      },
      {
        path: '/video-square',
        name: 'VideoSquare',
        component: () => import('@/views/VideoAggregation/VideoSquareRefactored.vue'),
        meta: { title: '视频广场', icon: '视频广场' }
      },
      {
        path: '/device-management',
        name: 'DeviceManagement',
        component: () => import('@/views/VideoAggregation/DeviceManagement.vue'),
        meta: { title: '设备管理', icon: '设备管理' }
      },
      {
        path: '/vlstream/device',
        name: 'VlstreamMqttDevice',
        component: () => import('@/views/VideoAggregation/VlstreamMqttDevice.vue'),
        meta: { title: 'VLStream 设备', parentMenu: 'video-aggregation' }
      },
      {
        path: '/custom/device',
        name: 'WvpCustomDevice',
        component: () => import('@/views/VideoAggregation/CustomProtocolDevice.vue'),
        meta: { title: '自定义协议设备', parentMenu: 'video-aggregation' }
      },
      {
        path: '/isup/isupDevice',
        name: 'WvpIsupDevice',
        component: () => import('@/views/isup/lsupDevice/index.vue'),
        meta: { title: 'ISUP 设备', parentMenu: 'video-aggregation' }
      },
      {
        path: '/ehome/device',
        name: 'WvpEhomeDevice',
        component: () => import('@/views/ehome/device/index.vue'),
        meta: { title: 'EHome 设备', parentMenu: 'video-aggregation' }
      },
      {
        path: '/rtsp/rtspDevice',
        name: 'WvpRtspDevice',
        component: () => import('@/views/rtsp/RtspDevice/index.vue'),
        meta: { title: 'RTSP 设备', parentMenu: 'video-aggregation' }
      },
      {
        path: '/onvif/cameraManage',
        name: 'WvpOnvifDevice',
        component: () => import('@/views/onvif/cameraManage/index.vue'),
        meta: { title: 'ONVIF 设备', parentMenu: 'video-aggregation' }
      },
      {
        path: '/dahua/dahuaDevice',
        name: 'WvpDahuaDevice',
        component: () => import('@/views/dahua/device/index.vue'),
        meta: { title: '大华设备', parentMenu: 'video-aggregation' }
      },
      {
        path: '/gbmanger/device',
        name: 'WvpGbDevice',
        component: () => import('@/views/wvp/device/index.vue'),
        meta: { title: '国标设备', parentMenu: 'video-aggregation' }
      },
      {
        path: '/gbmanger/cloudRecord',
        name: 'WvpCloudRecord',
        component: () => import('@/views/wvp/cloudRecord/index.vue'),
        meta: { title: '云端录像', parentMenu: 'video-aggregation' }
      },
      {
        path: '/gbmanger/streamPush',
        name: 'WvpStreamPush',
        component: () => import('@/views/wvp/streamPush/index.vue'),
        meta: { title: '推流列表', parentMenu: 'video-aggregation' }
      },
      {
        path: '/gbmanger/streamProxy',
        name: 'WvpStreamProxy',
        component: () => import('@/views/wvp/streamProxy/index.vue'),
        meta: { title: '拉流列表', parentMenu: 'video-aggregation' }
      },
      {
        path: '/gbmanger/platform',
        name: 'WvpPlatform',
        component: () => import('@/views/wvp/platform/index.vue'),
        meta: { title: '国标级联', parentMenu: 'video-aggregation' }
      },
      {
        path: '/gbmanger/recordPlan',
        name: 'WvpRecordPlan',
        component: () => import('@/views/wvp/recordPlan/index.vue'),
        meta: { title: '录像计划', parentMenu: 'video-aggregation' }
      },
      {
        path: '/gbmanger/administrativeGrouping',
        name: 'WvpAdministrativeGrouping',
        component: () => import('@/views/wvp/administrativeGrouping/index.vue'),
        meta: { title: '行政分组', parentMenu: 'video-aggregation' }
      },
      {
        path: '/gbmanger/thoroughfare',
        name: 'WvpThoroughfare',
        component: () => import('@/views/wvp/thoroughfare/index.vue'),
        meta: { title: '通道管理', parentMenu: 'video-aggregation' }
      },
      {
        path: '/gbmanger/alarm',
        name: 'WvpAlarm',
        component: () => import('@/views/wvp/alarm/index.vue'),
        meta: { title: '报警管理', parentMenu: 'video-aggregation' }
      },
      {
        path: '/gbmanger/node',
        name: 'WvpMediaServer',
        component: () => import('@/views/wvp/mediaServer/index.vue'),
        meta: { title: '节点管理', parentMenu: 'video-aggregation' }
      },
      {
        path: '/gbmanger/wvpLive',
        name: 'WvpLive',
        component: () => import('@/views/wvp/live/index.vue'),
        meta: { title: '分屏监控', parentMenu: 'video-aggregation' }
      },
      {
        path: '/channel/list/index/:deviceId/:parentChannelId?',
        name: 'WvpChannelList',
        component: () => import('@/views/wvp/channel/index.vue'),
        meta: { title: '通道列表', hideInMenu: true, parentMenu: 'video-aggregation', parentPath: '/gbmanger/device' }
      },
      {
        path: '/channel/gbRecordDetail/index/:deviceId/:channelId',
        name: 'WvpGbRecordDetail',
        component: () => import('@/views/wvp/gbRecordDetail/index.vue'),
        meta: { title: '设备录像', hideInMenu: true, parentMenu: 'video-aggregation', parentPath: '/gbmanger/device' }
      },
      {
        path: '/channel/cloudRecordDetail/index',
        name: 'WvpCloudRecordDetail',
        component: () => import('@/views/wvp/cloudRecordDetail/index.vue'),
        meta: { title: '云端录像', hideInMenu: true, parentMenu: 'video-aggregation', parentPath: '/gbmanger/cloudRecord' }
      },
      {
        path: '/platform/chooseChannel/index/:platformId',
        name: 'WvpChooseChannel',
        component: () => import('@/views/wvp/platform/chooseChannel.vue'),
        meta: { title: '通道共享', hideInMenu: true, parentMenu: 'video-aggregation', parentPath: '/gbmanger/platform' }
      },
      {
        path: '/recordPlan/associatedChannel/index/:id',
        name: 'WvpAssociatedChannel',
        component: () => import('@/views/wvp/recordPlan/associatedChannel.vue'),
        meta: { title: '关联通道', hideInMenu: true, parentMenu: 'video-aggregation', parentPath: '/gbmanger/recordPlan' }
      },
      {
        path: '/gbmanger/node/addMediaServer/index',
        name: 'WvpAddMediaServer',
        component: () => import('@/views/wvp/mediaServer/addMediaServer.vue'),
        meta: { title: '新增节点', hideInMenu: true, parentMenu: 'video-aggregation', parentPath: '/gbmanger/node' }
      },
      {
        path: '/gbmanger/node/updateMediaServer/index',
        name: 'WvpUpdateMediaServer',
        component: () => import('@/views/wvp/mediaServer/updateMediaServer.vue'),
        meta: { title: '编辑节点', hideInMenu: true, parentMenu: 'video-aggregation', parentPath: '/gbmanger/node' }
      },
      {
        path: '/device-edit',
        name: 'DeviceEdit',
        component: () => import('@/views/VideoAggregation/DeviceEditPage.vue'),
        meta: { title: '编辑设备', hideInMenu: true, parentMenu: 'video-aggregation', parentPath: '/device-management' }
      },
      {
        path: '/device-config',
        name: 'DeviceConfig',
        component: () => import('@/views/VideoAggregation/DeviceConfigPage.vue'),
        meta: { title: '配置参数', hideInMenu: true, parentMenu: 'video-aggregation', parentPath: '/device-management' }
      },
      {
        path: '/device-ai-event',
        name: 'DeviceAIEvent',
        component: () => import('@/views/VideoAggregation/DeviceAIEventPage.vue'),
        meta: { title: 'AI事件配置', hideInMenu: true, parentMenu: 'video-aggregation', parentPath: '/device-management' }
      },
      {
        path: '/camera-settings',
        name: 'CameraSettings',
        component: () => import('@/views/VideoAggregation/CameraSettings.vue'),
        meta: { title: '设置摄像机', hideInMenu: true, parentMenu: 'video-aggregation', parentPath: '/device-management' }
      },
      {
        path: '/event-management',
        name: 'EventManagement',
        component: async () => (await authManager.getTenantMode()) === 'multi'
          ? import('@/views/DecisionAI/EventManagement.vue')
          : import('@/views/events/page/eventManagement/secure.vue'),
        meta: { title: '事件管理', icon: '事件', authScope: LOCAL_EVENT_AUTH_SCOPE, workOrderForms: true }
      },
      {
        path: '/algorithm-management',
        name: 'AlgorithmManagement',
        component: () => import('@/views/AlgorithmWarehouse/AlgorithmManagement.vue'),
        meta: { title: '算法管理', icon: '算法管理' }
      },
      {
        path: '/llm-provider-management',
        name: 'LlmProviderManagement',
        component: () => import('@/views/AlgorithmWarehouse/LlmProviderManagement.vue'),
        meta: { title: '大模型管理', icon: '算法管理' }
      },
      {
        path: '/llm-review-tasks',
        name: 'LlmReviewTasks',
        component: () => import('@/views/DecisionAI/LlmReviewTasks.vue'),
        meta: { title: '大模型复核', icon: '智能分析结果' }
      },

      {
        path: '/scene-governance',
        name: 'SceneGovernance',
        component: () => import('@/views/DecisionAI/SceneGovernance.vue'),
        meta: { title: '场景治理', icon: '场景治理' }
      },
      {
        path: '/intelligent-analysis-request',
        name: 'IntelligentAnalysisRequest',
        component: () => import('@/views/DecisionAI/IntelligentAnalysisRequest.vue'),
        meta: { title: '智能分析', icon: '智能分析申请' }
      },
      {
        path: '/algorithm-training-platform',
        name: 'AlgorithmTrainingPlatform',
        component: () => import('@/views/AlgorithmWarehouse/AlgorithmTrainingPlatform.vue'),
        meta: { title: '算法训练平台', icon: '算法训练平台' }
      },
      ...sampleTools.map(({ path, name, title, mode, hint }) => ({
        path, name,
        component: () => import('@/views/AlgorithmTraining/DataManagement.vue'),
        meta: { title, icon: title, parentMenu: 'algorithm-warehouse', sampleTool: mode, hint }
      })),
      {
        path: '/data-management',
        name: 'DataManagement',
        component: () => import('@/views/AlgorithmTraining/DataManagement.vue'),
        meta: { title: '数据集管理', icon: '算法标注', parentMenu: 'algorithm-warehouse' }
      },
      {
        path: '/dataset-annotation',
        name: 'DatasetAnnotation',
        component: () => import('@/views/AlgorithmTraining/DatasetAnnotation.vue'),
        meta: { title: '数据标注', icon: '算法标注', parentMenu: 'algorithm-warehouse' }
      },
      {
        path: '/smart-annotation',
        name: 'SmartAnnotation',
        component: () => import('@/views/AlgorithmTraining/SmartAnnotation.vue'),
        meta: { title: '智能标注', icon: '算法标注', parentMenu: 'algorithm-warehouse' }
      },
      {
        path: '/llm-smart-annotation',
        name: 'LlmSmartAnnotation',
        component: () => import('@/views/AlgorithmTraining/LlmSmartAnnotation.vue'),
        meta: { title: '大模型标注', icon: '算法标注', parentMenu: 'algorithm-warehouse' }
      },
      {
        path: '/algorithm-standard',
        name: 'AlgorithmStandard',
        component: () => import('@/views/AlgorithmTraining/AlgorithmStandard.vue'),
        meta: { title: '算法标注', icon: '算法标注' }
      },
      {
        path: '/algorithm-model',
        name: 'AlgorithmModel',
        component: () => import('@/views/AlgorithmTraining/AlgorithmModel.vue'),
        meta: { title: '算法模型', icon: '算法模型' }
      },
      {
        path: '/algorithm-training',
        name: 'AlgorithmTraining',
        component: () => import('@/views/AlgorithmTraining/AlgorithmTraining.vue'),
        meta: { title: '算法训练', icon: '算法训练' }
      },
      {
        path: '/ssh-connection',
        name: 'SSHConnection',
        component: () => import('@/views/AlgorithmTraining/SSHConnection.vue'),
        meta: { title: 'SSH连接', icon: 'SSH连接' }
      },
      {
        path: '/monitoring-alarm',
        name: 'MonitoringAlarm',
        component: () => import('@/views/VideoAggregation/MonitoringAlarm.vue'),
        meta: { title: '监控告警', icon: '监控告警' }
      },
      {
        path: '/video-playback',
        name: 'VideoPlayback',
        component: () => import('@/views/VideoAggregation/VideoPlayback.vue'),
        meta: { title: '视频回放', icon: '视频回放' }
      },
      {
        path: '/design-drawing',
        name: 'DesignDrawing',
        component: () => import('@/views/DecisionAI/DesignDrawing.vue'),
        meta: { title: '设计图', icon: '设计图' }
      },
            {
        path: '/scene-edit',
        name: 'SceneEdit',
        component: () => import('@/views/DecisionAI/SceneEdit.vue'),
        meta: { title: '编辑场景', icon: '编辑场景' }
      },
      {
        path: '/cloud-algorithm-config',
        name: 'CloudAlgorithmConfig',
        component: () => import('@/views/DecisionAI/CloudAlgorithmConfig.vue'),
        meta: { title: '算法配置', icon: '算法配置' }
      },
      {
        path: '/algorithm-arrangement',
        name: 'AlgorithmArrangement',
        component: () => import('@/views/DecisionAI/AlgorithmArrangement.vue'),
        meta: { title: '算法配置', icon: '算法配置' }
      },
      {
        path: '/algorithm-task',
        name: 'AlgorithmTask',
        component: () => import('@/views/DecisionAI/AlgorithmTask.vue'),
        meta: { title: '任务配置', icon: '任务配置' }
      },
      {
        path: '/algorithm-orchestration',
        redirect: { name: 'AlgorithmTask' },
        meta: { hideInMenu: true }
      },
      {
        path: '/task-status',
        name: 'CloudTaskStatus',
        component: () => import('@/views/DecisionAI/TaskStatus.vue'),
        meta: { title: '任务状态', icon: '任务状态' }
      },
      {
        path: '/container-instances',
        name: 'ContainerInstances',
        component: () => import('@/views/AIComputingScheduling/MyTrainingTasks.vue'),
        meta: { title: '训练任务', icon: '容器实例' }
      },
      {
        path: '/compute-market', name: 'ComputeMarket',
        component: () => import('@/views/AIComputingScheduling/ComputeMarket.vue'),
        meta: { title: '算力市场', icon: '容器实例' }
      },
      {
        path: '/compute-management', name: 'ComputeManagement',
        component: () => import('@/views/AIComputingScheduling/AutoDlNodes.vue'),
        meta: { title: '算力管理', icon: '容器实例' }
      },
      {
        path: '/user-profile',
        name: 'UserProfile',
        component: () => import('@/views/UserProfile.vue'),
        meta: { title: '个人设置', icon: '个人设置' }
      },
      {
        path: '/cloud-platform',
        name: 'CloudPlatform',
        component: () => import('@/views/CloudPlatform/index.vue'),
        meta: { title: '云平台', icon: '云平台' }
      },
      {
        path: '/system/users',
        name: 'SystemUserManagement',
        component: () => import('@/views/System/UserManagement.vue'),
        meta: { title: '用户管理', icon: '用户管理' }
      },
      {
        path: '/system/roles',
        name: 'SystemRoleManagement',
        component: () => import('@/views/System/RoleManagement.vue'),
        meta: { title: '角色管理', icon: '角色管理' }
      },
      {
        path: '/system/menus',
        name: 'SystemMenuManagement',
        component: () => import('@/views/System/MenuManagement.vue'),
        meta: { title: '菜单管理', icon: '菜单管理' }
      },
      {
        path: '/system/depts',
        name: 'SystemDeptManagement',
        component: () => import('@/views/System/DeptManagement.vue'),
        meta: { title: '部门管理', icon: '部门管理' }
      },
      {
        path: '/system/posts',
        name: 'SystemPostManagement',
        component: () => import('@/views/System/PostManagement.vue'),
        meta: { title: '岗位管理', icon: '岗位管理' }
      },
      {
        path: '/system/data-scopes',
        name: 'SystemDataScopeManagement',
        component: () => import('@/views/System/DataScopeManagement.vue'),
        meta: { title: '数据权限', icon: '数据权限' }
      },
      {
        path: '/system/api-scopes',
        name: 'SystemApiScopeManagement',
        component: () => import('@/views/System/ApiScopeManagement.vue'),
        meta: { title: '接口权限', icon: '接口权限' }
      },
      {
        path: '/system/device-firmwares',
        name: 'SystemDeviceFirmwareManagement',
        component: () => import('@/views/System/DeviceFirmwareManagement.vue'),
        meta: { title: 'VLS协议设备固件管理', icon: '固件管理' }
      },
      {
        path: '/system/platform-logo',
        name: 'SystemPlatformLogoSettings',
        component: () => import('@/views/System/PlatformLogoSettings.vue'),
        meta: { title: '平台设置', icon: '平台设置' }
      },
      // === main full configuration ===
      {
        path: '/active-safety/events/secure',
        name: 'ActiveSafetySecureEvents',
        redirect: '/event-management',
        meta: { title: '主动安全事件', icon: '安全', hideInMenu: true }
      },
      {
        path: '/active-safety/work-orders/my',
        name: 'ActiveSafetyWorkOrdersMy',
        component: () => import('@/views/events/page/myWorkorder/myWorkorder.vue'),
        meta: { title: '我的工单', icon: '工单', workOrderForms: true }
      },
      {
        path: '/active-safety/work-orders/pending',
        name: 'ActiveSafetyWorkOrdersPending',
        component: () => import('@/views/events/page/workOrderDesignManage/pendingWorkOrder.vue'),
        meta: { title: '待办工单', icon: '工单', workOrderForms: true }
      },
      {
        path: '/active-safety/work-orders/completed',
        name: 'ActiveSafetyWorkOrdersCompleted',
        component: () => import('@/views/events/page/workOrderDesignManage/completedWorkOrder.vue'),
        meta: { title: '已办工单', icon: '工单', workOrderForms: true }
      },
      {
        path: '/active-safety/work-orders/claimable',
        name: 'ActiveSafetyWorkOrdersClaimable',
        component: () => import('@/views/events/page/workOrderDesignManage/workOrderClaim.vue'),
        meta: { title: '可接工单', icon: '工单', workOrderForms: true }
      },
      {
        path: '/active-safety/settings/secure',
        name: 'ActiveSafetySettingsSecure',
        component: () => import('@/views/events/page/eventManagement/sysSecure2.vue'),
        meta: { title: '主动安全设置', icon: '设置' }
      },
      {
        path: '/active-safety/settings/work-orders',
        name: 'ActiveSafetySettingsWorkOrders',
        component: () => import('@/views/events/page/eventManagement/sysWorkOrderSetting.vue'),
        meta: { title: '工单设置', icon: '设置', workOrderForms: true }
      },
      {
        path: '/workOrderDetails',
        name: 'ActiveSafetyWorkOrderDetails',
        component: () => import('@/pages/task_center/views/page/workOrderDetailsStep.vue'),
        meta: { title: '工单详情', icon: '设置', workOrderForms: true }
      }
    ]
  },
  { path: '/:pathMatch(.*)*', redirect: { name: 'Workspace' } }
]

initializeLocalPlatformRealm()
capturePendingModelHubCallback()

const router = createRouter({
  history: createWebHistory(import.meta.env.BASE_URL),
  routes
})

let latestNavigation
router.beforeEach(async (to, from, next) => {
  latestNavigation = to
  const superseded = () => latestNavigation !== to
  selectRouteAuthScope(to.meta)
  beginAuthCheck()

  try {
    const cleanRoute = router.resolve(stripAuthCallbackParams(to.fullPath))
    const finishRoute = () => next(to.fullPath === cleanRoute.fullPath ? undefined : {
      path: cleanRoute.path, query: cleanRoute.query, hash: cleanRoute.hash, replace: true
    })

    if (to.path === '/login') {
      clearMenuPermissions()
      if (!authManager.hasPlatformCallbackToken()) {
        authManager.cleanUrlToken()
        return finishRoute()
      }
      const userInfo = await authManager.checkUrlToken()
      if (superseded()) return next(false)
      return userInfo
        ? next({ path: safeAuthReturnPath(cleanRoute.query.redirect, import.meta.env.BASE_URL), replace: true })
        : next({ path: cleanRoute.path, query: { ...cleanRoute.query, platformCallbackError: '1' }, hash: cleanRoute.hash, replace: true })
    }

    if (!to.meta.requiresAuth) {
      authManager.cleanUrlToken()
      return finishRoute()
    }

    const hasPlatformCallbackToken = authManager.hasPlatformCallbackToken()
    const localSessionOnly = isLocalEventRoute(to.meta)
    const checkingIdentity = authManager.getIdentitySnapshot()
    let userInfo = await (localSessionOnly
      ? authManager.checkLocalEventLogin()
      : authManager.checkExternalPlatformLogin())
    if (superseded()) return next(false)
    if (!hasPlatformCallbackToken && !authManager.isIdentityCurrent(checkingIdentity)) {
      selectRouteAuthScope(from.meta)
      return next(false)
    }

    if (userInfo) {
      // The exchange response may omit permissions. Verify the newly established local session.
      if (!Array.isArray(userInfo.permissions)) {
        const identity = authManager.getIdentitySnapshot()
        userInfo = await authManager.checkLocalToken({ localSessionOnly })
        if (superseded()) return next(false)
        if (!authManager.isIdentityCurrent(identity)) {
          selectRouteAuthScope(from.meta)
          return next(false)
        }
      }
      if (!userInfo || !Array.isArray(userInfo.permissions)) throw new Error('权限信息暂不可用')

      const matched = to.matched[to.matched.length - 1]
      const page = matched?.path || to.path
      const identity = authManager.getIdentitySnapshot()
      const tenantMode = isSingleTenantPage(page) ? await authManager.getTenantMode() : undefined
      if (superseded()) return next(false)
      if (!authManager.isIdentityCurrent(identity)) {
        selectRouteAuthScope(from.meta)
        return next(false)
      }
      setMenuPermissions(userInfo)
      if (!canAccessPage(page, userInfo.permissions, tenantMode)) {
        ElMessage.warning(translatePhrase('没有访问该页面的权限'))
        return next({ path: '/workspace', replace: true })
      }
      return finishRoute()
    }

    const tenantMode = await authManager.getTenantMode()
    if (superseded()) return next(false)
    clearMenuPermissions()
    if (tenantMode === 'multi' && !hasPlatformCallbackToken && !localSessionOnly) {
      selectRouteAuthScope(from.meta)
      next(false)
      authManager.redirectToPlatformLogin(cleanRoute.fullPath)
      return
    }
    if (hasPlatformCallbackToken) authManager.cleanUrlToken()
    return next({ path: '/login', query: { redirect: cleanRoute.fullPath } })
  } catch (error) {
    if (superseded()) return next(false)
    selectRouteAuthScope(from.meta)
    logSafeRequestError('路由认证检查失败', error)
    authManager.cleanUrlToken()
    failAuthCheck(error, stripAuthCallbackParams(to.fullPath))
    return next(false)
  }
})

router.onError((error, to, from) => {
  if (to !== latestNavigation) return
  selectRouteAuthScope(from.meta)
  logSafeRequestError('页面资源加载失败', error)
  failAuthCheck(error, stripAuthCallbackParams(to.fullPath), { reload: true })
})

export default router
