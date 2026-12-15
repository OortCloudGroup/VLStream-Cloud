package com.ruoyi.system.service;

import com.ruoyi.common.core.domain.entity.SysRole;
import com.ruoyi.common.core.domain.entity.SysUser;
import com.ruoyi.common.core.domain.model.LoginUser;
import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.system.mapper.*;
import com.ruoyi.system.service.impl.SysUserServiceImpl;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@Tag("dev")
class UserRoleAssignmentBoundaryTest {
    private final SysUserMapper users = mock(SysUserMapper.class);
    private final SysRoleMapper roles = mock(SysRoleMapper.class);
    private final SysUserRoleViewMapper bindings = mock(SysUserRoleViewMapper.class);
    private final LoginUser actor = new LoginUser();
    private boolean canEdit = true;
    private final SysUserServiceImpl service = spy(new SysUserServiceImpl(users, mock(SysDeptMapper.class),
        roles, mock(SysPostMapper.class), bindings, mock(SysUserPostMapper.class), mock(DefaultMemberRoleService.class)) {
        @Override protected LoginUser currentActor() { return actor; }
        @Override protected void checkRoleAssignmentPermission() {
            if (!canEdit) throw new ServiceException("no edit permission");
        }
    });

    private SysRole setup() {
        actor.setUserId("9"); actor.setTenantId("a");
        SysUser target = new SysUser("20"); target.setTenantId("a");
        when(users.selectById("20")).thenReturn(target);
        doNothing().when(service).checkUserDataScope("20");
        SysRole role = new SysRole("30"); role.setTenantId("a"); role.setStatus("0"); role.setRoleKey("reader");
        when(roles.selectById("30")).thenReturn(role);
        return role;
    }

    private SysRole adminRole() {
        setup();
        SysRole role = new SysRole("1");
        role.setTenantId("a");
        role.setStatus("0");
        role.setRoleKey("admin");
        when(roles.selectById("1")).thenReturn(role);
        return role;
    }

    @Test void adminCanGrantAdminWithinTenant() {
        adminRole();
        actor.setUserId("1");
        service.insertUserAuth("20", new String[]{"1"});
        verify(bindings).insertBatch(argThat(rows -> rows.size() == 1 && rows.stream().allMatch(row ->
            "1".equals(row.getRoleId()) && "20".equals(row.getUserId()) && "a".equals(row.getTenantId()))));
    }

    @Test void adminStillCannotGrantDisabledOrForeignAdminOrModifyRoot() {
        SysRole role = adminRole();
        actor.setUserId("1");
        role.setStatus("1");
        assertThrows(ServiceException.class, () -> service.insertUserAuth("20", new String[]{"1"}));
        role.setStatus("0");
        role.setTenantId("b");
        assertThrows(ServiceException.class, () -> service.insertUserAuth("20", new String[]{"1"}));
        assertThrows(ServiceException.class, () -> service.insertUserAuth("1", new String[0]));
        verifyNoInteractions(bindings);
    }

    @Test void editorCanGrantAdminToSelfAndOthersAndRevokeIt() {
        adminRole();
        service.insertUserAuth("20", new String[]{"1"});
        actor.setUserId("20");
        service.insertUserAuth("20", new String[]{"1", "30"});
        service.insertUserAuth("20", new String[0]);
        verify(bindings, times(3)).delete(any());
        verify(bindings, times(2)).insertBatch(anyCollection());
        verify(roles, never()).selectAssignedMenuIds(anyString());
    }

    @Test void missingEditPermissionBlocksGrantRevokeAndExplicitRolesAtCreation() {
        adminRole();
        canEdit = false;
        assertThrows(ServiceException.class, () -> service.insertUserAuth("20", new String[]{"1"}));
        assertThrows(ServiceException.class, () -> service.insertUserAuth("20", new String[0]));
        SysUser user = new SysUser();
        user.setRoleIds(new String[]{"1"});
        assertThrows(ServiceException.class, () -> service.insertUser(user));
        verifyNoInteractions(bindings);
    }

    @Test void editorCanGrantTenantAdminWithoutMatchingMenus() {
        SysRole role = setup();
        role.setRoleKey("tenant_admin");
        service.insertUserAuth("20", new String[]{"30"});
        verify(bindings).insertBatch(anyCollection());
        verify(roles, never()).selectRoleMenuIds(anyString());
    }

    @Test void sameTenantSubsetCanBeAssigned() {
        setup(); service.insertUserAuth("20", new String[]{"30"});
        verify(bindings).delete(any());
        verify(bindings).insertBatch(argThat(rows -> rows.size()==1 && "a".equals(rows.iterator().next().getTenantId())));
    }

    @Test void crossTenantRoleCannotEraseCurrentAssignments() {
        setup().setTenantId("b");
        assertThrows(ServiceException.class, () -> service.insertUserAuth("20", new String[]{"30"}));
        verifyNoInteractions(bindings);
    }

    @Test void duplicateAndMissingRolesCannotEraseCurrentAssignments() {
        setup();
        assertThrows(ServiceException.class, () -> service.insertUserAuth("20", new String[]{"30", "30"}));
        assertThrows(ServiceException.class, () -> service.insertUserAuth("20", new String[]{"99"}));
        verifyNoInteractions(bindings);
    }

    @Test void disabledRoleAndSuperuserCannotBeModified() {
        setup().setStatus("1");
        assertThrows(ServiceException.class, () -> service.insertUserAuth("20", new String[]{"30"}));
        assertThrows(ServiceException.class, () -> service.insertUserAuth("1", new String[0]));
        verifyNoInteractions(bindings);
    }
}
