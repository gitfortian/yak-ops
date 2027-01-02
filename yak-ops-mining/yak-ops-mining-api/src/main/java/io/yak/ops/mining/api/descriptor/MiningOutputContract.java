package io.yak.ops.mining.api.descriptor;

import java.io.Serializable;
import java.util.List;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class MiningOutputContract implements Serializable {

    private static final long serialVersionUID = 1L;

    private String dataset;
    private String label;
    private String defaultTableSuffix;
    private List<MiningColumnDefinition> columns;
}
