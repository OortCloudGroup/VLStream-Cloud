package com.ruoyi.web.controller.compat.tenant;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ruoyi.vlstream.test.vlstream.compute.ComputePlatformAuthorization;
import com.ruoyi.vlstream.test.vlstream.compute.billing.*;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@Tag("dev")
class WorkUpWalletFilterTest {
    private final PlatformTenantClient platform = mock(PlatformTenantClient.class);
    private final NewApiBillingClient billing = mock(NewApiBillingClient.class);
    private final ExternalBillingProperties config = new ExternalBillingProperties();
    private final ObjectMapper json = new ObjectMapper();
    private final WorkUpWalletFilter filter = new WorkUpWalletFilter(platform, billing, config,
        new ComputeBillingAccountService(), json);

    private MockHttpServletRequest request() {
        config.setBaseUrl(ExternalBillingProperties.WORKUP_URL);
        config.setMerchantId("vls-compute");
        config.setApiKey("test-only");
        MockHttpServletRequest r = new MockHttpServletRequest("POST", NewApiBillingClient.WALLET_PATH);
        r.addHeader("tenantid", "tenant");
        return r;
    }

    private MockHttpServletResponse invoke(MockHttpServletRequest r) throws Exception {
        MockHttpServletResponse response = new MockHttpServletResponse();
        filter.doFilter(r, response, (req, res) -> fail("Must terminate the wallet request"));
        return response;
    }

    @Test void checksOriginalProofBeforeSessionExchangeOnlyForTheWallet() throws Exception {
        Class<org.springframework.core.annotation.Order> order = org.springframework.core.annotation.Order.class;
        assertTrue(WorkUpWalletFilter.class.getAnnotation(order).value()
            < com.ruoyi.web.filter.PlatformAccessTokenExchangeFilter.class.getAnnotation(order).value());
        MockHttpServletRequest r = request();
        r.setContextPath("/bus/apaas-vls-server");
        r.setRequestURI(r.getContextPath() + NewApiBillingClient.WALLET_PATH);
        assertEquals(401, invoke(r).getStatus());
        r.setRequestURI(r.getContextPath() + "/vlsCompute/market");
        assertTrue(filter.shouldNotFilter(r));
        verifyNoInteractions(platform, billing);
    }

    @Test void deniesSelectorsMissingProofAndTenantMismatch() throws Exception {
        MockHttpServletRequest r = request();
        assertEquals(401, invoke(r).getStatus());
        r.setQueryString("userId=99");
        assertEquals(400, invoke(r).getStatus());
        r.setQueryString(null);
        r.addHeader("accesstoken", "proof");
        PlatformIdentity other = new PlatformIdentity();
        other.setTenantId("another");
        when(platform.verifyToken(eq("proof"), any())).thenReturn(other);
        assertEquals(403, invoke(r).getStatus());
        verifyNoInteractions(billing);
    }

    @Test void readsOnlyVerifiedPayerAndNeverCreatesGrants() throws Exception {
        MockHttpServletRequest r = request();
        r.addHeader("accesstoken", "proof");
        PlatformGatewayHeaders gateway = new PlatformGatewayHeaders("app","test","fixture");
        when(platform.resolveGatewayHeaders(r)).thenReturn(gateway);
        PlatformIdentity identity = new PlatformIdentity();
        identity.setUserId("subject"); identity.setTenantId("tenant");
        when(platform.verifyToken("proof",gateway)).thenReturn(identity);
        when(billing.resolveSelf(any(),any())).thenAnswer(call -> BillingPayer.fromVerifiedSelf(
            (ComputePlatformAuthorization.Context)call.getArgument(0), json.createObjectNode().put("id",13)));
        when(billing.config()).thenReturn(json.readTree("{\"quota_unit\":\"q\",\"settlement_currency\":\"CNY\",\"conversion_version\":\"v1\",\"quota_per_currency_unit\":{\"numerator\":\"100\",\"denominator\":\"1\"}}"));
        when(billing.balance("13")).thenReturn(new ExternalBillingGateway.Result(ExternalBillingGateway.Status.NOT_AUTHORIZED,"USER_GRANT_REQUIRED",null))
            .thenReturn(new ExternalBillingGateway.Result(ExternalBillingGateway.Status.SUCCEEDED,"",
                json.readTree("{\"user_id\":\"13\",\"balance_quota\":\"20\",\"held_quota\":\"3\",\"available_quota\":\"17\",\"balance_version\":1}")));
        assertEquals(403, invoke(r).getStatus());
        MockHttpServletResponse response = invoke(r);
        assertEquals(200, response.getStatus());
        assertEquals("17", json.readTree(response.getContentAsString()).path("availableQuota").asText());
        assertTrue(response.getHeader("Cache-Control").contains("no-store"));
        verify(billing,never()).acceptBillingPermissions(any(),any(),any());
    }
}
