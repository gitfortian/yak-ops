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
public class MiningFieldRole implements Serializable {

    private static final long serialVersionUID = 1L;

    private String name;
    private String label;
    private String description;
    private boolean required;
    private boolean multiple;
    /** Optional type hints: NUMERIC, CATEGORICAL, STRING, ANY. */
    private List<String> acceptedTypes;
}
