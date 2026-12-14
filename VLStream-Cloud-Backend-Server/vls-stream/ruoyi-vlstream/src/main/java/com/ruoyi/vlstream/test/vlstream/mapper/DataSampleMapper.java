package com.ruoyi.vlstream.test.vlstream.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.ruoyi.vlstream.test.vlstream.pojo.entity.AnnotationImage;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;
import java.util.List;

/** Uses generated CRUD, including tenant audit fields and logical deletion. */
public interface DataSampleMapper extends BaseMapper<AnnotationImage> {
    @Select("<script>SELECT EXISTS(SELECT 1 FROM vls_synthetic_review WHERE tenant_id=#{tenant} " +
        "AND dataset_id=#{projectId} AND sha256 IN " +
        "<foreach collection='hashes' item='hash' open='(' separator=',' close=')'>#{hash}</foreach>)</script>")
    boolean hasSyntheticContent(@Param("projectId") Long projectId, @Param("tenant") String tenant,
                                @Param("hashes") List<String> hashes);

    @Update("UPDATE vls_annotation_image SET is_deleted = 0 WHERE id = #{id} " +
        "AND annotation_id = #{projectId} AND tenant_id = #{tenant}")
    int revive(@Param("id") Long id, @Param("projectId") Long projectId, @Param("tenant") String tenant);
}
