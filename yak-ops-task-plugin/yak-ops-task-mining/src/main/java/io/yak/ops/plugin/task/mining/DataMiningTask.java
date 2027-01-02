package io.yak.ops.plugin.task.mining;

import io.yak.ops.common.utils.JSONUtils;
import io.yak.ops.extract.master.transportor.DataMiningReportAck;
import io.yak.ops.extract.master.transportor.DataMiningReportRequest;
import io.yak.ops.mining.api.error.MiningErrorCode;
import io.yak.ops.mining.api.error.MiningException;
import io.yak.ops.mining.api.model.MiningPlan;
import io.yak.ops.mining.api.model.MiningResult;
import io.yak.ops.mining.api.spi.MiningEngine;
import io.yak.ops.plugin.task.api.AbstractTask;
import io.yak.ops.plugin.task.api.TaskCallBack;
import io.yak.ops.plugin.task.api.TaskConstants;
import io.yak.ops.plugin.task.api.TaskException;
import io.yak.ops.plugin.task.api.TaskExecutionContext;
import io.yak.ops.plugin.task.api.model.Property;
import io.yak.ops.plugin.task.api.parameters.AbstractParameters;
import io.yak.ops.plugin.task.api.utils.ProcessUtils;

import org.apache.commons.lang3.StringUtils;

import java.util.LinkedHashMap;
import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import lombok.extern.slf4j.Slf4j;

/** Worker task plugin for DATA_MINING: delegates execution to the configured MiningEngine plugin. */
@Slf4j
public class DataMiningTask extends AbstractTask {

    private static final Logger MINING_LOG = LoggerFactory.getLogger(DataMiningTask.class);
    private static final int PROTOCOL_VERSION = 1;

    private final MiningEngineRegistry engineRegistry;
    private final MiningReportSink reportSink;
    private final MiningConnectionProvider connectionProvider;

    private MiningTaskParameters parameters;
    private volatile boolean canceled;

    public DataMiningTask(TaskExecutionContext taskRequest) {
        this(taskRequest, new MiningEngineRegistry(), new MiningReportPublisher(taskRequest),
                new DatasourceMiningConnectionProvider());
    }

    DataMiningTask(TaskExecutionContext taskRequest, MiningEngineRegistry engineRegistry,
                   MiningReportSink reportSink, MiningConnectionProvider connectionProvider) {
        super(taskRequest);
        this.engineRegistry = engineRegistry;
        this.reportSink = reportSink;
        this.connectionProvider = connectionProvider;
    }

    @Override
    public void init() {
        try {
            if (taskRequest == null || StringUtils.isBlank(taskRequest.getTaskParams())) {
                throw new TaskException("DATA_MINING task params are empty");
            }
            parameters = JSONUtils.parseObject(taskRequest.getTaskParams(), MiningTaskParameters.class);
            if (parameters == null || parameters.isReferenceOnly() || !parameters.checkParameters()) {
                throw new TaskException("Invalid DATA_MINING task configuration");
            }
            MiningPlan plan = parameters.getPlan();
            MiningEngine engine = engineRegistry.require(plan.getEngineType(), plan.getAlgorithmCode());
            try {
                engine.validate(plan);
            } catch (IllegalArgumentException invalid) {
                throw new TaskException("Invalid DATA_MINING task configuration: " + invalid.getMessage(), invalid);
            }
        } catch (TaskException exception) {
            reportInitFailure(exception);
            throw exception;
        } catch (Exception exception) {
            reportInitFailure(exception);
            String message =
                    StringUtils.defaultIfBlank(exception.getMessage(), "Invalid DATA_MINING task configuration");
            throw new TaskException("Invalid DATA_MINING task configuration: " + message, exception);
        }
    }

