package com.ruoyi.system.service;

import com.ruoyi.common.core.domain.entity.SysUser;
import com.ruoyi.system.domain.DefaultMemberMenuRow;
import com.ruoyi.system.mapper.DefaultMemberMenuSyncMapper;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.*;

@Tag("dev")
class TenantBusinessPermissionsTest {
    @Test
    void sameTenantAccountsUseCatalogueInsteadOfRolesAndNeverGetSystemGrants() {
        DefaultMemberMenuSyncMapper catalogue = mock(DefaultMemberMenuSyncMapper.class);
        DefaultMemberRoleService boundaries = mock(DefaultMemberRoleService.class);
        when(catalogue.selectCatalogueTenant()).thenReturn("catalogue");
        when(catalogue.selectMenuCatalogue()).thenReturn(Arrays.asList(
            row(1L, "catalogue", "dataset:list", "0"),
            row(2L, "tenant-a", "model:publish", "0"),
            row(3L, "tenant-b", "event:export", "0"),
            row(4L, "catalogue", "event:delete", "1"),
            row(5L, "catalogue", "system:user:add", "0"),
            row(6L, "catalogue", "*:*:*", "0"),
            row(7L, "catalogue", "vls:firmware:upload", "0"),
            row(8L, "catalogue", "vls:compute:manage-all", "0"),
            row(9L, "catalogue", "vls:menu:device:list,vls:menu:device:edit", "0")
        ));
        when(boundaries.findSystemManagementMenuIds(anyCollection())).thenReturn(Collections.singleton(7L));
        TenantBusinessPermissions policy = new TenantBusinessPermissions(catalogue, boundaries);
        ISysRoleService roles = mock(ISysRoleService.class);
        ISysMenuService menus = mock(ISysMenuService.class);
        SysPermissionService service = new SysPermissionService(roles, menus, policy, "multi");
        SysUser first = new SysUser("1");
        first.setTenantId("tenant-a");
        SysUser second = new SysUser("22");
        second.setTenantId("tenant-a");

        assertEquals(new HashSet<>(Arrays.asList("dataset:list", "model:publish",
            "vls:menu:device:list", "vls:menu:device:edit")), service.getMenuPermission(first));
        assertEquals(service.getMenuPermission(first), service.getMenuPermission(second));
        assertEquals(Collections.emptySet(), service.getRolePermission(first));
        assertEquals(Collections.emptySet(), service.getMenuPermission(new SysUser("22")));
        verifyNoInteractions(roles, menus);
    }

    private static DefaultMemberMenuRow row(long id, String tenant, String perms, String status) {
        DefaultMemberMenuRow row = new DefaultMemberMenuRow();
        row.setMenuId(id);
        row.setTenantId(tenant);
        row.setStatus(status);
        row.setPerms(perms);
        return row;
    }
}
