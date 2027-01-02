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
public class MiningAlgorithmDescriptor implements Serializable {

    private static final long serialVersionUID = 1L;

    private String code;
    private String name;
    private String category;
    private String description;
    private List<MiningFieldRole> fieldRoles;
    private List<MiningParamDefinition> params;
    private List<MiningOutputContract> outputs;
}
