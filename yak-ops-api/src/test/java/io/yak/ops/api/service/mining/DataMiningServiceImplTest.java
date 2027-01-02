package io.yak.ops.api.service.mining;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.yak.ops.api.dto.workflow.WorkflowTriggerRequest;
import io.yak.ops.api.enums.ExecuteType;
import io.yak.ops.api.exceptions.ServiceException;
import io.yak.ops.api.service.ExecutorService;
import io.yak.ops.api.service.ProjectService;
import io.yak.ops.api.service.SchedulerService;
import io.yak.ops.api.service.TaskInstanceService;
import io.yak.ops.api.service.WorkflowDefinitionService;
import io.yak.ops.api.vo.mining.DataMiningExecutionVO;
import io.yak.ops.common.enums.MiningExecutionStatus;
import io.yak.ops.common.enums.MiningTaskStatus;
import io.yak.ops.dao.entity.MiningExecutionPO;
import io.yak.ops.dao.entity.MiningTaskPO;
import io.yak.ops.dao.entity.User;
import io.yak.ops.dao.repository.DataSourceDao;
import io.yak.ops.dao.repository.ScheduleDao;
import io.yak.ops.dao.repository.TaskInstanceDao;
import io.yak.ops.dao.repository.WorkflowDefinitionDao;
import io.yak.ops.dao.repository.mining.MiningExecutionDao;
import io.yak.ops.dao.repository.mining.MiningTaskDao;
import io.yak.ops.service.mining.DataMiningExecutionService;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.core.env.Environment;
import org.springframework.transaction.PlatformTransactionManager;

/** Verifies cancel/rerun orchestration and project/resource boundaries for mining executions. */
class DataMiningServiceImplTest {

    private ProjectService projectService;
    private MiningTaskDao miningTaskDao;
    private MiningExecutionDao miningExecutionDao;
    private DataSourceDao dataSourceDao;
    private ScheduleDao scheduleDao;
    private WorkflowDefinitionDao workflowDefinitionDao;
    private WorkflowDefinitionService workflowDefinitionService;
    private SchedulerService schedulerService;
    private ExecutorService executorService;
    private TaskInstanceService taskInstanceService;
    private TaskInstanceDao taskInstanceDao;
    private DataMiningExecutionService miningExecutionService;
    private DataMiningServiceImpl service;
    private User user;

    @BeforeEach
    void setUp() {
        projectService = mock(ProjectService.class);
        miningTaskDao = mock(MiningTaskDao.class);
        miningExecutionDao = mock(MiningExecutionDao.class);
        dataSourceDao = mock(DataSourceDao.class);
        scheduleDao = mock(ScheduleDao.class);
        workflowDefinitionDao = mock(WorkflowDefinitionDao.class);
        workflowDefinitionService = mock(WorkflowDefinitionService.class);
        schedulerService = mock(SchedulerService.class);
        executorService = mock(ExecutorService.class);
        taskInstanceService = mock(TaskInstanceService.class);
        taskInstanceDao = mock(TaskInstanceDao.class);
        miningExecutionService = mock(DataMiningExecutionService.class);
        service = new DataMiningServiceImpl(projectService, miningTaskDao, miningExecutionDao, dataSourceDao,
                scheduleDao, workflowDefinitionDao, workflowDefinitionService, schedulerService, executorService,
                taskInstanceService, taskInstanceDao, miningExecutionService,
                mock(PlatformTransactionManager.class), mock(Environment.class));
        user = new User();
        user.setId(1);
        user.setUserName("tester");
    }

    @Test
    void cancelRunningExecutionStopsTaskInstance() {
        MiningExecutionPO execution = activeExecution();
        execution.setTaskInstanceId(77);
        execution.setWorkflowInstanceId(88);
        when(miningExecutionDao.queryByExecutionNoAndProjectCode("mn001", 1001L)).thenReturn(execution);

        service.cancelExecution(user, 1001L, "mn001");

        verify(taskInstanceService).stopTask(user, 1001L, 77);
        verify(executorService, never()).controlWorkflowInstance(any(), anyLong(), anyInt(), any());
    }

