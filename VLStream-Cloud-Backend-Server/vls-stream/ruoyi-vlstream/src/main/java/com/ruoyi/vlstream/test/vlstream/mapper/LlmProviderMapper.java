/* SPDX-License-Identifier: MIT */
package com.ruoyi.vlstream.test.vlstream.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.ruoyi.vlstream.test.vlstream.pojo.entity.LlmProvider;

public interface LlmProviderMapper extends BaseMapper<LlmProvider> {
    @org.apache.ibatis.annotations.Select("SELECT (SELECT COUNT(*) FROM vls_llm_review_scope WHERE tenant_id=#{tenant} AND provider_id=#{id})"
        + " + (SELECT COUNT(*) FROM vls_llm_review_device_algorithm WHERE tenant_id=#{tenant} AND provider_id=#{id})")
    long countScopeReferences(@org.apache.ibatis.annotations.Param("tenant") String tenant,
                              @org.apache.ibatis.annotations.Param("id") Long id);
}
