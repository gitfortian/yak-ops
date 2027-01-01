package io.yak.ops.dao.entity;

import java.util.Date;

import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import lombok.Data;

@Data
@TableName("t_yak_ops_mm_scan")
public class MultimodalScanPO {

    @TableId(value = "id", type = IdType.AUTO)
    private Long id;

    private Long projectCode;

    private Long sourceId;

    private Long datasetId;

    private String triggerType;

    private String status;

    private String configJson;

    @TableField(updateStrategy = FieldStrategy.IGNORED)
    private String continuationToken;

    private Integer pages;

    private String countersJson;

    private Long lastRunId;

    @TableField(updateStrategy = FieldStrategy.IGNORED)
    private String error;

    private String createdBy;

    private Date startedAt;

    @TableField(updateStrategy = FieldStrategy.IGNORED)
    private Date finishedAt;

    private Date createTime;

    private Date updateTime;
}
