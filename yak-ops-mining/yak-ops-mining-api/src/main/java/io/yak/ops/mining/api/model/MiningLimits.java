package io.yak.ops.mining.api.model;

import java.io.Serializable;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder(toBuilder = true)
@NoArgsConstructor
@AllArgsConstructor
public class MiningLimits implements Serializable {

    private static final long serialVersionUID = 1L;

    private Integer maxRows;
    private Long maxInputBytes;
    private Integer memoryBudgetMb;
    private Integer timeoutSeconds;
}
