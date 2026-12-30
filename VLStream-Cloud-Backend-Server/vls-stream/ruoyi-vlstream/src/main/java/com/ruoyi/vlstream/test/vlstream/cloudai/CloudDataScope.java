package com.ruoyi.vlstream.test.vlstream.cloudai;

import com.ruoyi.common.exception.ServiceException;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * Console data belongs to the tenant in multi mode. Scope comes from the server only.
 * The actor that issued a WVP grant remains its owner in both modes.
 */
public final class CloudDataScope {
    public final String tenant;
    public final String actor;
    public final String scope;
    public final boolean shared;

    private CloudDataScope(String scope) {
        tenant = CloudAiService.tenant();
        actor = CloudAiService.actor();
        if (scope == null || !scope.matches("[A-Za-z0-9_-]{1,64}:(single|multi)"))
            throw new ServiceException("云端检测执行环境标识无效", 403);
        this.scope = scope;
        shared = scope.endsWith(":multi");
    }

    public static CloudDataScope current(String executionScope) {
        return new CloudDataScope(executionScope);
    }

    public String where() {
        return where("");
    }

    public String where(String alias) {
        return alias + "tenant_id=?" + (shared ? "" : " AND " + alias + "actor_id=?") + " AND " + alias + "scope=?";
    }

    public Object[] args(Object... after) {
        return between(new Object[0], after);
    }

    public Object[] forId(String id, Object... after) {
        return between(new Object[]{id}, after);
    }

    public Object[] between(Object[] before, Object... after) {
        List<Object> args = new ArrayList<>(Arrays.asList(before));
        args.add(tenant);
        if (!shared) args.add(actor);
        args.add(scope);
        Collections.addAll(args, after);
        return args.toArray();
    }

    // Old records keep their real creators. Serialize writes across all editors in the same scope.
    static String lockKey(String scope, String actor) {
        return scope.endsWith(":multi") ? "@tenant" : actor;
    }
}
