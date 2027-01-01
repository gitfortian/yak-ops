package io.yak.ops.dao.entity;

import java.util.Date;

import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import lombok.Data;

@Data
@TableName("t_yak_ops_mm_asset")
public class MultimodalAssetPO {

    @TableId(value = "id", type = IdType.AUTO)
    private Long id;

    private Long projectCode;

    private Long datasetId;

    private String name;

    private String modality;

    private String mimeType;

    private String extension;

    private String sourceType;

    @TableField(updateStrategy = FieldStrategy.IGNORED)
    private Long sourceId;

    @TableField(updateStrategy = FieldStrategy.IGNORED)
    private String sourcePath;

    private String status;

    private String sensitivity;

    private String tagsJson;

    private String owner;

    @TableField(updateStrategy = FieldStrategy.IGNORED)
    private Long currentVersionId;

    @TableField(updateStrategy = FieldStrategy.IGNORED)
    private Integer currentVersionNo;

    @TableField(updateStrategy = FieldStrategy.IGNORED)
    private String lastError;

    private Long lastSeenScanId;

    private Date createTime;

    private Date updateTime;
}
