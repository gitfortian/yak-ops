package io.yak.ops.plugin.task.mining;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.yak.ops.common.enums.MiningExecutionStatus;
import io.yak.ops.common.utils.JSONUtils;
import io.yak.ops.extract.master.transportor.DataMiningReportAck;
import io.yak.ops.extract.master.transportor.DataMiningReportRequest;
import io.yak.ops.mining.api.error.MiningErrorCode;
import io.yak.ops.mining.api.error.MiningException;
import io.yak.ops.mining.api.model.MiningInputSpec;
import io.yak.ops.mining.api.model.MiningLimits;
import io.yak.ops.mining.api.model.MiningOutputSpec;
import io.yak.ops.mining.api.model.MiningOutputTable;
import io.yak.ops.mining.api.model.MiningPlan;
import io.yak.ops.mining.api.model.MiningResult;
import io.yak.ops.mining.api.spi.EngineCapabilities;
import io.yak.ops.mining.api.spi.MiningEngine;
import io.yak.ops.mining.api.spi.MiningExecutionContext;
import io.yak.ops.plugin.task.api.TaskConstants;
import io.yak.ops.plugin.task.api.TaskException;
import io.yak.ops.plugin.task.api.TaskExecutionContext;

import java.sql.Connection;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

/** Verifies Worker task orchestration: parameter parsing, report lifecycle and exit codes. */
class DataMiningTaskTest {

    @Test
    void handlePublishesStartAndFinalReportsOnSuccess() {
        List<DataMiningReportRequest> reports = new ArrayList<>();
        Map<String, Object> summary = new HashMap<>();
        summary.put("clusterCounts", Arrays.asList(1, 1));
        summary.put("engineVersion", "1.0.0");
        DataMiningTask task = newTask(plan(), new FakeEngine(MiningResult.builder()
                .summary(summary)
                .outputs(Collections.singletonList(MiningOutputTable.builder().dataset("RESULT")
                        .tableName("out_kmeans").rowCount(2L).build()))
                .inputRows(2L)
                .outputRows(2L)
                .featureCount(2)
                .peakMemoryMb(32L)
                .build(), null), reports);
        task.init();
        task.handle(null);

        assertEquals(TaskConstants.EXIT_CODE_SUCCESS, task.getExitStatusCode());
        assertEquals(2, reports.size());
        assertEquals("START", reports.get(0).getReportType());
        assertEquals("FINAL", reports.get(1).getReportType());
        DataMiningReportRequest finalReport = reports.get(1);
        assertEquals("mn-test", finalReport.getExecutionNo());
        assertEquals(Long.valueOf(1L), finalReport.getProjectCode());
        assertEquals(Long.valueOf(10L), finalReport.getTaskId());
        assertEquals("PYTHON", finalReport.getEngineType());
        assertEquals("1.0.0", finalReport.getEngineVersion());
        assertEquals(Long.valueOf(2L), finalReport.getInputRows());
        assertEquals(Long.valueOf(2L), finalReport.getOutputRows());
        assertTrue(finalReport.getResultSummaryJson().contains("\"clusterCounts\""));
        assertTrue(finalReport.getResultSummaryJson().contains("out_kmeans"));
    }

    @Test
    void handleMapsExecutionFailureToStructuredFinalReport() {
        List<DataMiningReportRequest> reports = new ArrayList<>();
        DataMiningTask task = newTask(plan(), new FakeEngine(null,
                new MiningException(MiningErrorCode.RESOURCE_MEMORY, "memory exceeded")), reports);
        task.init();
        task.handle(null);

        assertEquals(TaskConstants.EXIT_CODE_FAILURE, task.getExitStatusCode());
        DataMiningReportRequest finalReport = reports.get(1);
        assertEquals("FINAL", finalReport.getReportType());
        assertEquals("RESOURCE_MEMORY", finalReport.getErrorCode());
        assertTrue(finalReport.getWorkerErrorMessage().contains("memory exceeded"));
    }

