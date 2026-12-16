package com.ruoyi.web.controller.compat.tenant;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ruoyi.vlstream.test.vlstream.compute.ComputePlatformAuthorization;
import com.ruoyi.vlstream.test.vlstream.compute.billing.BillingPayer;
import com.ruoyi.vlstream.test.vlstream.compute.billing.ComputeBillingAccountService;
import com.ruoyi.vlstream.test.vlstream.compute.billing.ComputeBillingTrialGuard;
import com.ruoyi.vlstream.test.vlstream.compute.billing.ExternalBillingProperties;
import com.ruoyi.vlstream.test.vlstream.compute.billing.NewApiBillingClient;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import javax.servlet.FilterChain;
import javax.servlet.ServletException;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Collections;

/**
 * WorkUp-only SSO endpoint. This route terminates here, never creates a VLS session,
 * accepts no account selector and cannot grant permissions, hold or spend funds.
 */
// Validate the original SSO proof before PlatformAccessTokenExchangeFilter replaces it.
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 9)
@ConditionalOnProperty(name = "vls.workup.wallet.enabled", havingValue = "true")
@RequiredArgsConstructor
public class WorkUpWalletFilter extends OncePerRequestFilter {
    private final PlatformTenantClient platform;
    private final NewApiBillingClient billing;
    private final ExternalBillingProperties properties;
    private final ComputeBillingAccountService accounts;
    private final ObjectMapper json;

    @Override protected boolean shouldNotFilter(HttpServletRequest request) {
        return !request.getRequestURI().equals(request.getContextPath() + NewApiBillingClient.WALLET_PATH);
    }

    @Override protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                               FilterChain chain) throws IOException, ServletException {
        response.setHeader("Cache-Control", "private, no-store");
        response.setContentType("application/json;charset=UTF-8");
        if (!"POST".equals(request.getMethod()) || request.getQueryString() != null
            || request.getContentLengthLong() > 0 || request.getHeader("Transfer-Encoding") != null) {
            response.setStatus(400);
            return;
        }
        if (!properties.workUpMerchant() || !properties.hasMerchantConfiguration()) {
            response.setStatus(503);
            return;
        }
        String proof = request.getHeader("accesstoken");
        if (proof == null || proof.trim().isEmpty() || proof.length() > 8192
            || Collections.list(request.getHeaders("accesstoken")).size() != 1) {
            response.setStatus(401);
            return;
        }
        BillingPayer payer;
        try {
            PlatformGatewayHeaders gateway = platform.resolveGatewayHeaders(request);
            PlatformIdentity identity = platform.verifyToken(proof, gateway);
            if (!identity.getTenantId().equals(request.getHeader("tenantid"))
                || "guest".equalsIgnoreCase(identity.getUserId())) {
                response.setStatus(403);
                return;
            }
            // The platform is the authenticating authority for this one self read.
            // No caller-provided VLS user, tenant, payer, or merchant is accepted.
            ComputePlatformAuthorization.Context actor = new ComputePlatformAuthorization.Context();
            actor.setMode("platform");
            actor.setPlatformUserId(identity.getUserId());
            actor.setPlatformTenantId(identity.getTenantId());
            actor.setVlsUserId(identity.getUserId());
            actor.setVlsTenantId(identity.getTenantId());
            actor.setAuthorized(true);
            payer = billing.resolveSelf(actor, new NewApiBillingClient.SelfAuthorization(actor, proof,
                gateway.getRequestType(), gateway.getAppId(), gateway.getSecretKey()));
            ComputeBillingTrialGuard.requirePayerScope(properties, payer);
        } catch (RuntimeException denied) {
            response.setStatus(401);
            return;
        }
        try {
            ComputeBillingAccountService.Account result = accounts.check(payer, billing, billing.config(), true);
            json.writeValue(response.getOutputStream(), result);
        } catch (IllegalStateException failure) {
            if ("BILLING_NOT_AUTHORIZED".equals(failure.getMessage())) {
                response.setStatus(403);
                json.writeValue(response.getOutputStream(), Collections.singletonMap("error", "USER_GRANT_REQUIRED"));
            } else response.setStatus(503);
        } catch (RuntimeException failure) {
            response.setStatus(503);
        }
    }
}
