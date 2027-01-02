package io.yak.ops.server.master.rpc;

import io.yak.ops.extract.master.IDataMiningReportListener;
import io.yak.ops.extract.master.transportor.DataMiningReportAck;
import io.yak.ops.extract.master.transportor.DataMiningReportRequest;
import io.yak.ops.service.mining.DataMiningExecutionReportService;

import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/** Receives Worker mining reports and delegates persistence to the shared service layer. */
@Slf4j
@Component
@RequiredArgsConstructor
public class MiningReportListenerImpl implements IDataMiningReportListener {

    private final DataMiningExecutionReportService reportService;

    @Override
    public DataMiningReportAck publishReport(DataMiningReportRequest request) {
        DataMiningReportAck ack = reportService.acceptReport(request);
        if (!ack.isAccepted()) {
            log.warn("Rejected DATA_MINING report, taskInstanceId={}, reportType={}, result={}, message={}",
                    request == null ? null : request.getTaskInstanceId(),
                    request == null ? null : request.getReportType(),
                    ack.getResult(), ack.getMessage());
        }
        return ack;
    }
}
