package io.yak.ops.extract.master.transportor;

import java.io.Serializable;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/** Master acknowledgement for a data mining execution report. */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class DataMiningReportAck implements Serializable {

    private static final long serialVersionUID = 1L;

    private boolean accepted;
    /** ACCEPTED, DUPLICATE, FINAL_ALREADY_ACCEPTED or REJECTED. */
    private String result;
    private String message;

    public static DataMiningReportAck accepted(String result) {
        return DataMiningReportAck.builder()
                .accepted(true)
                .result(result)
                .build();
    }

    public static DataMiningReportAck rejected(String message) {
        return DataMiningReportAck.builder()
                .accepted(false)
                .result("REJECTED")
                .message(message)
                .build();
    }
}
