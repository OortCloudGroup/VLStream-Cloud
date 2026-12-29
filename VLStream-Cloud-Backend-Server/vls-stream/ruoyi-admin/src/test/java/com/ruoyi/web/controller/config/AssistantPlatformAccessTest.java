package com.ruoyi.web.controller.config;

import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.common.helper.TenantContextHolder;
import com.ruoyi.framework.config.properties.TokenProperties;
import com.ruoyi.vlstream.test.vlstream.pojo.entity.LlmProvider;
import com.ruoyi.vlstream.test.vlstream.service.LlmSystemProviderService;
import com.ruoyi.web.controller.compat.tenant.*;
import org.junit.jupiter.api.*;
import org.springframework.mock.web.MockHttpServletRequest;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@Tag("dev")
class AssistantPlatformAccessTest {
    private final TokenProperties config = mock(TokenProperties.class);
    private final PlatformTenantClient platform = mock(PlatformTenantClient.class);
    private final PlatformTenantSessionStore sessions = mock(PlatformTenantSessionStore.class);
    private final LlmSystemProviderService providers = mock(LlmSystemProviderService.class);
    private final AssistantPlatformAccess gate = new AssistantPlatformAccess(platform, providers, config, sessions);
    private final MockHttpServletRequest req = new MockHttpServletRequest();
    private final PlatformTenantSession bound = new PlatformTenantSession();
    private final PlatformIdentity identity = new PlatformIdentity();
    private final PlatformGatewayHeaders gateway = new PlatformGatewayHeaders();

    @BeforeEach void setup() {
        when(config.getTenantType()).thenReturn("multi");
        TenantContextHolder.setTenantId("tenant");
        req.addHeader("Authorization", "Bearer local");
        req.addHeader("X-VLS-Assistant-Platform", "proof");
        bound.setPlatformAccessToken("proof");
        bound.setTenantId("tenant");
        bound.setPlatformUserId("alice");
        bound.setGatewayHeaders(gateway);
        when(sessions.get("local")).thenReturn(bound);
        identity.setUserId("alice");
        identity.setTenantId("tenant");
        identity.setUserName("Alice");
        when(platform.verifyToken("proof",gateway)).thenReturn(identity);
        LlmProvider provider = new LlmProvider();
        provider.setPlatformUserId("alice");
        when(providers.requireGrant()).thenReturn(provider);
    }
    @AfterEach void clear() { TenantContextHolder.clear(); }
    @Test void verifiesGrantBeforeAnExistingProviderBindingIsRequired() {
        req.setRequestURI("/vlsLlmReview/oortcloud-authorization");
        req.setMethod("POST");
        assertTrue(gate.preHandle(req, null, null));
        assertEquals("alice", req.getAttribute("vls.assistant.verifiedPlatformId"));
        verify(providers, never()).requireGrant();
        req.removeHeader("X-VLS-Assistant-Platform");
        assertThrows(ServiceException.class, () -> gate.preHandle(req, null, null));
    }
    @Test void acceptsBoundUserAndTenant() {
        assertTrue(gate.preHandle(req,null,null));
        assertEquals("Alice",req.getAttribute("vls.assistant.verifiedPlatformName"));
        assertEquals("alice",req.getAttribute("vls.assistant.verifiedPlatformId"));
    }
    @Test void rejectsDifferentUserEvenInSameTenantWithAuthorizedProvider() {
        bound.setPlatformUserId("bob");
        assertThrows(ServiceException.class, () -> gate.preHandle(req,null,null));
        verify(providers,never()).requireGrant();
    }
    @Test void rejectsReplacementPlatformCredentialBeforeVerification() {
        bound.setPlatformAccessToken("replaced");
        assertThrows(ServiceException.class, () -> gate.preHandle(req,null,null));
        verifyNoInteractions(platform);
    }
    @Test void rejectsMismatchedTenant() {
        identity.setTenantId("other");
        assertThrows(ServiceException.class, () -> gate.preHandle(req,null,null));
    }
    @Test void singleTenantAllowsIndependentVerifiedPlatformAccount() {
        when(config.getTenantType()).thenReturn("single");
        when(platform.resolveGatewayHeaders(req)).thenReturn(gateway);
        assertTrue(gate.preHandle(req,null,null));
        assertEquals("alice",req.getAttribute("vls.assistant.verifiedPlatformId"));
        verifyNoInteractions(sessions);
    }
    @Test void singleTenantRejectsDifferentProviderAccount() {
        when(config.getTenantType()).thenReturn("single");
        when(platform.resolveGatewayHeaders(req)).thenReturn(gateway);
        identity.setUserId("bob");
        assertThrows(ServiceException.class, () -> gate.preHandle(req,null,null));
    }
    @Test void singleTenantRejectsLocalTokenAsPlatformProof() {
        when(config.getTenantType()).thenReturn("single");
        req.removeHeader("X-VLS-Assistant-Platform");
        req.addHeader("X-VLS-Assistant-Platform", "local");
        assertThrows(ServiceException.class, () -> gate.preHandle(req,null,null));
        verifyNoInteractions(platform,providers);
    }
    @Test void singleLocalLoginAloneCannotUseAssistant() {
        when(config.getTenantType()).thenReturn("single");
        req.removeHeader("X-VLS-Assistant-Platform");
        assertThrows(ServiceException.class, () -> gate.preHandle(req,null,null));
        verifyNoInteractions(platform,providers);
    }
}
