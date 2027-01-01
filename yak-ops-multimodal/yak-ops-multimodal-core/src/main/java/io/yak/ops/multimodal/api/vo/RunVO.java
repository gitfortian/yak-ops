package io.yak.ops.multimodal.api.vo;

import java.util.Date;
import java.util.Map;

import lombok.Data;

@Data
public class RunVO {

    private Long id;

    private Long datasetId;

    private String triggerType;

    private String status;

    private Map<String, Object> counters;

    private String error;

    private String createdBy;

    private Date startedAt;

    private Date finishedAt;

    private Date createTime;
}