    @Test
    void cancelBeforeTaskInstanceDispatchStopsWorkflowInstance() {
        MiningExecutionPO execution = activeExecution();
        execution.setTaskInstanceId(null);
        execution.setWorkflowInstanceId(88);
        when(miningExecutionDao.queryByExecutionNoAndProjectCode("mn001", 1001L)).thenReturn(execution);

        service.cancelExecution(user, 1001L, "mn001");

        verify(executorService).controlWorkflowInstance(user, 1001L, 88, ExecuteType.STOP);
        verify(taskInstanceService, never()).stopTask(any(), anyLong(), any());
    }

    @Test
    void cancelRejectsTerminalExecution() {
        MiningExecutionPO execution = activeExecution();
        execution.setStatus(MiningExecutionStatus.SUCCESS);
        when(miningExecutionDao.queryByExecutionNoAndProjectCode("mn001", 1001L)).thenReturn(execution);

        assertThrows(ServiceException.class, () -> service.cancelExecution(user, 1001L, "mn001"));
        verify(taskInstanceService, never()).stopTask(any(), anyLong(), any());
    }

    @Test
    void rerunCreatesNewExecutionAndTriggersHiddenWorkflow() {
        MiningExecutionPO source = activeExecution();
        source.setTaskId(10L);
        source.setTaskName("kmeans_task");
        when(miningExecutionDao.queryByExecutionNoAndProjectCode("mn-old", 1001L)).thenReturn(source);
        MiningTaskPO task = new MiningTaskPO();
        task.setId(10L);
        task.setProjectCode(1001L);
        task.setName("kmeans_task");
        task.setAlgorithmCode("KMEANS");
        task.setWorkflowDefinitionCode(500L);
        task.setWorkerGroup("default");
        task.setTenantCode("default");
        task.setStatus(MiningTaskStatus.ENABLED);
        when(miningTaskDao.queryByIdAndProjectCode(10L, 1001L)).thenReturn(task);
        MiningExecutionPO prepared = activeExecution();
        prepared.setId(6L);
        prepared.setExecutionNo("mn-new");
        prepared.setTaskId(10L);
        prepared.setTaskName("kmeans_task");
        when(miningExecutionService.prepareManualExecution(1001L, 10L, "tester")).thenReturn(prepared);
        when(executorService.triggerWorkflowDefinition(any(WorkflowTriggerRequest.class))).thenReturn(123);
        MiningExecutionPO refreshed = activeExecution();
        refreshed.setId(6L);
        refreshed.setExecutionNo("mn-new");
        refreshed.setTaskId(10L);
        refreshed.setTaskName("kmeans_task");
        when(miningExecutionDao.queryByIdAndProjectCode(6L, 1001L)).thenReturn(refreshed);

        DataMiningExecutionVO result = service.rerunExecution(user, 1001L, "mn-old", "PYTHON");

        assertNotNull(result);
        assertEquals("mn-new", result.getExecutionNo());
        ArgumentCaptor<WorkflowTriggerRequest> captor = ArgumentCaptor.forClass(WorkflowTriggerRequest.class);
        verify(executorService).triggerWorkflowDefinition(captor.capture());
        assertEquals(500L, captor.getValue().getWorkflowDefinitionCode());
        assertTrue(captor.getValue().getStartParamList().contains("mn-new"));
        verify(miningExecutionService).markWorkflowInstance(6L, 1001L, 123);
    }

    @Test
    void rerunRejectsUnsupportedEngineBeforePreparingExecution() {
        MiningExecutionPO source = activeExecution();
        when(miningExecutionDao.queryByExecutionNoAndProjectCode("mn-old", 1001L)).thenReturn(source);

        assertThrows(ServiceException.class,
                () -> service.rerunExecution(user, 1001L, "mn-old", "SPARK"));
        verify(miningExecutionService, never()).prepareManualExecution(anyLong(), anyLong(), anyString());
    }

    @Test
    void rerunRejectsUnknownSourceExecution() {
        when(miningExecutionDao.queryByExecutionNoAndProjectCode("mn-missing", 1001L)).thenReturn(null);
        assertThrows(ServiceException.class,
                () -> service.rerunExecution(user, 1001L, "mn-missing", null));
    }

    private MiningExecutionPO activeExecution() {
        MiningExecutionPO execution = new MiningExecutionPO();
        execution.setId(5L);
        execution.setProjectCode(1001L);
        execution.setExecutionNo("mn001");
        execution.setTaskId(10L);
        execution.setTaskName("kmeans_task");
        execution.setAlgorithmCode("KMEANS");
        execution.setEngineType("PYTHON");
        execution.setStatus(MiningExecutionStatus.RUNNING);
        return execution;
    }
}
