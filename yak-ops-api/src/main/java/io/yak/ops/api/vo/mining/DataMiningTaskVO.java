package io.yak.ops.api.vo.mining;

import io.yak.ops.api.dto.mining.DataMiningTaskRequest;

import java.util.Date;
import java.util.Map;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class DataMiningTaskVO {

    private Long id;
    private Long projectCode;
    private String name;
    private String algorithmCode;
    private String algorithmName;
    private String engineType;
    private DataMiningTaskRequest.Input input;
    private Map<String, Object> params;
    private DataMiningTaskRequest.Output output;
    private Long workflowDefinitionCode;
    private String workerGroup;
    private String tenantCode;
    private String status;
    private Integer revision;
    private String lastExecutionNo;
    private String lastExecutionStatus;
    private Date lastRunTime;
    private String remark;
    private String createdBy;
    private String updatedBy;
    private Date createTime;
    private Date updateTime;
}