    @Test
    void handleMapsCancelToKilledExitAndCanceledReport() {
        List<DataMiningReportRequest> reports = new ArrayList<>();
        DataMiningTask task = newTask(plan(), new FakeEngine(null,
                new MiningException(MiningErrorCode.CANCELED, "canceled")), reports);
        task.init();
        task.handle(null);

        assertEquals(TaskConstants.EXIT_CODE_KILL, task.getExitStatusCode());
        assertTrue(reports.get(1).getCanceled());
        assertEquals("CANCELED", reports.get(1).getErrorCode());
    }

    @Test
    void initFailureReportsTerminalFailureInsteadOfLeavingPending() {
        List<DataMiningReportRequest> reports = new ArrayList<>();
        MiningPlan invalid = plan();
        invalid.getFieldRoles().put("features", Collections.<String>emptyList());
        DataMiningTask task = newTask(invalid, new FakeEngine(null, null), reports);
        assertThrows(TaskException.class, task::init);
        assertEquals(1, reports.size());
        assertEquals("FINAL", reports.get(0).getReportType());
        assertNotNull(reports.get(0).getErrorCode());
    }

    private DataMiningTask newTask(MiningPlan plan, MiningEngine engine, List<DataMiningReportRequest> reports) {
        TaskExecutionContext context = new TaskExecutionContext();
        context.setTaskInstanceId(9);
        context.setProjectCode(1L);
        context.setWorkflowInstanceId(88);
        context.setWorkflowInstanceHost("127.0.0.1:5678");
        context.setTaskType(TaskConstants.TASK_TYPE_DATA_MINING);
        context.setTaskParams(JSONUtils.toJsonString(parameters(plan)));
        MiningEngineRegistry registry = new MiningEngineRegistry() {

            @Override
            public MiningEngine require(String engineType, String algorithmCode) {
                return engine;
            }
        };
        MiningReportSink sink = request -> {
            reports.add(request);
            return DataMiningReportAck.accepted("ACCEPTED");
        };
        return new DataMiningTask(context, registry, sink, (datasourceId, ctx) -> {
            throw new IllegalStateException("datasource not used by fake engine");
        });
    }

    private MiningTaskParameters parameters(MiningPlan plan) {
        MiningTaskParameters parameters = new MiningTaskParameters();
        parameters.setMiningTaskId(10L);
        parameters.setPlan(plan);
        return parameters;
    }

    private MiningPlan plan() {
        Map<String, Object> params = new HashMap<>();
        params.put("k", 2);
        Map<String, List<String>> roles = new LinkedHashMap<>();
        roles.put("key", Collections.singletonList("id"));
        roles.put("features", Arrays.asList("x1", "x2"));
        return MiningPlan.builder()
                .planVersion(1)
                .executionNo("mn-test")
                .projectCode(1L)
                .taskId(10L)
                .taskName("kmeans_task")
                .algorithmCode("KMEANS")
                .engineType("PYTHON")
                .params(params)
                .fieldRoles(roles)
                .input(MiningInputSpec.builder().datasourceId(1).dbType("H2").database("public")
                        .table("source").build())
                .output(MiningOutputSpec.builder().datasourceId(2).dbType("H2").database("public")
                        .tables(Collections.singletonMap("RESULT", "out_kmeans")).writeMode("OVERWRITE").build())
                .limits(MiningLimits.builder().maxRows(1000).maxInputBytes(1000000L).memoryBudgetMb(256)
                        .timeoutSeconds(60).build())
                .build();
    }

    private static final class FakeEngine implements MiningEngine {

        private final MiningResult result;
        private final MiningException failure;

        private FakeEngine(MiningResult result, MiningException failure) {
            this.result = result;
            this.failure = failure;
        }

        @Override
        public String type() {
            return "PYTHON";
        }

        @Override
        public String version() {
            return "1.0.0";
        }

        @Override
        public boolean supports(String algorithmCode) {
            return "KMEANS".equals(algorithmCode);
        }

        @Override
        public EngineCapabilities capabilities() {
            return EngineCapabilities.builder().engineType("PYTHON").version("1.0.0").build();
        }

        @Override
        public void validate(MiningPlan plan) {
        }

        @Override
        public MiningResult execute(MiningPlan plan, MiningExecutionContext context) {
            if (failure != null) {
                throw failure;
            }
            return result;
        }
    }
}
