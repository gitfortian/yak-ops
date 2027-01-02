package io.yak.ops.plugin.task.mining;

import io.yak.ops.mining.api.error.MiningErrorCode;
import io.yak.ops.mining.api.error.MiningException;
import io.yak.ops.mining.api.spi.MiningExecutionContext;
import io.yak.ops.plugin.task.api.TaskExecutionContext;

import org.apache.commons.lang3.StringUtils;

import java.io.File;
import java.sql.Connection;

import org.slf4j.Logger;

/** Worker-side implementation of services exposed to a mining engine plugin. */
class WorkerMiningExecutionContext implements MiningExecutionContext {

    private final TaskExecutionContext taskRequest;
    private final MiningConnectionProvider connectionProvider;
    private final DataMiningTask task;
    private final Logger logger;

    WorkerMiningExecutionContext(TaskExecutionContext taskRequest, MiningConnectionProvider connectionProvider,
                                 DataMiningTask task, Logger logger) {
        this.taskRequest = taskRequest;
        this.connectionProvider = connectionProvider;
        this.task = task;
        this.logger = logger;
    }

    @Override
    public Connection openConnection(int datasourceId) throws Exception {
        checkCanceled();
        return connectionProvider.open(datasourceId, taskRequest);
    }

    @Override
    public File getWorkingDirectory() {
        String executePath = taskRequest == null ? null : taskRequest.getExecutePath();
        String base = StringUtils.isBlank(executePath) ? System.getProperty("java.io.tmpdir") : executePath;
        File dir = new File(base, "mining");
        if (!dir.exists() && !dir.mkdirs() && !dir.isDirectory()) {
            throw new MiningException(MiningErrorCode.INTERNAL_ERROR, "无法创建挖掘任务工作目录：" + dir);
        }
        return dir;
    }

    @Override
    public boolean isCanceled() {
        return task.isCanceled();
    }

    @Override
    public void checkCanceled() {
        if (isCanceled()) {
            throw new MiningException(MiningErrorCode.CANCELED, "任务已取消");
        }
    }

    @Override
    public void log(String message) {
        if (StringUtils.isNotBlank(message)) {
            logger.info("{}", message);
        }
    }

    @Override
    public void reportProgress(String stage, int percent) {
        if (logger.isDebugEnabled()) {
            logger.debug("DATA_MINING progress stage={}, percent={}", stage, percent);
        }
    }

    @Override
    public void registerProcessId(int processId) {
        if (processId > 0) {
            task.setProcessId(processId);
            if (taskRequest != null) {
                taskRequest.setProcessId(processId);
            }
        }
    }
}