    private void reportInitFailure(Throwable failure) {
        try {
            if (taskRequest == null || parameters == null || parameters.getPlan() == null) {
                return;
            }
            MiningPlan plan = parameters.getPlan();
            String executionNo = resolveExecutionNo(plan);
            if (StringUtils.isBlank(executionNo)) {
                return;
            }
            long now = System.currentTimeMillis();
            long startedAt = taskRequest.getStartTime() > 0 ? taskRequest.getStartTime() : now;
            DataMiningReportRequest request = DataMiningReportRequest.builder()
                    .protocolVersion(PROTOCOL_VERSION)
                    .reportType("FINAL")
                    .executionNo(executionNo)
                    .taskInstanceId(taskRequest.getTaskInstanceId())
                    .projectCode(plan.getProjectCode() == null ? taskRequest.getProjectCode() : plan.getProjectCode())
                    .taskId(plan.getTaskId() == null ? parameters.getMiningTaskId() : plan.getTaskId())
                    .workflowInstanceId(taskRequest.getWorkflowInstanceId())
                    .startedAt(startedAt)
                    .finishedAt(now)
                    .durationMs(Math.max(0L, now - startedAt))
                    .workerErrorMessage(safeMessage(failure))
                    .canceled(false)
                    .errorCode(MiningErrorCode.INVALID_PLAN.name())
                    .engineType(plan.getEngineType())
                    .build();
            reportSink.publish(request);
        } catch (Exception reportException) {
            log.warn("Failed to report DATA_MINING init failure", reportException);
        }
    }

    @Override
    public void handle(TaskCallBack taskCallBack) throws TaskException {
        long startedAt = System.currentTimeMillis();
        MiningPlan plan = parameters.getPlan();
        String executionNo = resolveExecutionNo(plan);
        if (StringUtils.isBlank(executionNo)) {
            throw new TaskException("DATA_MINING execution number is missing");
        }
        publishReport(buildReport("START", plan, executionNo, startedAt, startedAt, 0L, null, false,
                null, null, null), true);

        MiningEngine engine;
        MiningResult result = null;
        String errorCode = null;
        String errorMessage = null;
        try {
            engine = engineRegistry.require(plan.getEngineType(), plan.getAlgorithmCode());
            WorkerMiningExecutionContext context = new WorkerMiningExecutionContext(
                    taskRequest, connectionProvider, this, MINING_LOG);
            result = engine.execute(plan, context);
        } catch (MiningException exception) {
            errorCode = exception.getErrorCode().name();
            errorMessage = safeMessage(exception);
            if (exception.getErrorCode() == MiningErrorCode.CANCELED) {
                canceled = true;
            }
        } catch (Exception exception) {
            log.error("DATA_MINING execution failed, executionNo={}", executionNo, exception);
            errorCode = MiningErrorCode.INTERNAL_ERROR.name();
            errorMessage = safeMessage(exception);
        }
        boolean isCanceled = canceled || contextCanceled();
        if (isCanceled) {
            errorCode = MiningErrorCode.CANCELED.name();
            errorMessage = StringUtils.defaultIfBlank(errorMessage, "任务已取消");
        }
        long finishedAt = System.currentTimeMillis();
        long durationMs = Math.max(0L, finishedAt - startedAt);
        if (isCanceled) {
            setExitStatusCode(TaskConstants.EXIT_CODE_KILL);
        } else if (errorCode != null || result == null) {
            setExitStatusCode(TaskConstants.EXIT_CODE_FAILURE);
            if (errorCode == null) {
                errorCode = MiningErrorCode.INTERNAL_ERROR.name();
                errorMessage = "数据挖掘执行未返回结果";
            }
        } else {
            setExitStatusCode(TaskConstants.EXIT_CODE_SUCCESS);
        }
        String summaryJson = buildResultSummary(result);
        DataMiningReportRequest finalReport = buildReport("FINAL", plan, executionNo, startedAt, finishedAt,
                durationMs, errorMessage, isCanceled, errorCode, result, summaryJson);
        try {
            publishReport(finalReport, false);
        } catch (Exception exception) {
            setExitStatusCode(TaskConstants.EXIT_CODE_FAILURE);
            throw new TaskException("Failed to deliver DATA_MINING final report", exception);
        }
        log.info("DATA_MINING finished, taskInstanceId={}, executionNo={}, algorithm={}, status={}, durationMs={}",
                taskRequest.getTaskInstanceId(), executionNo, plan.getAlgorithmCode(), getExitStatusCode(), durationMs);
    }

