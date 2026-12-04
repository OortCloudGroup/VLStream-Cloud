/*
 * SPDX-FileCopyrightText: 2026 OortCloud (https://vls.oortcloudsmart.com/en/)
 * SPDX-License-Identifier: MIT
 *
 * VLStream 账号自助注销接口（App Store Guideline 5.1.1(v) 合规）
 * 需求单：docs/ASC-2026-12-02三条问询处理方案.md
 *
 * 放置路径（相对 vls-stream 工程根）：
 *   ruoyi-vlstream/src/main/java/com/ruoyi/vlstream/test/vlstream/controller/VlsAccountSelfDeleteController.java
 *
 * 说明：
 * - 用户自己发起，服务端仅删除「当前令牌对应的账号」，不接收任何 userId 入参，
 *   因此普通 App 账号无需管理员/客服即可完成注销，符合 Apple「without extra steps、
 *   不要求客服电话/邮件/新建账号/额外密码」的要求。
 * - ruoyi-vlstream 已依赖 ruoyi-system，可直接注入相关 Mapper，无需改任何 pom。
 * - @SaCheckLogin 仅做登录校验，不绑后台菜单权限；禁止删除超级管理员，防止误删 admin。
 * - 删除走 @TableLogic 逻辑删除（由 SysUser.delFlag 上的 @TableLogic 注解 + MyBatis-Plus
 *   全局逻辑删除配置决定落库值），并清理用户-角色/岗位关联，
 *   再注销当前 Sa-Token 会话使令牌立即失效。
 * - 返回 BladeX R 风格：{"code":200,"success":true,"msg":"注销成功"}，与本集群主流格式一致。
 * - multi 集群如需同样能力，把 @RequestMapping 挂到 apaas-vls-server 的对应工程即可，前端路径已按 authMode 切换。
 */

package com.ruoyi.vlstream.test.vlstream.controller;

import cn.dev33.satoken.annotation.SaCheckLogin;
import cn.dev33.satoken.stp.StpUtil;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.ruoyi.common.constant.UserConstants;
import com.ruoyi.common.core.domain.entity.SysUser;
import com.ruoyi.common.helper.LoginHelper;
import com.ruoyi.system.domain.SysUserPost;
import com.ruoyi.system.domain.SysUserRoleView;
import com.ruoyi.system.mapper.SysUserMapper;
import com.ruoyi.system.mapper.SysUserPostMapper;
import com.ruoyi.system.mapper.SysUserRoleViewMapper;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springblade.core.tool.api.R;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Collections;

@Slf4j
@RestController
@RequiredArgsConstructor
@RequestMapping("/system/user")
@Tag(name = "账号自助注销", description = "当前登录用户注销自己的账号（App Store 5.1.1(v)）")
public class VlsAccountSelfDeleteController {

    private final SysUserMapper userMapper;
    private final SysUserRoleViewMapper userRoleMapper;
    private final SysUserPostMapper userPostMapper;

    /**
     * 注销当前登录账号。
     * 身份只取自当前令牌，不接受任何客户端传入的用户标识，杜绝越权删除他人账号。
     */
    @SaCheckLogin
    @PostMapping("/selfDelete")
    @Operation(summary = "注销当前账号", description = "删除当前登录用户及其关联信息，无需管理员权限")
    public R<Void> selfDelete() {
        String userId = LoginHelper.getUserId();
        if (!StringUtils.hasText(userId)) {
            return R.fail("无法获取当前登录用户，请重新登录");
        }

        // 保护超级管理员，避免误删系统内置账号导致租户不可用
        if (UserConstants.ADMIN_ID.equals(userId)) {
            return R.fail("内置管理员账号不可注销");
        }

        SysUser user = userMapper.selectById(userId);
        if (user == null) {
            // 账号已不存在，幂等视为成功，让客户端清掉本地登录态
            StpUtil.logout();
            return R.success("账号已注销");
        }

        // 逻辑删除用户（@TableLogic 会把 deleteById 转成逻辑删除 UPDATE，落库值由全局配置决定）
        userMapper.deleteById(userId);
        // 清理用户与角色、岗位的关联，避免残留脏数据
        userRoleMapper.delete(new LambdaQueryWrapper<SysUserRoleView>()
            .in(SysUserRoleView::getUserId, Collections.singletonList(userId)));
        userPostMapper.delete(new LambdaQueryWrapper<SysUserPost>()
            .in(SysUserPost::getUserId, Collections.singletonList(userId)));

        // 当前令牌立即失效
        StpUtil.logout();

        log.info("账号自助注销成功, userId={}, userName={}", userId, user.getUserName());
        return R.success("账号已注销");
    }
}
