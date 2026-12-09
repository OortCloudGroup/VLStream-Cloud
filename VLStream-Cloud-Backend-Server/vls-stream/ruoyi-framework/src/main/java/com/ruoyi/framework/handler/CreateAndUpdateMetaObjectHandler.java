/*
 * SPDX-FileCopyrightText: 2021 RuoYi-Flowable-Plus
 * SPDX-FileCopyrightText: 2026 OortCloud (https://vls.oortcloudsmart.com/en/)
 * SPDX-License-Identifier: MIT
 * Created by: RuoYi-Flowable-Plus
 * Updated by: ChaoQun Lei
 */

package com.ruoyi.framework.handler;

import cn.hutool.core.util.ObjectUtil;
import cn.hutool.http.HttpStatus;
import com.baomidou.mybatisplus.core.handlers.MetaObjectHandler;
import com.ruoyi.common.core.domain.model.LoginUser;
import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.common.helper.LoginHelper;
import com.ruoyi.common.helper.TenantContextHolder;
import com.ruoyi.common.enums.TenantType;
import com.ruoyi.common.utils.StringUtils;
import com.ruoyi.framework.config.properties.TokenProperties;
import lombok.extern.slf4j.Slf4j;
import org.apache.ibatis.reflection.MetaObject;

import java.util.Date;

/**
 * MP Process
 *
 * @author Lion Li
 * @date 2021/4/25
 */
@Slf4j
public class CreateAndUpdateMetaObjectHandler implements MetaObjectHandler {

    private final TokenProperties tokenProperties;

    /**
     * fieldfill , after .
     */
    public CreateAndUpdateMetaObjectHandler(TokenProperties tokenProperties) {
        this.tokenProperties = tokenProperties;
    }

    @Override
    public void insertFill(MetaObject metaObject) {
        try {
            fillTenant(metaObject);
            Date current = new Date();
            LoginUser loginUser = getLoginUser();
            fillAuditField(metaObject, "createTime", current);
            fillAuditField(metaObject, "updateTime", current);
            fillAuditField(metaObject, "createBy", auditUsername(loginUser));
            fillAuditField(metaObject, "updateBy", auditUsername(loginUser));
            fillAuditField(metaObject, "createUser", auditUserId(loginUser));
            fillAuditField(metaObject, "updateUser", auditUserId(loginUser));
            fillAuditField(metaObject, "createDept", auditDeptId(loginUser));
        } catch (Exception e) {
            throw new ServiceException("自动注入异常 => " + e.getMessage(), HttpStatus.HTTP_UNAUTHORIZED);
        }
    }

    @Override
    public void updateFill(MetaObject metaObject) {
        try {
            fillTenant(metaObject);
            LoginUser loginUser = getLoginUser();
            fillAuditField(metaObject, "updateTime", new Date());
            fillAuditField(metaObject, "updateBy", auditUsername(loginUser));
            fillAuditField(metaObject, "updateUser", auditUserId(loginUser));
        } catch (Exception e) {
            throw new ServiceException("自动注入异常 => " + e.getMessage(), HttpStatus.HTTP_UNAUTHORIZED);
        }
    }

    /**
     * value , value 、 null / empty value and can .
     */
    private void fillTenant(MetaObject metaObject) {
        if (ObjectUtil.isNotNull(metaObject) && metaObject.hasSetter("tenantId")) {
            String tenantId = resolveTenantId();
            if (StringUtils.isBlank(tenantId)) {
                throw new ServiceException("多租户模式下缺少可信租户上下文");
            }
            metaObject.setValue("tenantId", tenantId);
        }
    }

    private String resolveTenantId() {
        String contextTenantId = TenantContextHolder.getTenantId();
        if (StringUtils.isNotBlank(contextTenantId)) {
            return contextTenantId;
        }
        LoginUser loginUser = getLoginUser();
        if (loginUser != null && StringUtils.isNotBlank(loginUser.getTenantId())) {
            return loginUser.getTenantId();
        }
        if (!TenantType.MULTI_TENANT.getType().equalsIgnoreCase(tokenProperties.getTenantType())) {
            return tokenProperties.getSingleTenantId();
        }
        return null;
    }

    /**
     * Overwrite a supported audit property while leaving entities without that property untouched.
     */
    private void fillAuditField(MetaObject metaObject, String fieldName, Object value) {
        if (ObjectUtil.isNotNull(metaObject) && metaObject.hasSetter(fieldName) && ObjectUtil.isNotNull(value)) {
            metaObject.setValue(fieldName, value);
        }
    }

    /**
     * Resolve the current authenticated user without failing background persistence operations.
     */
    private LoginUser getLoginUser() {
        try {
            return LoginHelper.getLoginUser();
        } catch (Exception e) {
            // Scheduled jobs, automatic work orders and anonymous device reports persist without a login by design.
            log.debug("自动注入 => 用户未登录，审计字段留空");
            return null;
        }
    }

    /**
     * Return the account name used by RuoYi createBy/updateBy columns.
     */
    private String auditUsername(LoginUser loginUser) {
        return ObjectUtil.isNotNull(loginUser) && StringUtils.isNotBlank(loginUser.getUsername())
            ? loginUser.getUsername() : null;
    }

    /**
     * Return the user identifier used by SpringBlade createUser/updateUser columns.
     */
    private String auditUserId(LoginUser loginUser) {
        return ObjectUtil.isNotNull(loginUser) && StringUtils.isNotBlank(loginUser.getUserId())
            ? loginUser.getUserId() : null;
    }

    /**
     * Return the department identifier used by SpringBlade createDept columns.
     */
    private String auditDeptId(LoginUser loginUser) {
        return ObjectUtil.isNotNull(loginUser) && StringUtils.isNotBlank(loginUser.getDeptId())
            ? loginUser.getDeptId() : null;
    }

}
