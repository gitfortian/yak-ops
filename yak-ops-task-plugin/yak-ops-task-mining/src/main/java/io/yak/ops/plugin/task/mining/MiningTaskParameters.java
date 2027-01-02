package io.yak.ops.plugin.task.mining;

import io.yak.ops.mining.api.model.MiningInputSpec;
import io.yak.ops.mining.api.model.MiningOutputSpec;
import io.yak.ops.mining.api.model.MiningPlan;
import io.yak.ops.mining.api.support.MiningPlanValidator;
import io.yak.ops.plugin.task.api.enums.ResourceType;
import io.yak.ops.plugin.task.api.parameters.AbstractParameters;
import io.yak.ops.plugin.task.api.parameters.resource.ResourceParametersHelper;

import java.util.List;

import lombok.Data;
import lombok.EqualsAndHashCode;

/** Frozen DATA_MINING task parameters; skeleton form only carries miningTaskId. */
@Data
@EqualsAndHashCode(callSuper = true)
public class MiningTaskParameters extends AbstractParameters {

    private Long miningTaskId;
    private MiningPlan plan;

    public boolean isReferenceOnly() {
        return plan == null && miningTaskId != null;
    }

    @Override
    public boolean checkParameters() {
        if (isReferenceOnly()) {
            return true;
        }
        if (plan == null) {
            return false;
        }
        List<String> errors = MiningPlanValidator.validate(plan);
        return errors.isEmpty();
    }

    @Override
    public ResourceParametersHelper getResources() {
        ResourceParametersHelper resources = super.getResources();
        if (isReferenceOnly() || plan == null) {
            return resources;
        }
        MiningInputSpec input = plan.getInput();
        if (input != null && input.getDatasourceId() != null && input.getDatasourceId() > 0) {
            resources.put(ResourceType.DATASOURCE, input.getDatasourceId());
        }
        MiningOutputSpec output = plan.getOutput();
        if (output != null && output.getDatasourceId() != null && output.getDatasourceId() > 0) {
            resources.put(ResourceType.DATASOURCE, output.getDatasourceId());
        }
        return resources;
    }
}
