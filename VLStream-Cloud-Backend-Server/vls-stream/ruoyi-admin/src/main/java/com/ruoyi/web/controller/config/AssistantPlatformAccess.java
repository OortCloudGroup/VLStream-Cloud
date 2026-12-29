package com.ruoyi.web.controller.config;

import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.common.interceptor.TokenHeaderResolver;
import com.ruoyi.framework.config.properties.TokenProperties;
import com.ruoyi.web.controller.compat.tenant.PlatformGatewayHeaders;
import com.ruoyi.web.controller.compat.tenant.PlatformIdentity;
import com.ruoyi.web.controller.compat.tenant.PlatformTenantClient;
import com.ruoyi.web.controller.compat.tenant.PlatformTenantSession;
import com.ruoyi.web.controller.compat.tenant.PlatformTenantSessionStore;
import com.ruoyi.vlstream.test.vlstream.cloudai.CloudAiService;
import com.ruoyi.vlstream.test.vlstream.service.LlmSystemProviderService;
import lombok.RequiredArgsConstructor;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;

@Component
@RequiredArgsConstructor
public class AssistantPlatformAccess implements HandlerInterceptor {
    private final PlatformTenantClient platform;
    private final LlmSystemProviderService providers;
    private final TokenProperties config;
    private final PlatformTenantSessionStore sessions;

    @Override
    public boolean preHandle(HttpServletRequest req, HttpServletResponse res, Object handler) {
        boolean granting = req.getRequestURI().endsWith("/vlsLlmReview/oortcloud-authorization");
        if (granting && !"POST".equals(req.getMethod())) return true;
        String proof = req.getHeader("X-VLS-Assistant-Platform");
        String localToken = TokenHeaderResolver.resolve(req);
        if (StringUtils.isBlank(proof) || proof.length() > 8192 || localToken == null || proof.equals(localToken)) {
            throw denied();
        }
        PlatformTenantSession bound = null;
        boolean multi = "multi".equalsIgnoreCase(config.getTenantType());
        if (multi) {
            bound = sessions.get(localToken);
            if (bound == null || !proof.equals(bound.getPlatformAccessToken())
                || !CloudAiService.tenant().equals(bound.getTenantId()) || bound.getGatewayHeaders() == null) {
                throw denied();
            }
        } else if (!"single".equalsIgnoreCase(config.getTenantType())) {
            throw denied();
        }
        PlatformIdentity identity;
        try {
            PlatformGatewayHeaders headers = multi ? bound.getGatewayHeaders() : platform.resolveGatewayHeaders(req);
            identity = platform.verifyToken(proof, headers);
        } catch (RuntimeException invalid) {
            throw denied();
        }
        if (identity == null || StringUtils.isBlank(identity.getUserId())
            || (multi && (!identity.getUserId().equals(bound.getPlatformUserId())
                || !bound.getTenantId().equals(identity.getTenantId())))) {
            throw denied();
        }
        if (!granting && !identity.getUserId().equals(providers.requireGrant().getPlatformUserId())) {
            throw new ServiceException("当前平台账号与本租户的大模型授权不匹配，请检查 OortCloud 授权。", 403);
        }
        req.setAttribute("vls.assistant.verifiedPlatformId", identity.getUserId());
        if (multi) {
            req.setAttribute("vls.assistant.verifiedPlatformName", identity.getUserName());
        }
        return true;
    }

    private ServiceException denied() {
        return new ServiceException("请先登录 OortCloud 并授权大模型，再使用 VLS 助手。", 403);
    }
}
