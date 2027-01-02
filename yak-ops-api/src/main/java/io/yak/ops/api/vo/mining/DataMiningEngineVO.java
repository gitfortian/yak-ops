package io.yak.ops.api.vo.mining;

import java.util.List;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class DataMiningEngineVO {

    private String engineType;
    private String version;
    private boolean available;
    private List<String> supportedAlgorithms;
    private Integer maxRows;
    private Long maxInputBytes;
    private Integer memoryBudgetMb;
    private Integer timeoutSeconds;
    private List<String> constraints;
    private String unavailableReason;
}
