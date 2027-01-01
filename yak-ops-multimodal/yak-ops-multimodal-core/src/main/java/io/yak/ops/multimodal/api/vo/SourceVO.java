package io.yak.ops.multimodal.api.vo;

import java.util.Date;
import java.util.List;

import lombok.Data;

@Data
public class SourceVO {

    private Long id;

    private Long projectCode;

    private String name;

    private String type;

    private String endpoint;

    private String region;

    private String bucket;

    private String basePrefix;

    private String accessKeyMasked;

    private String secretKeyMasked;

    private String description;

    private String owner;

    private Boolean scheduleEnabled;

    private String scheduleCron;

    private Long scheduleDatasetId;

    private String schedulePrefix;

    private List<String> scheduleIncludeExtensions;

    private List<String> scheduleExcludeExtensions;

    private Integer scheduleMaxObjects;

    private Boolean scheduleDeleteMissing;

    private Date lastScanTime;

    private Date nextScanTime;

    private String lastScanStatus;

    private String lastScanMessage;

    private Long lastScanRunId;

    private Date createTime;

    private Date updateTime;
}
