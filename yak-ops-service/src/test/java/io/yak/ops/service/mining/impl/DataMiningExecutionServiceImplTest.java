package io.yak.ops.service.mining.impl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.yak.ops.common.enums.MiningExecutionStatus;
import io.yak.ops.common.enums.MiningTaskStatus;
import io.yak.ops.common.enums.MiningTriggerType;
import io.yak.ops.dao.entity.DataSource;
import io.yak.ops.dao.entity.MiningExecutionPO;
import io.yak.ops.dao.entity.MiningTaskPO;
import io.yak.ops.dao.repository.DataSourceDao;
import io.yak.ops.dao.repository.mining.MiningExecutionDao;
import io.yak.ops.dao.repository.mining.MiningTaskDao;
import io.yak.ops.spi.enums.DbType;

import java.util.Date;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.core.env.Environment;

@ExtendWith(MockitoExtension.class)
class DataMiningExecutionServiceImplTest {

    @Mock
    private MiningTaskDao miningTaskDao;
    @Mock
    private MiningExecutionDao miningExecutionDao;
    @Mock
    private DataSourceDao dataSourceDao;
    @Mock
    private Environment environment;

    @InjectMocks
    private DataMiningExecutionServiceImpl service;

    @Test
    void preparesManualExecutionWithFrozenPlanSnapshot() {
        MiningTaskPO task = task(1001L, 10L, "kmeans_task");
        when(miningTaskDao.queryByIdAndProjectCodeForUpdate(10L, 1001L)).thenReturn(task);
        when(miningExecutionDao.existsActiveByTaskId(1001L, 10L)).thenReturn(false);
        when(dataSourceDao.queryById(1)).thenReturn(datasource(1, 1001L));
        when(dataSourceDao.queryById(2)).thenReturn(datasource(2, 1001L));

        MiningExecutionPO execution = service.prepareManualExecution(1001L, 10L, "tester");

        assertNotNull(execution.getExecutionNo());
        assertEquals(MiningExecutionStatus.PENDING, execution.getStatus());
        assertEquals(MiningTriggerType.MANUAL, execution.getTriggerType());
        assertEquals("KMEANS", execution.getAlgorithmCode());
        assertEquals("PYTHON", execution.getEngineType());
        assertEquals("kmeans_task", execution.getTaskName());
        assertNotNull(execution.getParamsJson());
        assertTrue(execution.getParamsJson().contains("\"miningTaskId\":10"));
        assertTrue(execution.getParamsJson().contains("\"executionNo\":\"" + execution.getExecutionNo() + "\""));
        assertTrue(execution.getParamsJson().contains("\"algorithmCode\":\"KMEANS\""));
        assertTrue(execution.getParamsJson().contains("\"fieldRoles\""));
        assertTrue(execution.getParamsJson().contains("\"RESULT\":\"out_kmeans\""));
        assertTrue(execution.getParamsJson().contains("\"maxRows\":100000"));
        ArgumentCaptor<MiningExecutionPO> captor = ArgumentCaptor.forClass(MiningExecutionPO.class);
        verify(miningExecutionDao).insert(captor.capture());
        assertEquals(execution.getExecutionNo(), captor.getValue().getExecutionNo());
    }

    @Test
    void manualRunRejectsWhenActiveExecutionExists() {
        when(miningTaskDao.queryByIdAndProjectCodeForUpdate(10L, 1001L))
                .thenReturn(task(1001L, 10L, "kmeans_task"));
        when(miningExecutionDao.existsActiveByTaskId(1001L, 10L)).thenReturn(true);
        assertThrows(IllegalStateException.class, () -> service.prepareManualExecution(1001L, 10L, "tester"));
        verify(miningExecutionDao, never()).insert(any());
    }

    @Test
    void rejectsCrossProjectDatasource() {
        when(miningTaskDao.queryByIdAndProjectCodeForUpdate(10L, 1001L))
                .thenReturn(task(1001L, 10L, "kmeans_task"));
        when(miningExecutionDao.existsActiveByTaskId(1001L, 10L)).thenReturn(false);
        when(dataSourceDao.queryById(1)).thenReturn(datasource(1, 9999L));
        assertThrows(IllegalStateException.class, () -> service.prepareManualExecution(1001L, 10L, "tester"));
        verify(miningExecutionDao, never()).insert(any());
    }

