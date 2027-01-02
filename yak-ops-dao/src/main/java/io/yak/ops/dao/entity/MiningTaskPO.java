package io.yak.ops.dao.entity;

import io.yak.ops.common.enums.MiningTaskStatus;

import java.io.Serializable;
import java.util.Date;

import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import lombok.Data;

/** Persisted configuration of one user-configured data mining task. */
@Data
@TableName("t_yak_ops_mining_task")
public class MiningTaskPO implements Serializable {

    private static final long serialVersionUID = 1L;

    @TableId(value = "id", type = IdType.AUTO)
    private Long id;
    private Long projectCode;
    private String name;
    private String algorithmCode;
    private String engineType;
    private String inputConfig;
    private String paramsJson;
    private String outputConfig;
    @TableField(updateStrategy = FieldStrategy.IGNORED)
    private Long workflowDefinitionCode;
    private String workerGroup;
    private String tenantCode;
    private MiningTaskStatus status;
    private Integer revision;
    @TableField(updateStrategy = FieldStrategy.IGNORED)
    private String lastExecutionNo;
    @TableField(updateStrategy = FieldStrategy.IGNORED)
    private String lastExecutionStatus;
    @TableField(updateStrategy = FieldStrategy.IGNORED)
    private Date lastRunTime;
    @TableField(updateStrategy = FieldStrategy.IGNORED)
    private String remark;
    private String createdBy;
    private String updatedBy;
    private Date createTime;
    private Date updateTime;
}
