package io.yak.ops.multimodal.api.vo;

import java.util.Date;
import java.util.List;
import java.util.Map;

import lombok.Data;

@Data
public class SourceScanVO {

    private Long id;

    private Long projectCode;

    private Long sourceId;

    private Long datasetId;

    private String triggerType;

    private String status;

    private String prefix;

    private List<String> includeExtensions;

    private List<String> excludeExtensions;

    private Integer maxObjects;

    private Boolean deleteMissing;

    private Integer pages;

    private Boolean hasMore;

    private Map<String, Object> counters;

    private Long lastRunId;

    private String error;

    private String createdBy;

    private Date startedAt;

    private Date finishedAt;

    private Date createTime;

    private Date updateTime;
}
