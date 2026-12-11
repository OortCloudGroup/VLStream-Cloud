package com.ruoyi.vlstream.test.vlstream.service;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.ruoyi.common.core.domain.model.LoginUser;
import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.vlstream.test.vlstream.pojo.entity.DeviceInfo;
import com.ruoyi.vlstream.test.vlstream.pojo.entity.TunnelEndpoint;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.Collections;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@Tag("dev")
class TunnelDeviceAuthorizationTest {
    private final WvpVlStreamDeviceResolver resolver = mock(WvpVlStreamDeviceResolver.class);
    private final TunnelDeviceAuthorization policy = new TunnelDeviceAuthorization("multi", resolver);

    @Test
    void sameTenantMembersWithDifferentLegacyPermissionsCanManageOwnedDevice() {
        DeviceInfo owned = device("tenant-a");
        when(resolver.resolveOwnedDevice("CAM-1")).thenReturn(owned);
        LoginUser member = user("7", "tenant-a");
        LoginUser legacyAdmin = user("8", "tenant-a");
        legacyAdmin.setMenuPermission(Collections.singleton("*:*:*"));
        assertSame(owned, policy.requireOwnedDevice("CAM-1", member, "tenant-a"));
        assertSame(owned, policy.requireOwnedDevice("CAM-1", legacyAdmin, "tenant-a"));
    }

    @Test
    void anotherOwnersDeviceCannotBeManagedEvenWithLegacyWildcard() {
        when(resolver.resolveOwnedDevice("CAM-1")).thenReturn(device("tenant-b"));
        LoginUser member = user("7", "tenant-a");
        member.setMenuPermission(Collections.singleton("*:*:*"));
        assertThrows(ServiceException.class, () -> policy.requireOwnedDevice("CAM-1", member, "tenant-a"));
    }

    @Test
    void missingOrMismatchedTenantAndNonConsoleUserFailBeforeLookup() {
        LoginUser member = user("7", "tenant-a");
        assertThrows(ServiceException.class, () -> policy.requireOwnedDevice("CAM-1", null, "tenant-a"));
        assertThrows(ServiceException.class, () -> policy.requireOwnedDevice("CAM-1", member, null));
        assertThrows(ServiceException.class, () -> policy.requireOwnedDevice("CAM-1", member, "tenant-b"));
        member.setUserType("app_user");
        assertThrows(ServiceException.class, () -> policy.requireOwnedDevice("CAM-1", member, "tenant-a"));
        verifyNoInteractions(resolver);
    }

    @Test
    void endpointQueriesScopeByOwnerAndCurrentWvpBindingWithoutChangingSingleTenantQuery() {
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), "test"), TunnelEndpoint.class);
        DeviceInfo owned = device("tenant-a");
        String statusSql = TunnelDeviceAuthorization.endpointQuery("CAM-1", owned, true).getSqlSegment();
        assertTrue(statusSql.contains("tenant_id"));
        assertTrue(statusSql.contains("wvp_device_row_id"));
        String enrollSql = TunnelDeviceAuthorization.endpointQuery("CAM-1", owned, false).getSqlSegment();
        assertTrue(enrollSql.contains("tenant_id"));
        assertFalse(enrollSql.contains("wvp_device_row_id"));
        assertFalse(TunnelDeviceAuthorization.endpointQuery("CAM-1", null, true).getSqlSegment().contains("tenant_id"));
    }

    private static LoginUser user(String id, String tenant) {
        LoginUser user = new LoginUser();
        user.setUserId(id);
        user.setTenantId(tenant);
        user.setUserType("sys_user");
        user.setMenuPermission(Collections.emptySet());
        return user;
    }

    private static DeviceInfo device(String tenant) {
        DeviceInfo device = new DeviceInfo();
        device.setId(11L);
        device.setDeviceId("CAM-1");
        device.setTenantId(tenant);
        return device;
    }
}
