package io.yak.ops.api.vo.mining;

import java.util.Date;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class DataMiningExecutionVO {

    private Long id;
    private Long projectCode;
    private String executionNo;
    private Long taskId;
    private String taskName;
    private String algorithmCode;
    private String engineType;
    private String engineVersion;
    private Integer planVersion;
    private String triggerType;
    private String status;
    private Integer taskInstanceId;
    private Integer workflowInstanceId;
    private Long inputRows;
    private Long outputRows;
    private Integer featureCount;
    private Long peakMemoryMb;
    private Long durationMs;
    private Object resultSummary;
    private String errorCode;
    private String errorMessage;
    private String operatorName;
    private Date startedAt;
    private Date finishedAt;
    private Date createTime;
    private Date updateTime;
}
