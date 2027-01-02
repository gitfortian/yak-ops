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
public class MiningPlan implements Serializable {

    private static final long serialVersionUID = 1L;

    public static final int CURRENT_PLAN_VERSION = 1;
    public static final String ENGINE_PYTHON = "PYTHON";

    private Integer planVersion;
    private String executionNo;
    private Long projectCode;
    private Long taskId;
    private String taskName;
    private String algorithmCode;
    private String engineType;
    private Map<String, Object> params;
    private Map<String, List<String>> fieldRoles;
    private MiningInputSpec input;
    private MiningOutputSpec output;
    private MiningLimits limits;
}
