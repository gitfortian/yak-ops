package io.yak.ops.plugin.task.mining;

import io.yak.ops.extract.base.client.Clients;
import io.yak.ops.extract.master.IDataMiningReportListener;
import io.yak.ops.extract.master.transportor.DataMiningReportAck;
import io.yak.ops.extract.master.transportor.DataMiningReportRequest;
import io.yak.ops.plugin.task.api.TaskExecutionContext;

import org.apache.commons.lang3.StringUtils;

import lombok.extern.slf4j.Slf4j;

/** Worker-to-Master RPC publisher with bounded retries. */
@Slf4j
public class MiningReportPublisher implements MiningReportSink {

    private static final int MAX_ATTEMPTS = 3;
    private static final long RETRY_INTERVAL_MILLIS = 500L;

    private final TaskExecutionContext context;

    public MiningReportPublisher(TaskExecutionContext context) {
        this.context = context;
    }

    @Override
    public DataMiningReportAck publish(DataMiningReportRequest request) throws Exception {
        String masterAddress = context == null ? null : context.getWorkflowInstanceHost();
        if (StringUtils.isBlank(masterAddress)) {
            throw new IllegalStateException("Master address is missing from task execution context");
        }
        Exception lastException = null;
        for (int attempt = 1; attempt <= MAX_ATTEMPTS; attempt++) {
            try {
                DataMiningReportAck ack = publishRpc(masterAddress.trim(), request);
                if (ack == null) {
                    throw new IllegalStateException("Master returned an empty mining report acknowledgement");
                }
                if (!ack.isAccepted()) {
                    throw new IllegalStateException("Master rejected mining report: " + ack.getMessage());
                }
                return ack;
            } catch (Exception exception) {
                lastException = exception;
                if (attempt == MAX_ATTEMPTS) {
                    break;
                }
                log.warn("DATA_MINING report delivery failed, reportType={}, executionNo={}, attempt={}",
                        request.getReportType(), request.getExecutionNo(), attempt, exception);
                try {
                    Thread.sleep(RETRY_INTERVAL_MILLIS);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException("DATA_MINING report delivery interrupted", interrupted);
                }
            }
        }
        throw lastException == null
                ? new IllegalStateException("DATA_MINING report delivery failed")
                : lastException;
    }

    private static DataMiningReportAck publishRpc(String masterAddress, DataMiningReportRequest request) {
        return Clients.withService(IDataMiningReportListener.class)
                .withHost(masterAddress)
                .publishReport(request);
    }
}
