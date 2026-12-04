package com.ruoyi.web.controller.compat.tenant;

import cn.hutool.json.JSONArray;
import cn.hutool.json.JSONObject;
import com.ruoyi.vlstream.test.vlstream.config.ModelHubProperties;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@Tag("dev")
class AssistantPlatformDefinitionsTest {
    @Test void tenantDisplayUsesOnlyTheRequestedTenantFromThePlatformDirectory() {
        com.ruoyi.framework.config.properties.TokenProperties tokens = new com.ruoyi.framework.config.properties.TokenProperties();
        PlatformTenantClient platform = mock(PlatformTenantClient.class);
        AssistantPlatformDefinitions directory = new AssistantPlatformDefinitions(null, null, platform, tokens);
        assertEquals("本地单租户", directory.tenantLabel("local"));
        tokens.setTenantType("multi");
        org.springframework.mock.web.MockHttpServletRequest request = new org.springframework.mock.web.MockHttpServletRequest();
        request.addHeader("X-VLS-Assistant-Platform", "test-proof");
        org.springframework.web.context.request.RequestContextHolder.setRequestAttributes(
            new org.springframework.web.context.request.ServletRequestAttributes(request));
        try {
            PlatformTenant first = new PlatformTenant(), second = new PlatformTenant();
            first.setTenantId("other"); first.setTenantName("其他园区");
            second.setTenantId("current"); second.setTenantName("当前园区");
            when(platform.getUserTenants(eq("test-proof"), any())).thenReturn(java.util.Arrays.asList(first, second));
            assertEquals("当前园区", directory.tenantLabel("current"));
            assertEquals("当前租户（未取得名称）", directory.tenantLabel("missing"));
        } finally { org.springframework.web.context.request.RequestContextHolder.resetRequestAttributes(); }
    }

    @Test void onlyDefinitionNamesCodesAndVersionsAreShownFromThePersonalCatalog() {
        ComputePlatformAuthorizationService identities=mock(ComputePlatformAuthorizationService.class);
        ModelHubProperties config=new ModelHubProperties();
        JSONObject row=new JSONObject().set("name","温度").set("code","sensor").set("version","v1")
            .set("script","hidden implementation").set("accessToken","hidden proof");
        when(identities.catalogDefinitions(true,config)).thenReturn(new JSONObject().set("count",1)
            .set("list",new JSONArray().put(row)));
        String answer=new AssistantPlatformDefinitions(identities,config,null,null).list(true);
        assertTrue(answer.contains("温度"));
        assertTrue(answer.contains("sensor"));
        assertTrue(answer.contains("v1"));
        assertFalse(answer.contains("hidden"));
    }
}
