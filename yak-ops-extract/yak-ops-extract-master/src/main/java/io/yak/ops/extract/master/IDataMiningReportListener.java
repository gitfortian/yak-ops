package io.yak.ops.extract.master;

import io.yak.ops.extract.base.RpcMethod;
import io.yak.ops.extract.base.RpcService;
import io.yak.ops.extract.master.transportor.DataMiningReportAck;
import io.yak.ops.extract.master.transportor.DataMiningReportRequest;

/** Dedicated Worker-to-Master endpoint for data mining execution reports. */
@RpcService
public interface IDataMiningReportListener {

    @RpcMethod
    DataMiningReportAck publishReport(DataMiningReportRequest request);
}
