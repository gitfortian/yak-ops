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
public class MiningParamDefinition implements Serializable {

    private static final long serialVersionUID = 1L;

    private String name;
    private String label;
    private String description;
    private MiningParamType type;
    private boolean required;
    private Object defaultValue;
    private Number min;
    private Number max;
    private List<MiningParamOption> options;
}
