/*
 * SPDX-FileCopyrightText: 2021 RuoYi-Flowable-Plus
 * SPDX-FileCopyrightText: 2026 OortCloud (https://vls.oortcloudsmart.com/en/)
 * SPDX-License-Identifier: MIT
 * Created by: RuoYi-Flowable-Plus
 * Updated by: ChaoQun Lei
 */

package com.ruoyi.system.service;

import com.ruoyi.common.core.domain.entity.SysUser;
import com.ruoyi.common.core.domain.model.LivePermissionProvider;
import com.ruoyi.common.core.domain.model.LoginUser;
import com.ruoyi.common.helper.LoginHelper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.util.Collections;
import java.util.HashSet;
import java.util.Set;

/**
 * user Process
 *
 * @author ruoyi
 */
@Service
public class SysPermissionService implements LivePermissionProvider {

    private final ISysRoleService roleService;
    private final ISysMenuService menuService;
    private final TenantBusinessPermissions tenantBusinessPermissions;
    private final boolean multiTenant;

    public SysPermissionService(ISysRoleService roleService, ISysMenuService menuService) {
        this(roleService, menuService, null, "single");
    }

    @Autowired
    public SysPermissionService(ISysRoleService roleService, ISysMenuService menuService,
                                TenantBusinessPermissions tenantBusinessPermissions,
                                @Value("${token.tenant-type:${token.tenantType:single}}") String tenantMode) {
        this.roleService = roleService;
        this.menuService = menuService;
        this.tenantBusinessPermissions = tenantBusinessPermissions;
        this.multiTenant = "multi".equalsIgnoreCase(tenantMode == null ? "" : tenantMode.trim());
    }

    @Override
    public Set<String> getMenuPermissions(String userId) {
        if (multiTenant) {
            LoginUser session = LoginHelper.getLoginUser();
            if (session == null || userId == null || !userId.equals(session.getUserId())) {
                return Collections.emptySet();
            }
            return tenantBusinessPermissions.forTenant(session.getTenantId());
        }
        return getMenuPermission(new SysUser(userId));
    }

    @Override
    public Set<String> getRolePermissions(String userId) {
        return getRolePermission(new SysUser(userId));
    }

    /**
     * Get roledata
     *
     * @param user userinfo
     * @return role info
     */
    public Set<String> getRolePermission(SysUser user) {
        if (multiTenant) return Collections.emptySet();
        Set<String> roles = new HashSet<>();
        // administrator all
        if (user.isAdmin()) {
            roles.add("admin");
        } else {
            roles.addAll(roleService.selectRolePermissionByUserId(user.getUserId()));
        }
        return roles;
    }

    /**
     * Get menudata
     *
     * @param user userinfo
     * @return menu info
     */
    public Set<String> getMenuPermission(SysUser user) {
        if (multiTenant) return tenantBusinessPermissions.forTenant(user.getTenantId());
        Set<String> perms = new HashSet<>();
        // administrator all
        if (user.isAdmin() || getRolePermission(user).contains("admin")) {
            perms.add("*:*:*");
        } else {
            perms.addAll(getExplicitMenuPermission(user));
        }
        return perms;
    }

    /** Reads actual enabled menu assignments, including for administrators, without expanding wildcards. */
    public Set<String> getExplicitMenuPermission(SysUser user) {
        return new HashSet<>(menuService.selectMenuPermsByUserId(user.getUserId()));
    }
}