    @Test
    void workflowExecutionReturnsExistingActiveExecutionForTaskInstance() {
        MiningExecutionPO existing = new MiningExecutionPO();
        existing.setExecutionNo("mn-existing");
        existing.setStatus(MiningExecutionStatus.RUNNING);
        when(miningTaskDao.queryByIdAndProjectCodeForUpdate(10L, 1001L))
                .thenReturn(task(1001L, 10L, "kmeans_task"));
        when(miningExecutionDao.queryByTaskInstanceIdAndProjectCode(77, 1001L)).thenReturn(existing);
        MiningExecutionPO result = service.prepareWorkflowTaskExecution(1001L, 10L, 500L, 600L,
                88, 77, new Date(), "workflow", MiningTriggerType.WORKFLOW_TASK);
        assertEquals("mn-existing", result.getExecutionNo());
        verify(miningExecutionDao, never()).insert(any());
    }

    @Test
    void scheduledWorkflowExecutionRecordsScheduleTriggerType() {
        MiningTaskPO task = task(1001L, 10L, "kmeans_task");
        when(miningTaskDao.queryByIdAndProjectCodeForUpdate(10L, 1001L)).thenReturn(task);
        when(miningExecutionDao.queryByTaskInstanceIdAndProjectCode(78, 1001L)).thenReturn(null);
        when(dataSourceDao.queryById(1)).thenReturn(datasource(1, 1001L));
        when(dataSourceDao.queryById(2)).thenReturn(datasource(2, 1001L));

        MiningExecutionPO result = service.prepareWorkflowTaskExecution(1001L, 10L, 500L, 600L,
                88, 78, new Date(), "scheduler", MiningTriggerType.SCHEDULE);

        assertEquals(MiningTriggerType.SCHEDULE, result.getTriggerType());
        assertEquals("scheduler", result.getOperatorName());
        verify(miningExecutionDao).insert(any());
    }

    @Test
    void workflowExecutionRejectsTaskOutsideProject() {
        when(miningTaskDao.queryByIdAndProjectCodeForUpdate(10L, 1001L)).thenReturn(null);
        assertThrows(IllegalArgumentException.class,
                () -> service.prepareWorkflowTaskExecution(1001L, 10L, 500L, 600L, 88, 77,
                        new Date(), "workflow", MiningTriggerType.WORKFLOW_TASK));
        verify(miningExecutionDao, never()).insert(any());
    }

    @Test
    void markTriggerFailedDelegatesToDao() {
        MiningExecutionPO existing = new MiningExecutionPO();
        existing.setCreateTime(new Date());
        when(miningExecutionDao.queryByIdAndProjectCode(5L, 1001L)).thenReturn(existing);
        service.markTriggerFailed(5L, 1001L, "trigger error");
        verify(miningExecutionDao).markTriggerFailed(
                org.mockito.ArgumentMatchers.eq(5L),
                org.mockito.ArgumentMatchers.eq(1001L),
                any(Date.class),
                org.mockito.ArgumentMatchers.anyLong(),
                org.mockito.ArgumentMatchers.contains("trigger error"),
                any(Date.class));
    }

    private MiningTaskPO task(long projectCode, long id, String name) {
        MiningTaskPO task = new MiningTaskPO();
        task.setId(id);
        task.setProjectCode(projectCode);
        task.setName(name);
        task.setAlgorithmCode("KMEANS");
        task.setEngineType("PYTHON");
        task.setWorkflowDefinitionCode(500L);
        task.setWorkerGroup("default");
        task.setTenantCode("default");
        task.setStatus(MiningTaskStatus.ENABLED);
        task.setRevision(1);
        task.setInputConfig("{\"datasourceId\":1,\"database\":\"public\",\"table\":\"source\","
                + "\"fieldRoles\":{\"key\":[\"id\"],\"features\":[\"x1\",\"x2\"]}}");
        task.setParamsJson("{\"k\":2,\"standardize\":true}");
        task.setOutputConfig("{\"datasourceId\":2,\"database\":\"public\",\"tables\":{\"RESULT\":\"out_kmeans\"},"
                + "\"writeMode\":\"OVERWRITE\"}");
        return task;
    }

    private DataSource datasource(int id, long projectCode) {
        DataSource dataSource = new DataSource();
        dataSource.setId(id);
        dataSource.setProjectCode(projectCode);
        dataSource.setType(DbType.H2);
        dataSource.setConnectionParams("{}");
        return dataSource;
    }
}
