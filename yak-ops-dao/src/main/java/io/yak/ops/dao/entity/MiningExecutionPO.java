package io.yak.ops.dao.entity;

import io.yak.ops.common.enums.MiningExecutionStatus;
import io.yak.ops.common.enums.MiningTriggerType;

import java.io.Serializable;
import java.util.Date;

import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import lombok.Data;

/** Immutable snapshot and status of one mining execution. */
@Data
@TableName("t_yak_ops_mining_execution")
public class MiningExecutionPO implements Serializable {

    private static final long serialVersionUID = 1L;

    @TableId(value = "id", type = IdType.AUTO)
    private Long id;
    private Long projectCode;
    private String executionNo;
    private Long taskId;
    private String taskName;
    private String algorithmCode;
    private String engineType;
    @TableField(updateStrategy = FieldStrategy.IGNORED)
    private String engineVersion;
    private Integer planVersion;
    private MiningTriggerType triggerType;
    private MiningExecutionStatus status;
    @TableField(updateStrategy = FieldStrategy.IGNORED)
    private Integer taskInstanceId;
    @TableField(updateStrategy = FieldStrategy.IGNORED)
    private Integer workflowInstanceId;
    @TableField(updateStrategy = FieldStrategy.IGNORED)
    private Long inputRows;
    @TableField(updateStrategy = FieldStrategy.IGNORED)
    private Long outputRows;
    @TableField(updateStrategy = FieldStrategy.IGNORED)
    private Integer featureCount;
    @TableField(updateStrategy = FieldStrategy.IGNORED)
    private Long peakMemoryMb;
    @TableField(updateStrategy = FieldStrategy.IGNORED)
    private Long durationMs;
    private String paramsJson;
    @TableField(updateStrategy = FieldStrategy.IGNORED)
    private String resultSummaryJson;
    @TableField(updateStrategy = FieldStrategy.IGNORED)
    private String errorCode;
    @TableField(updateStrategy = FieldStrategy.IGNORED)
    private String errorMessage;
    private String operatorName;
    @TableField(updateStrategy = FieldStrategy.IGNORED)
    private Date startedAt;
    @TableField(updateStrategy = FieldStrategy.IGNORED)
    private Date finishedAt;
    private Date createTime;
    private Date updateTime;
}