    @Override
    public void cancel() throws TaskException {
        canceled = true;
        try {
            ProcessUtils.kill(taskRequest);
        } catch (Exception exception) {
            log.warn("Failed to kill DATA_MINING python process", exception);
        }
    }

    @Override
    public AbstractParameters getParameters() {
        return parameters;
    }

    boolean isCanceled() {
        return canceled;
    }

    private boolean contextCanceled() {
        return canceled;
    }

    private String resolveExecutionNo(MiningPlan plan) {
        if (plan != null && StringUtils.isNotBlank(plan.getExecutionNo())) {
            return plan.getExecutionNo().trim();
        }
        if (taskRequest != null && taskRequest.getPrepareParamsMap() != null) {
            Property property = taskRequest.getPrepareParamsMap().get("miningExecutionNo");
            if (property != null && StringUtils.isNotBlank(property.getValue())) {
                return property.getValue().trim();
            }
        }
        return null;
    }

    private void publishReport(DataMiningReportRequest request, boolean start) throws TaskException {
        try {
            DataMiningReportAck ack = reportSink.publish(request);
            if (ack == null || !ack.isAccepted()) {
                throw new IllegalStateException(ack == null ? "empty ack" : ack.getMessage());
            }
        } catch (Exception exception) {
            if (start) {
                log.warn("DATA_MINING start report failed, executionNo={}", request.getExecutionNo(), exception);
                return;
            }
            throw new TaskException("Failed to deliver DATA_MINING report: " + safeMessage(exception), exception);
        }
    }

    private DataMiningReportRequest buildReport(String reportType, MiningPlan plan, String executionNo,
                                                long startedAt, long finishedAt, long durationMs,
                                                String errorMessage, boolean isCanceled, String errorCode,
                                                MiningResult result, String summaryJson) {
        return DataMiningReportRequest.builder()
                .protocolVersion(PROTOCOL_VERSION)
                .reportType(reportType)
                .executionNo(executionNo)
                .taskInstanceId(taskRequest == null ? null : taskRequest.getTaskInstanceId())
                .projectCode(plan.getProjectCode())
                .taskId(plan.getTaskId() == null && parameters != null ? parameters.getMiningTaskId()
                        : plan.getTaskId())
                .workflowInstanceId(taskRequest == null ? null : taskRequest.getWorkflowInstanceId())
                .startedAt(startedAt)
                .finishedAt(finishedAt)
                .durationMs(durationMs)
                .workerErrorMessage(errorMessage)
                .canceled(isCanceled)
                .errorCode(errorCode)
                .inputRows(result == null ? null : result.getInputRows())
                .outputRows(result == null ? null : result.getOutputRows())
                .featureCount(result == null ? null : result.getFeatureCount())
                .peakMemoryMb(result == null ? null : result.getPeakMemoryMb())
                .engineType(plan.getEngineType())
                .engineVersion(result == null || result.getSummary() == null
                        ? null
                        : String.valueOf(result.getSummary().get("engineVersion")))
                .resultSummaryJson(summaryJson)
                .build();
    }

    private String buildResultSummary(MiningResult result) {
        if (result == null) {
            return null;
        }
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("summary", result.getSummary());
        payload.put("outputs", result.getOutputs());
        payload.put("samplePreview", result.getSamplePreview());
        payload.put("inputRows", result.getInputRows());
        payload.put("outputRows", result.getOutputRows());
        payload.put("featureCount", result.getFeatureCount());
        payload.put("peakMemoryMb", result.getPeakMemoryMb());
        return JSONUtils.toJsonString(payload);
    }

    private static String safeMessage(Throwable throwable) {
        String message = throwable == null ? null : throwable.getMessage();
        if (StringUtils.isBlank(message)) {
            return throwable == null ? "unknown error" : throwable.getClass().getSimpleName();
        }
        return message.trim().length() <= 1000 ? message.trim() : message.trim().substring(0, 1000);
    }
}
