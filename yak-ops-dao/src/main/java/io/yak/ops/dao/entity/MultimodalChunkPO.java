package io.yak.ops.dao.entity;

import java.util.Date;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import lombok.Data;

@Data
@TableName("t_yak_ops_mm_chunk")
public class MultimodalChunkPO {

    @TableId(value = "id", type = IdType.AUTO)
    private Long id;

    private Long projectCode;

    private Long datasetId;

    private Long assetId;

    private Long versionId;

    private Long artifactId;

    private Integer chunkNo;

    private String modality;

    private String textHash;

    private Integer charCount;

    private String locatorJson;

    private String metadataJson;

    private String indexState;

    private Date createTime;
}
