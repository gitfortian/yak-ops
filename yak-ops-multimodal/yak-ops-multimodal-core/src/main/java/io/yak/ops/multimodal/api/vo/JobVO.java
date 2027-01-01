package io.yak.ops.multimodal.api.vo;

import java.util.Date;

import lombok.Data;

@Data
public class JobVO {

    private Long id;

    private Long runId;

    private Long datasetId;

    private Long assetId;

    private Long versionId;

    private String jobType;

    private String status;

    private Integer attempts;

    private Integer maxAttempts;

    private String error;

    private Date startedAt;

    private Date finishedAt;

    private Date createTime;
}
