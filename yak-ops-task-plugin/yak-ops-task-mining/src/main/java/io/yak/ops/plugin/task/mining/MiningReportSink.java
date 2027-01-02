package io.yak.ops.plugin.task.mining;

import io.yak.ops.extract.master.transportor.DataMiningReportAck;
import io.yak.ops.extract.master.transportor.DataMiningReportRequest;

/** Transport seam for Worker-to-Master mining execution reports. */
public interface MiningReportSink {

    DataMiningReportAck publish(DataMiningReportRequest request) throws Exception;
}
