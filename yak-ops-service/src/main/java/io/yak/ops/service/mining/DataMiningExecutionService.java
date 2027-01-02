package io.yak.ops.service.mining;

import io.yak.ops.common.enums.MiningTriggerType;
import io.yak.ops.dao.entity.MiningExecutionPO;

import java.util.Date;

/** Prepares immutable mining executions and their frozen task parameter snapshots. */
public interface DataMiningExecutionService {

    MiningExecutionPO prepareManualExecution(long projectCode, long taskId, String operatorName);

    MiningExecutionPO prepareWorkflowTaskExecution(long projectCode, long taskId,
                                                   long workflowDefinitionCode, long taskCode,
                                                   Integer workflowInstanceId, Integer taskInstanceId,
                                                   Date scheduleTime, String operatorName,
                                                   MiningTriggerType triggerType);

    void markWorkflowInstance(long executionId, long projectCode, int workflowInstanceId);

    void markTriggerFailed(long executionId, long projectCode, String errorMessage);

    String queryTaskParamsJsonByExecutionNo(String executionNo, long projectCode);
}
