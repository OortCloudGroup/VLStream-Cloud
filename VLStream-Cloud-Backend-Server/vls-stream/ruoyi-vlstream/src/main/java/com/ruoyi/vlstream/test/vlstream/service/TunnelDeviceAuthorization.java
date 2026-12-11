/*
 * SPDX-FileCopyrightText: 2026 OortCloud (https://vls.oortcloudsmart.com/en/)
 * SPDX-License-Identifier: MIT
 */
package com.ruoyi.vlstream.test.vlstream.service;

import cn.dev33.satoken.stp.StpUtil;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.ruoyi.common.core.domain.model.LoginUser;
import com.ruoyi.common.enums.UserType;
import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.common.helper.LoginHelper;
import com.ruoyi.common.helper.TenantContextHolder;
import com.ruoyi.vlstream.test.vlstream.pojo.entity.DeviceInfo;
import com.ruoyi.vlstream.test.vlstream.pojo.entity.TunnelEndpoint;
import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Authorizes only IPC business operations, never system or cross-tenant operations. */
@Component
public class TunnelDeviceAuthorization {
    private final String tenantMode;
    private final WvpVlStreamDeviceResolver devices;

    public TunnelDeviceAuthorization(@Value("${token.tenant-type:single}") String tenantMode,
                                     WvpVlStreamDeviceResolver devices) {
        this.tenantMode = StringUtils.trimToEmpty(tenantMode);
        this.devices = devices;
    }

    public DeviceInfo require(String deviceId, String singleTenantPermission) {
        if ("single".equalsIgnoreCase(tenantMode)) {
            StpUtil.checkPermission(singleTenantPermission);
            return null;
        }
        if (!"multi".equalsIgnoreCase(tenantMode)) {
            throw new ServiceException("远程管理租户模式未确认", 403);
        }
        StpUtil.checkLogin();
        return requireOwnedDevice(deviceId, LoginHelper.getLoginUser(), TenantContextHolder.getTenantId());
    }

    DeviceInfo requireOwnedDevice(String deviceId, LoginUser user, String boundTenant) {
        if (user == null || !UserType.SYS_USER.getUserType().equals(user.getUserType())
            || StringUtils.isBlank(user.getUserId()) || StringUtils.isBlank(boundTenant)
            || !boundTenant.equals(user.getTenantId())) {
            throw new ServiceException("当前会话没有有效的租户身份", 403);
        }
        DeviceInfo device = devices.resolveOwnedDevice(StringUtils.trimToEmpty(deviceId));
        if (device == null || device.getId() == null || !boundTenant.equals(device.getTenantId())) {
            throw new ServiceException("仅可远程管理本租户自有设备", 403);
        }
        return device;
    }

    static LambdaQueryWrapper<TunnelEndpoint> endpointQuery(String deviceId, DeviceInfo ownedDevice,
                                                            boolean requireCurrentBinding) {
        LambdaQueryWrapper<TunnelEndpoint> query = new LambdaQueryWrapper<TunnelEndpoint>()
            .eq(TunnelEndpoint::getDeviceId, deviceId)
            .eq(TunnelEndpoint::getIsDeleted, 0);
        if (ownedDevice != null) {
            query.eq(TunnelEndpoint::getTenantId, ownedDevice.getTenantId());
            if (requireCurrentBinding) {
                query.eq(TunnelEndpoint::getWvpDeviceRowId, ownedDevice.getId());
            }
        }
        return query.last("limit 1");
    }
}
