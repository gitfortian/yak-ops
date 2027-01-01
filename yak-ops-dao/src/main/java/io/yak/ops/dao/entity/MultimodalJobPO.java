package io.yak.ops.dao.entity;

import java.util.Date;

import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import lombok.Data;

@Data
@TableName("t_yak_ops_mm_job")
public class MultimodalJobPO {

    @TableId(value = "id", type = IdType.AUTO)
    private Long id;

    private Long projectCode;

    private Long datasetId;

    private Long runId;

    private Long assetId;

    private Long versionId;

    private String jobType;

    private String status;

    private Integer attempts;

    private Integer maxAttempts;

    @TableField(updateStrategy = FieldStrategy.IGNORED)
    private String leaseOwner;

    @TableField(updateStrategy = FieldStrategy.IGNORED)
    private Date leaseExpiresAt;

    private String payloadJson;

    @TableField(updateStrategy = FieldStrategy.IGNORED)
    private String resultJson;

    @TableField(updateStrategy = FieldStrategy.IGNORED)
    private String error;

    private Date startedAt;

    @TableField(updateStrategy = FieldStrategy.IGNORED)
    private Date finishedAt;

    private Date createTime;

    private Date updateTime;
}
