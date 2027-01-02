package io.yak.ops.mining.api.spi;

import io.yak.ops.mining.api.model.MiningPlan;
import io.yak.ops.mining.api.model.MiningResult;

/** Execution engine plugin SPI. V1 ships the PYTHON engine; SPARK is an optional future plugin. */
public interface MiningEngine {

    String type();

    String version();

    boolean supports(String algorithmCode);

    EngineCapabilities capabilities();

    void validate(MiningPlan plan);

    MiningResult execute(MiningPlan plan, MiningExecutionContext context) throws Exception;
}
