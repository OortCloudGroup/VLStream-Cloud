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
    @Test void onlyDefinitionNamesCodesAndVersionsAreShownFromThePersonalCatalog() {
        ComputePlatformAuthorizationService identities=mock(ComputePlatformAuthorizationService.class);
        ModelHubProperties config=new ModelHubProperties();
        JSONObject row=new JSONObject().set("name","温度").set("code","sensor").set("version","v1")
            .set("script","hidden implementation").set("accessToken","hidden proof");
        when(identities.catalogDefinitions(true,config)).thenReturn(new JSONObject().set("count",1)
            .set("list",new JSONArray().put(row)));
        String answer=new AssistantPlatformDefinitions(identities,config).list(true);
        assertTrue(answer.contains("温度"));
        assertTrue(answer.contains("sensor"));
        assertTrue(answer.contains("v1"));
        assertFalse(answer.contains("hidden"));
    }
}
