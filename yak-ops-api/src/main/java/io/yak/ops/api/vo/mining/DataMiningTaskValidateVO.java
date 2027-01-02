package io.yak.ops.api.vo.mining;

import java.util.ArrayList;
import java.util.List;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class DataMiningTaskValidateVO {

    private boolean valid;
    @Builder.Default
    private List<String> errors = new ArrayList<>();
    @Builder.Default
    private List<String> warnings = new ArrayList<>();
    private Long estimatedRows;
    private Double estimatedMemoryMb;
    private Integer featureCount;
    private boolean estimateTruncated;
    private String recommendedEngine;
    private String reason;
    private List<DataMiningEngineVO> availableEngines;
}
