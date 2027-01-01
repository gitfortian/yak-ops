package io.yak.ops.multimodal.api.vo;

import java.util.Map;

import lombok.Data;

@Data
public class WorkerJobVO {

    private Long id;

    private Long projectCode;

    private Long datasetId;

    private Long runId;

    private Long assetId;

    private Long versionId;

    private String jobType;

    private Integer leaseSeconds;

    private Map<String, Object> payload;
}
