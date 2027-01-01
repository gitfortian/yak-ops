package io.yak.ops.dao.entity;

import java.util.Date;

import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import lombok.Data;

@Data
@TableName("t_yak_ops_mm_dataset")
public class MultimodalDatasetPO {

    @TableId(value = "id", type = IdType.AUTO)
    private Long id;

    private Long projectCode;

    private String name;

    @TableField(updateStrategy = FieldStrategy.IGNORED)
    private String description;

    private String visibility;

    private String owner;

    @TableField(updateStrategy = FieldStrategy.IGNORED)
    private Long embeddingProviderId;

    @TableField(updateStrategy = FieldStrategy.IGNORED)
    private Long asrProviderId;

    private Long indexDataSourceId;

    private String configJson;

    private Integer indexGeneration;

    @TableField(updateStrategy = FieldStrategy.IGNORED)
    private String indexTable;

    @TableField(updateStrategy = FieldStrategy.IGNORED)
    private String pendingIndexTable;

    @TableField(updateStrategy = FieldStrategy.IGNORED)
    private Integer pendingIndexGeneration;

    private String status;

    private Date createTime;

    private Date updateTime;
}
