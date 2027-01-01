package io.yak.ops.dao.entity;

import java.util.Date;

import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import lombok.Data;

@Data
@TableName("t_yak_ops_mm_asset_version")
public class MultimodalAssetVersionPO {

    @TableId(value = "id", type = IdType.AUTO)
    private Long id;

    private Long projectCode;

    private Long datasetId;

    private Long assetId;

    private Integer versionNo;

    private String sha256;

    private Long size;

    private String storageKey;

    @TableField(updateStrategy = FieldStrategy.IGNORED)
    private String sourceEtag;

    @TableField(updateStrategy = FieldStrategy.IGNORED)
    private Date sourceMtime;

    private String status;

    @TableField(updateStrategy = FieldStrategy.IGNORED)
    private String error;

    private String metadataJson;

    private Date createTime;

    private Date updateTime;
}
