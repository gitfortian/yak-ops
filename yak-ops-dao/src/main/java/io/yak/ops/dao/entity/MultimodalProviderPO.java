package io.yak.ops.dao.entity;

import java.util.Date;

import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import lombok.Data;

@Data
@TableName("t_yak_ops_mm_provider")
public class MultimodalProviderPO {

    @TableId(value = "id", type = IdType.AUTO)
    private Long id;

    private Long projectCode;

    private String name;

    private String type;

    private String protocol;

    private String baseUrl;

    private String model;

    private String apiKey;

    @TableField(updateStrategy = FieldStrategy.IGNORED)
    private Integer dimensions;

    @TableField(updateStrategy = FieldStrategy.IGNORED)
    private String description;

    private String owner;

    private Date createTime;

    private Date updateTime;
}
