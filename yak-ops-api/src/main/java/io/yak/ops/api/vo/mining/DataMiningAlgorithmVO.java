package io.yak.ops.api.vo.mining;

import io.yak.ops.mining.api.descriptor.MiningFieldRole;
import io.yak.ops.mining.api.descriptor.MiningOutputContract;
import io.yak.ops.mining.api.descriptor.MiningParamDefinition;

import java.util.List;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class DataMiningAlgorithmVO {

    private String code;
    private String name;
    private String category;
    private String description;
    private List<MiningFieldRole> fieldRoles;
    private List<MiningParamDefinition> params;
    private List<MiningOutputContract> outputs;
    private List<DataMiningEngineVO> engines;
}
