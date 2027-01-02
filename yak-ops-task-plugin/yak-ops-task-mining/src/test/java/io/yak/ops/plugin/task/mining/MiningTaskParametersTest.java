package io.yak.ops.plugin.task.mining;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.yak.ops.common.utils.JSONUtils;
import io.yak.ops.mining.api.model.MiningInputSpec;
import io.yak.ops.mining.api.model.MiningOutputSpec;
import io.yak.ops.mining.api.model.MiningPlan;
import io.yak.ops.plugin.task.api.TaskConstants;
import io.yak.ops.plugin.task.api.enums.ResourceType;
import io.yak.ops.plugin.task.api.parameters.resource.AbstractResourceParameters;
import io.yak.ops.plugin.task.api.parameters.resource.ResourceParametersHelper;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

class MiningTaskParametersTest {

    @Test
    void pluginRegistersDataMiningTaskType() {
        assertEquals("DATA_MINING", TaskConstants.TASK_TYPE_DATA_MINING);
        DataMiningTaskChannelFactory factory = new DataMiningTaskChannelFactory();
        assertEquals("DATA_MINING", factory.getName());
        assertNotNull(factory.create());
    }

    @Test
    void skeletonReferenceOnlyIsAcceptedWithoutResources() {
        MiningTaskParameters parameters = new MiningTaskParameters();
        parameters.setMiningTaskId(12L);
        assertTrue(parameters.isReferenceOnly());
        assertTrue(parameters.checkParameters());
        assertTrue(parameters.getResources().getResourceMap().isEmpty());
    }

    @Test
    void fullSnapshotRegistersInputAndOutputDatasources() {
        MiningTaskParameters parameters = new MiningTaskParameters();
        parameters.setMiningTaskId(12L);
        parameters.setPlan(plan());
        assertFalse(parameters.isReferenceOnly());
        assertTrue(parameters.checkParameters(), String.join(";",
                io.yak.ops.mining.api.support.MiningPlanValidator.validate(parameters.getPlan())));
        ResourceParametersHelper helper = parameters.getResources();
        Map<Integer, AbstractResourceParameters> datasources = helper.getResourceMap(ResourceType.DATASOURCE);
        assertEquals(2, datasources.size());
        assertTrue(datasources.containsKey(1));
        assertTrue(datasources.containsKey(2));
    }

    @Test
    void jsonRoundTripParsesSnapshot() {
        MiningTaskParameters parameters = new MiningTaskParameters();
        parameters.setMiningTaskId(12L);
        parameters.setPlan(plan());
        String json = JSONUtils.toJsonString(parameters);
        MiningTaskParameters parsed = JSONUtils.parseObject(json, MiningTaskParameters.class);
        assertNotNull(parsed);
        assertTrue(parsed.checkParameters());
        assertEquals("KMEANS", parsed.getPlan().getAlgorithmCode());
    }

    private MiningPlan plan() {
        Map<String, Object> params = new HashMap<>();
        params.put("k", 3);
        Map<String, List<String>> roles = new LinkedHashMap<>();
        roles.put("key", Collections.singletonList("id"));
        roles.put("features", Arrays.asList("f1", "f2"));
        return MiningPlan.builder()
                .planVersion(1)
                .executionNo("mn1")
                .projectCode(1L)
                .taskId(12L)
                .algorithmCode("KMEANS")
                .engineType("PYTHON")
                .params(params)
                .fieldRoles(roles)
                .input(MiningInputSpec.builder().datasourceId(1).dbType("H2").database("test")
                        .table("source").build())
                .output(MiningOutputSpec.builder().datasourceId(2).dbType("H2").database("test")
                        .tables(Collections.singletonMap("RESULT", "out"))
                        .writeMode("OVERWRITE").build())
                .build();
    }
}
