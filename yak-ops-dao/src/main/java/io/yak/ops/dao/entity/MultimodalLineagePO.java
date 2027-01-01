package io.yak.ops.dao.entity;

import java.util.Date;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import lombok.Data;

@Data
@TableName("t_yak_ops_mm_lineage_edge")
public class MultimodalLineagePO {

    @TableId(value = "id", type = IdType.AUTO)
    private Long id;

    private Long projectCode;

    private String fromType;

    private Long fromId;

    private String toType;

    private Long toId;

    private String relation;

    private String transform;

    private String metadataJson;

    private Date createTime;
}
