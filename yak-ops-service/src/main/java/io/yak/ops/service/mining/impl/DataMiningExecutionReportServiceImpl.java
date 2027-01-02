package io.yak.ops.service.mining.impl;

import io.yak.ops.common.enums.MiningExecutionStatus;
import io.yak.ops.common.service.BaseServiceImpl;
import io.yak.ops.dao.entity.MiningExecutionPO;
import io.yak.ops.dao.entity.TaskInstance;
import io.yak.ops.dao.repository.TaskInstanceDao;
import io.yak.ops.dao.repository.mining.MiningExecutionDao;
import io.yak.ops.dao.repository.mining.MiningTaskDao;
import io.yak.ops.extract.master.transportor.DataMiningReportAck;
import io.yak.ops.extract.master.transportor.DataMiningReportRequest;
import io.yak.ops.service.mining.DataMiningExecutionReportService;

import org.apache.commons.lang3.StringUtils;

import java.util.Date;
import java.util.Objects;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Slf4j
@Service
@RequiredArgsConstructor
public class DataMiningExecutionReportServiceImpl extends BaseServiceImpl
        implements
            DataMiningExecutionReportService {

    private static final int SUPPORTED_PROTOCOL_VERSION = 1;
    private static final int MAX_RESULT_SUMMARY_CHARS = 65536;
    private static final String TASK_TYPE = "DATA_MINING";

    private final MiningExecutionDao miningExecutionDao;
    private final MiningTaskDao miningTaskDao;
    private final TaskInstanceDao taskInstanceDao;

    @Override
    @Transactional(rollbackFor = Exception.class)
    public DataMiningReportAck acceptReport(DataMiningReportRequest request) {
        String validationError = validateRequest(request);
        if (validationError != null) {
            return DataMiningReportAck.rejected(validationError);
        }
        TaskInstance taskInstance = taskInstanceDao.queryByIdForUpdate(request.getTaskInstanceId());
        if (taskInstance == null || !TASK_TYPE.equals(taskInstance.getTaskType())
                || taskInstance.getProjectCode() == null
                || taskInstance.getProjectCode().longValue() != request.getProjectCode().longValue()) {
            return DataMiningReportAck.rejected("Task instance is not a DATA_MINING task in the reported project");
        }
        MiningExecutionPO execution = miningExecutionDao.queryByExecutionNoAndProjectCode(
                request.getExecutionNo().trim(), request.getProjectCode());
        if (execution == null) {
            return DataMiningReportAck.rejected("Unknown mining execution");
        }
        if (request.getTaskId() != null && execution.getTaskId() != null
                && !execution.getTaskId().equals(request.getTaskId())) {
            return DataMiningReportAck.rejected("Reported task does not match the execution");
        }
        if (execution.getWorkflowInstanceId() != null && taskInstance.getWorkflowInstanceId() > 0
                && execution.getWorkflowInstanceId() != taskInstance.getWorkflowInstanceId()) {
            return DataMiningReportAck.rejected("Reported workflow instance does not match the execution");
        }
        if (execution.getTaskInstanceId() != null
                && !execution.getTaskInstanceId().equals(request.getTaskInstanceId())) {
            return DataMiningReportAck.rejected("Execution task instance identity cannot be changed");
        }
        boolean triggerFailedPrecreated = execution.getStatus() == MiningExecutionStatus.FAILED
                && execution.getTaskInstanceId() == null;
        if (execution.getStatus() != null && execution.getStatus().isTerminal()
                && !triggerFailedPrecreated) {
            return DataMiningReportAck.accepted(isFinal(request.getReportType())
                    ? "FINAL_ALREADY_ACCEPTED"
                    : "DUPLICATE");
        }
        Date now = new Date();
        if (!isFinal(request.getReportType())) {
            return acceptStart(execution, request, taskInstance, now);
        }
        return acceptFinal(execution, request, taskInstance, now);
    }

    private DataMiningReportAck acceptStart(MiningExecutionPO execution, DataMiningReportRequest request,
                                            TaskInstance taskInstance, Date now) {
        if (execution.getStatus() == MiningExecutionStatus.RUNNING
                && Objects.equals(execution.getTaskInstanceId(), request.getTaskInstanceId())) {
            return DataMiningReportAck.accepted("DUPLICATE");
        }
        execution.setTaskInstanceId(request.getTaskInstanceId());
        if (execution.getWorkflowInstanceId() == null && taskInstance.getWorkflowInstanceId() > 0) {
            execution.setWorkflowInstanceId(taskInstance.getWorkflowInstanceId());
        }
        execution.setStatus(MiningExecutionStatus.RUNNING);
        execution.setStartedAt(request.getStartedAt() == null ? now : new Date(request.getStartedAt()));
        execution.setErrorCode(null);
        execution.setErrorMessage(null);
        if (StringUtils.isNotBlank(request.getEngineType())) {
            execution.setEngineType(request.getEngineType().trim().toUpperCase());
        }
        if (StringUtils.isNotBlank(request.getEngineVersion())) {
            execution.setEngineVersion(truncate(request.getEngineVersion().trim(), 64));
        }
        execution.setUpdateTime(now);
        miningExecutionDao.updateById(execution);
        if (execution.getTaskId() != null) {
            miningTaskDao.updateLastExecution(execution.getTaskId(), execution.getProjectCode(),
                    execution.getExecutionNo(), MiningExecutionStatus.RUNNING.name(), now, now);
        }
        return DataMiningReportAck.accepted("ACCEPTED");
    }

    private DataMiningReportAck acceptFinal(MiningExecutionPO execution, DataMiningReportRequest request,
                                            TaskInstance taskInstance, Date now) {
        boolean canceled = Boolean.TRUE.equals(request.getCanceled());
        String workerError = trimToNull(request.getWorkerErrorMessage());
        String errorCode = trimToNull(request.getErrorCode());
        String errorMessage = trimToNull(workerError);
        MiningExecutionStatus status;
        if (canceled) {
            status = MiningExecutionStatus.CANCELED;
            errorCode = StringUtils.defaultIfBlank(errorCode, "CANCELED");
            errorMessage = StringUtils.defaultIfBlank(errorMessage, "任务已取消");
        } else if (StringUtils.isNotBlank(errorCode) || StringUtils.isNotBlank(workerError)) {
            status = MiningExecutionStatus.FAILED;
            errorCode = StringUtils.defaultIfBlank(errorCode, "ALGORITHM_FAILED");
        } else {
            status = MiningExecutionStatus.SUCCESS;
        }
        execution.setTaskInstanceId(request.getTaskInstanceId());
        if (execution.getWorkflowInstanceId() == null && taskInstance.getWorkflowInstanceId() > 0) {
            execution.setWorkflowInstanceId(taskInstance.getWorkflowInstanceId());
        }
        if (execution.getStartedAt() == null) {
            execution.setStartedAt(request.getStartedAt() == null ? now : new Date(request.getStartedAt()));
        }
        Date finishedAt = request.getFinishedAt() == null ? now : new Date(request.getFinishedAt());
        execution.setFinishedAt(finishedAt);
        long duration = request.getDurationMs() != null ? Math.max(0L, request.getDurationMs())
                : Math.max(0L, finishedAt.getTime() - execution.getStartedAt().getTime());
        execution.setDurationMs(duration);
        execution.setStatus(status);
        execution.setErrorCode(truncate(errorCode, 64));
        execution.setErrorMessage(truncate(errorMessage, 1000));
        execution.setInputRows(request.getInputRows());
        execution.setOutputRows(request.getOutputRows());
        execution.setFeatureCount(request.getFeatureCount());
        execution.setPeakMemoryMb(request.getPeakMemoryMb());
        if (StringUtils.isNotBlank(request.getEngineType())) {
            execution.setEngineType(request.getEngineType().trim().toUpperCase());
        }
        if (StringUtils.isNotBlank(request.getEngineVersion())) {
            execution.setEngineVersion(truncate(request.getEngineVersion().trim(), 64));
        }
        if (StringUtils.isNotBlank(request.getResultSummaryJson())) {
            execution.setResultSummaryJson(limitResultSummary(request.getResultSummaryJson()));
        }
        execution.setUpdateTime(now);
        miningExecutionDao.updateById(execution);
        if (execution.getTaskId() != null) {
            miningTaskDao.updateLastExecution(execution.getTaskId(), execution.getProjectCode(),
                    execution.getExecutionNo(), status.name(), finishedAt, now);
        }
        return DataMiningReportAck.accepted("ACCEPTED");
    }

    private String validateRequest(DataMiningReportRequest request) {
        if (request == null) {
            return "Report request is empty";
        }
        if (request.getProtocolVersion() == null || request.getProtocolVersion() != SUPPORTED_PROTOCOL_VERSION) {
            return "Unsupported mining report protocol version";
        }
        if (StringUtils.isBlank(request.getReportType())
                || (!isFinal(request.getReportType()) && !"START".equalsIgnoreCase(request.getReportType().trim()))) {
            return "Unsupported mining report type";
        }
        if (StringUtils.isBlank(request.getExecutionNo())) {
            return "Execution number is required";
        }
        if (request.getTaskInstanceId() == null || request.getTaskInstanceId() <= 0) {
            return "Task instance id is required";
        }
        if (request.getProjectCode() == null || request.getProjectCode() <= 0) {
            return "Project code is required";
        }
        return null;
    }

    private static String limitResultSummary(String json) {
        String trimmed = json.trim();
        if (trimmed.length() <= MAX_RESULT_SUMMARY_CHARS) {
            return trimmed;
        }
        return "{\"truncated\":true,\"originalLength\":" + trimmed.length() + "}";
    }

    private static boolean isFinal(String reportType) {
        return "FINAL".equalsIgnoreCase(StringUtils.trimToEmpty(reportType));
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private static String truncate(String value, int maxLength) {
        if (value == null) {
            return null;
        }
        return value.length() <= maxLength ? value : value.substring(0, maxLength);
    }
}
