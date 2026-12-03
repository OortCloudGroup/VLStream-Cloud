package com.ruoyi.web.controller.compat.tenant;

import cn.hutool.json.JSONArray;
import cn.hutool.json.JSONObject;
import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.vlstream.test.vlstream.config.ModelHubProperties;
import com.ruoyi.vlstream.test.vlstream.service.AssistantOperationalDirectory;
import lombok.RequiredArgsConstructor;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Service;

/** Project the signed-in user's catalog list. No deployment application credential or definition body is returned. */
@Service
@RequiredArgsConstructor
public class AssistantPlatformDefinitions implements AssistantOperationalDirectory.PlatformDefinitions {
    private final ComputePlatformAuthorizationService identities;
    private final ModelHubProperties deployment;

    @Override
    public String list(boolean parsers) {
        JSONObject page=identities.catalogDefinitions(parsers,deployment);
        Long total=page.getLong("count");
        JSONArray rows=page.getJSONArray("list");
        if (total==null || total<0 || rows==null && total!=0) throw new ServiceException("平台能力目录未返回有效列表。",503);
        StringBuilder result=new StringBuilder("当前平台账号可见").append(parsers ? "协议解析器" : "物模型")
            .append("共 ").append(total).append(" 项。");
        if (rows==null) return result.toString();
        for (int i=0;i<Math.min(20,rows.size());i++) {
            JSONObject row=rows.getJSONObject(i);
            if (row==null) throw new ServiceException("平台能力目录记录格式无效。",503);
            result.append("\n").append(display(row.getStr("name"))).append("　").append(display(row.getStr("code")));
            if (StringUtils.isNotBlank(row.getStr("version"))) result.append("　").append(display(row.getStr("version")));
        }
        return result.toString();
    }

    private static String display(String text) {
        return StringUtils.abbreviate(StringUtils.defaultIfBlank(StringUtils.normalizeSpace(text),"未提供"),160);
    }
}
