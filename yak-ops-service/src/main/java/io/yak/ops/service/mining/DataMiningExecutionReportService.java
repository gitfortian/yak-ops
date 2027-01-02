package io.yak.ops.service.mining;

import io.yak.ops.extract.master.transportor.DataMiningReportAck;
import io.yak.ops.extract.master.transportor.DataMiningReportRequest;

/** Persists Worker mining execution reports received by Master. */
public interface DataMiningExecutionReportService {

    DataMiningReportAck acceptReport(DataMiningReportRequest request);
}
