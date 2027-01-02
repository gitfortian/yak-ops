package io.yak.ops.mining.api.model;

import java.io.Serializable;
import java.util.List;
import java.util.Map;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder(toBuilder = true)
@NoArgsConstructor
@AllArgsConstructor
public class MiningResult implements Serializable {

    private static final long serialVersionUID = 1L;

    private Map<String, Object> summary;
    private List<MiningOutputTable> outputs;
    private Object samplePreview;
    private Long inputRows;
    private Long outputRows;
    private Integer featureCount;
    private Long peakMemoryMb;
}
