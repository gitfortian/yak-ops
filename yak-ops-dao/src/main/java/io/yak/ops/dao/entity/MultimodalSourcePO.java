package io.yak.ops.dao.entity;

import java.util.Date;

import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import lombok.Data;

@Data
@TableName("t_yak_ops_mm_source")
public class MultimodalSourcePO {

    @TableId(value = "id", type = IdType.AUTO)
    private Long id;

    private Long projectCode;

    private String name;

    private String type;

    private String endpoint;

    private String region;

    private String bucket;

    @TableField(updateStrategy = FieldStrategy.IGNORED)
    private String basePrefix;

    private String accessKey;

    private String secretKey;

    @TableField(updateStrategy = FieldStrategy.IGNORED)
    private String description;

    private String owner;

    private Boolean scheduleEnabled;

    @TableField(updateStrategy = FieldStrategy.IGNORED)
    private String scheduleCron;

    @TableField(updateStrategy = FieldStrategy.IGNORED)
    private String scheduleConfigJson;

    @TableField(updateStrategy = FieldStrategy.IGNORED)
    private Date lastScanTime;

    @TableField(updateStrategy = FieldStrategy.IGNORED)
    private Date nextScanTime;

    @TableField(updateStrategy = FieldStrategy.IGNORED)
    private String lastScanStatus;

    @TableField(updateStrategy = FieldStrategy.IGNORED)
    private String lastScanMessage;

    @TableField(updateStrategy = FieldStrategy.IGNORED)
    private Long lastScanRunId;

    private Date createTime;

    private Date updateTime;
}
