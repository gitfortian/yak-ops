package io.yak.ops.mining.api.spi;

import java.io.Serializable;
import java.util.Collections;
import java.util.List;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class EngineCapabilities implements Serializable {

    private static final long serialVersionUID = 1L;

    private String engineType;
    private String version;
    private List<String> supportedAlgorithms = Collections.emptyList();
    private Integer maxRows;
    private Long maxInputBytes;
    private Integer memoryBudgetMb;
    private Integer timeoutSeconds;
    private List<String> constraints = Collections.emptyList();
}
