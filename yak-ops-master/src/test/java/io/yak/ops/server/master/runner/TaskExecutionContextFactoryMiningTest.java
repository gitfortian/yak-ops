package io.yak.ops.server.master.runner;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.yak.ops.common.enums.CommandType;
import io.yak.ops.common.enums.MiningTriggerType;
import io.yak.ops.dao.entity.MiningExecutionPO;
import io.yak.ops.dao.entity.TaskInstance;
import io.yak.ops.dao.entity.WorkflowDefinition;
import io.yak.ops.dao.entity.WorkflowInstance;
import io.yak.ops.plugin.task.api.enums.DataType;
import io.yak.ops.plugin.task.api.enums.Direct;
import io.yak.ops.plugin.task.api.model.Property;
import io.yak.ops.service.mining.DataMiningExecutionService;

import java.util.Date;
import java.util.HashMap;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

/** Verifies Master resolves DATA_MINING workflow node params into frozen snapshots. */
class TaskExecutionContextFactoryMiningTest {

    private TaskExecutionContextFactory factory;
    private DataMiningExecutionService miningExecutionService;

    @BeforeEach
    void setUp() {
        factory = new TaskExecutionContextFactory();
        miningExecutionService = mock(DataMiningExecutionService.class);
        ReflectionTestUtils.setField(factory, "miningExecutionService", miningExecutionService);
    }

    @Test
    void scheduledWorkflowNodeCreatesExecutionWithScheduleTriggerType() {
        TaskInstance taskInstance = new TaskInstance();
        taskInstance.setId(77);
        taskInstance.setProjectCode(1L);
        taskInstance.setTaskType("DATA_MINING");
        taskInstance.setTaskCode(600L);
        taskInstance.setTaskParams("{\"miningTaskId\":10}");
        WorkflowInstance workflowInstance = new WorkflowInstance();
        workflowInstance.setId(88);
        Date scheduleTime = new Date();
        workflowInstance.setScheduleTime(scheduleTime);
        workflowInstance.setExecutorName("scheduler");
        workflowInstance.setCommandType(CommandType.SCHEDULER);
        workflowInstance.setProjectCode(1L);
        WorkflowDefinition workflowDefinition = new WorkflowDefinition();
        workflowDefinition.setCode(500L);
        workflowDefinition.setProjectCode(1L);
        MiningExecutionPO execution = new MiningExecutionPO();
        execution.setExecutionNo("mn-node-1");
        execution.setParamsJson("{\"miningTaskId\":10,\"plan\":{\"algorithmCode\":\"KMEANS\"}}");
        when(miningExecutionService.prepareWorkflowTaskExecution(1L, 10L, 500L, 600L, 88, 77,
                scheduleTime, "scheduler", MiningTriggerType.SCHEDULE)).thenReturn(execution);
        Map<String, Property> prepareParams = new HashMap<>();

        String resolved = ReflectionTestUtils.invokeMethod(factory, "resolveMiningTaskParams",
                taskInstance, workflowInstance, workflowDefinition, prepareParams);

        assertEquals(execution.getParamsJson(), resolved);
        Property executionNo = prepareParams.get("miningExecutionNo");
        assertEquals("mn-node-1", executionNo.getValue());
        verify(miningExecutionService).prepareWorkflowTaskExecution(1L, 10L, 500L, 600L, 88, 77,
                scheduleTime, "scheduler", MiningTriggerType.SCHEDULE);
    }

    @Test
    void manualExecutionReferenceReusesFrozenSnapshotWithoutCreatingAnotherExecution() {
        TaskInstance taskInstance = new TaskInstance();
        taskInstance.setId(77);
        taskInstance.setProjectCode(1L);
        taskInstance.setTaskType("DATA_MINING");
        taskInstance.setTaskCode(600L);
        taskInstance.setTaskParams("{\"miningTaskId\":10}");
        WorkflowInstance workflowInstance = new WorkflowInstance();
        workflowInstance.setId(88);
        workflowInstance.setCommandType(CommandType.START_PROCESS);
        WorkflowDefinition workflowDefinition = new WorkflowDefinition();
        workflowDefinition.setCode(500L);
        Map<String, Property> prepareParams = new HashMap<>();
        prepareParams.put("miningExecutionNo",
                new Property("miningExecutionNo", Direct.IN, DataType.VARCHAR, "mn-manual-1"));
        when(miningExecutionService.queryTaskParamsJsonByExecutionNo("mn-manual-1", 1L))
                .thenReturn("{\"miningTaskId\":10,\"plan\":{\"algorithmCode\":\"KMEANS\"}}");

        String resolved = ReflectionTestUtils.invokeMethod(factory, "resolveMiningTaskParams",
                taskInstance, workflowInstance, workflowDefinition, prepareParams);

        assertEquals("{\"miningTaskId\":10,\"plan\":{\"algorithmCode\":\"KMEANS\"}}", resolved);
        verify(miningExecutionService).queryTaskParamsJsonByExecutionNo("mn-manual-1", 1L);
        verify(miningExecutionService, never()).prepareWorkflowTaskExecution(
                eq(1L), eq(10L), eq(500L), eq(600L), eq(88), eq(77),
                org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.any());
    }

    @Test
    void frozenPlanTaskParamsBypassExecutionCreation() {
        TaskInstance taskInstance = new TaskInstance();
        taskInstance.setProjectCode(1L);
        taskInstance.setTaskType("DATA_MINING");
        taskInstance.setTaskParams("{\"miningTaskId\":10,\"plan\":{\"algorithmCode\":\"KMEANS\"}}");
        WorkflowInstance workflowInstance = new WorkflowInstance();
        WorkflowDefinition workflowDefinition = new WorkflowDefinition();
        Map<String, Property> prepareParams = new HashMap<>();

        String resolved = ReflectionTestUtils.invokeMethod(factory, "resolveMiningTaskParams",
                taskInstance, workflowInstance, workflowDefinition, prepareParams);

        assertEquals(taskInstance.getTaskParams(), resolved);
        assertFalse(prepareParams.containsKey("miningExecutionNo"));
        verify(miningExecutionService, never()).prepareWorkflowTaskExecution(
                org.mockito.ArgumentMatchers.anyLong(), org.mockito.ArgumentMatchers.anyLong(),
                org.mockito.ArgumentMatchers.anyLong(), org.mockito.ArgumentMatchers.anyLong(),
                org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.any());
    }
}
