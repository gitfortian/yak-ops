package io.yak.ops.extract.master.transportor;

import java.io.Serializable;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/** Versioned mining execution report sent from Worker to Master. */
@Data
@Builder(toBuilder = true)
@NoArgsConstructor
@AllArgsConstructor
public class DataMiningReportRequest implements Serializable {

    private static final long serialVersionUID = 1L;

    private Integer protocolVersion;
    private String reportType;
    private String executionNo;
    private Integer taskInstanceId;
    private Long projectCode;
    private Long taskId;
    private Integer workflowInstanceId;
    private Long startedAt;
    private Long finishedAt;
    private Long durationMs;
    private String workerErrorMessage;
    private Boolean canceled;
    private String errorCode;
    private Long inputRows;
    private Long outputRows;
    private Integer featureCount;
    private Long peakMemoryMb;
    private String engineType;
    private String engineVersion;
    private String resultSummaryJson;
}
