package io.yak.ops.dao.entity;

import java.util.Date;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import lombok.Data;

@Data
@TableName("t_yak_ops_mm_artifact")
public class MultimodalArtifactPO {

    @TableId(value = "id", type = IdType.AUTO)
    private Long id;

    private Long projectCode;

    private Long datasetId;

    private Long assetId;

    private Long versionId;

    private String type;

    private String storageKey;

    private String format;

    private String sha256;

    private Long size;

    private String processor;

    private String processorVersion;

    private String metadataJson;

    private Date createTime;
}
