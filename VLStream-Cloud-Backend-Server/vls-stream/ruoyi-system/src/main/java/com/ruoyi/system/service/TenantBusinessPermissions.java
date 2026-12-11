package com.ruoyi.system.service;

import com.ruoyi.common.core.domain.entity.SysMenu;
import com.ruoyi.system.domain.DefaultMemberMenuRow;
import com.ruoyi.system.mapper.DefaultMemberMenuSyncMapper;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;

/** The multi-tenant business catalogue is independent of legacy user-role grants. */
@Service
public class TenantBusinessPermissions {
    private final DefaultMemberMenuSyncMapper catalogue;
    private final DefaultMemberRoleService menuBoundaries;

    public TenantBusinessPermissions(DefaultMemberMenuSyncMapper catalogue, DefaultMemberRoleService menuBoundaries) {
        this.catalogue = catalogue;
        this.menuBoundaries = menuBoundaries;
    }

    public Set<String> forTenant(String tenantId) {
        if (StringUtils.isBlank(tenantId)) {
            return Collections.emptySet();
        }
        String sharedCatalogueTenant = catalogue.selectCatalogueTenant();
        List<DefaultMemberMenuRow> rows = catalogue.selectMenuCatalogue();
        List<SysMenu> menus = new ArrayList<>();
        for (DefaultMemberMenuRow row : rows) {
            menus.add(row.toMenu());
        }
        Set<Long> systemIds = menuBoundaries.findSystemManagementMenuIds(menus);
        Set<String> result = new HashSet<>();
        Set<String> systemPermissions = new HashSet<>();
        for (DefaultMemberMenuRow row : rows) {
            String owner = StringUtils.trimToEmpty(row.getTenantId());
            if (!owner.isEmpty() && !owner.equals(tenantId) && !Objects.equals(owner, sharedCatalogueTenant)) {
                continue;
            }
            for (String rawPermission : StringUtils.defaultString(row.getPerms()).split(",")) {
                String permission = rawPermission.trim();
                if (systemIds.contains(row.getMenuId())) {
                    systemPermissions.add(permission);
                } else if ("0".equals(row.getStatus()) && isBusinessPermission(permission)) {
                    result.add(permission);
                }
            }
        }
        // An operation shared with a System Management entry is not a tenant-wide grant.
        result.removeAll(systemPermissions);
        return result;
    }

    private static boolean isBusinessPermission(String permission) {
        String key = permission.toLowerCase(Locale.ROOT);
        return permission.matches("[A-Za-z0-9_-]+(?::[A-Za-z0-9_-]+)+")
            && !key.startsWith("system:")
            && !key.startsWith("monitor:")
            && !"vls:compute:manage-all".equals(key);
    }
}
