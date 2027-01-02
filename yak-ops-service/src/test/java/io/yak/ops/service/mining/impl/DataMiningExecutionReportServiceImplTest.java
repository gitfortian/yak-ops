package io.yak.ops.service.mining.impl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.yak.ops.common.enums.MiningExecutionStatus;
import io.yak.ops.dao.entity.MiningExecutionPO;
import io.yak.ops.dao.entity.TaskInstance;
import io.yak.ops.dao.repository.TaskInstanceDao;
import io.yak.ops.dao.repository.mining.MiningExecutionDao;
import io.yak.ops.dao.repository.mining.MiningTaskDao;
import io.yak.ops.extract.master.transportor.DataMiningReportAck;
import io.yak.ops.extract.master.transportor.DataMiningReportRequest;

import java.util.Date;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class DataMiningExecutionReportServiceImplTest {

    @Mock
    private MiningExecutionDao miningExecutionDao;
    @Mock
    private MiningTaskDao miningTaskDao;
    @Mock
    private TaskInstanceDao taskInstanceDao;

    @InjectMocks
    private DataMiningExecutionReportServiceImpl service;

    @Test
    void rejectsWrongTaskTypeOrCrossProjectReport() {
        when(taskInstanceDao.queryByIdForUpdate(9)).thenReturn(taskInstance(1001L, "DATA_QUALITY"));
        DataMiningReportAck ack = service.acceptReport(startRequest());
        assertFalse(ack.isAccepted());

        when(taskInstanceDao.queryByIdForUpdate(9)).thenReturn(taskInstance(2002L, "DATA_MINING"));
        DataMiningReportAck crossProject = service.acceptReport(startRequest());
        assertFalse(crossProject.isAccepted());
    }

    @Test
    void acceptsStartAndFinalAndUpdatesTaskProjection() {
        TaskInstance taskInstance = taskInstance(1001L, "DATA_MINING");
        when(taskInstanceDao.queryByIdForUpdate(9)).thenReturn(taskInstance);
        MiningExecutionPO execution = execution();
        when(miningExecutionDao.queryByExecutionNoAndProjectCode("mn001", 1001L)).thenReturn(execution);

        DataMiningReportAck start = service.acceptReport(startRequest());
        assertTrue(start.isAccepted());
        assertEquals(MiningExecutionStatus.RUNNING, execution.getStatus());
        assertEquals(Integer.valueOf(9), execution.getTaskInstanceId());
        assertEquals(Integer.valueOf(88), execution.getWorkflowInstanceId());
        verify(miningTaskDao).updateLastExecution(eq(10L), eq(1001L), eq("mn001"), eq("RUNNING"),
                any(Date.class), any(Date.class));

        DataMiningReportRequest finalRequest = startRequest().toBuilder()
                .reportType("FINAL")
                .finishedAt(System.currentTimeMillis())
                .durationMs(1200L)
                .inputRows(20L)
                .outputRows(20L)
                .featureCount(2)
                .peakMemoryMb(64L)
                .engineVersion("1.0.0")
                .resultSummaryJson("{\"summary\":{\"k\":2}}")
                .build();
        DataMiningReportAck finalAck = service.acceptReport(finalRequest);
        assertTrue(finalAck.isAccepted());
        ArgumentCaptor<MiningExecutionPO> captor = ArgumentCaptor.forClass(MiningExecutionPO.class);
        verify(miningExecutionDao, org.mockito.Mockito.times(2)).updateById(captor.capture());
        MiningExecutionPO saved = captor.getAllValues().get(1);
        assertEquals(MiningExecutionStatus.SUCCESS, saved.getStatus());
        assertNull(saved.getErrorCode());
        assertEquals(Long.valueOf(20L), saved.getInputRows());
        assertEquals("{\"summary\":{\"k\":2}}", saved.getResultSummaryJson());
        verify(miningTaskDao).updateLastExecution(eq(10L), eq(1001L), eq("mn001"), eq("SUCCESS"),
                any(Date.class), any(Date.class));

        DataMiningReportAck duplicate = service.acceptReport(finalRequest);
        assertTrue(duplicate.isAccepted());
        assertEquals("FINAL_ALREADY_ACCEPTED", duplicate.getResult());
    }

    @Test
    void failureAndCancelMapToTerminalStatuses() {
        TaskInstance taskInstance = taskInstance(1001L, "DATA_MINING");
        when(taskInstanceDao.queryByIdForUpdate(9)).thenReturn(taskInstance);
        MiningExecutionPO failedExecution = execution();
        when(miningExecutionDao.queryByExecutionNoAndProjectCode("mn001", 1001L)).thenReturn(failedExecution);
        DataMiningReportAck failed = service.acceptReport(startRequest().toBuilder()
                .reportType("FINAL")
                .errorCode("RESOURCE_MEMORY")
                .workerErrorMessage("memory exceeded")
                .build());
        assertTrue(failed.isAccepted());
        assertEquals(MiningExecutionStatus.FAILED, failedExecution.getStatus());
        assertEquals("RESOURCE_MEMORY", failedExecution.getErrorCode());
        verify(miningExecutionDao, never()).markTriggerFailed(anyLong(), anyLong(), any(Date.class), anyLong(),
                anyString(), any(Date.class));

        MiningExecutionPO canceledExecution = execution();
        when(miningExecutionDao.queryByExecutionNoAndProjectCode("mn001", 1001L)).thenReturn(canceledExecution);
        DataMiningReportAck canceled = service.acceptReport(startRequest().toBuilder()
                .reportType("FINAL")
                .canceled(true)
                .build());
        assertTrue(canceled.isAccepted());
        assertEquals(MiningExecutionStatus.CANCELED, canceledExecution.getStatus());
        assertEquals("CANCELED", canceledExecution.getErrorCode());
    }

    @Test
    void rejectsInvalidProtocolAndUnknownExecution() {
        DataMiningReportRequest invalid = startRequest().toBuilder().protocolVersion(2).build();
        assertFalse(service.acceptReport(invalid).isAccepted());

        when(taskInstanceDao.queryByIdForUpdate(9)).thenReturn(taskInstance(1001L, "DATA_MINING"));
        when(miningExecutionDao.queryByExecutionNoAndProjectCode("mn001", 1001L)).thenReturn(null);
        assertFalse(service.acceptReport(startRequest()).isAccepted());
    }

    @Test
    void outOfOrderFinalThenStartKeepsTerminalFinalAndIgnoresLateStart() {
        when(taskInstanceDao.queryByIdForUpdate(9)).thenReturn(taskInstance(1001L, "DATA_MINING"));
        MiningExecutionPO execution = execution();
        when(miningExecutionDao.queryByExecutionNoAndProjectCode("mn001", 1001L)).thenReturn(execution);

        DataMiningReportAck finalAck = service.acceptReport(startRequest().toBuilder()
                .reportType("FINAL")
                .finishedAt(System.currentTimeMillis())
                .durationMs(500L)
                .build());
        assertTrue(finalAck.isAccepted());
        assertEquals(MiningExecutionStatus.SUCCESS, execution.getStatus());

        DataMiningReportAck lateStart = service.acceptReport(startRequest());
        assertTrue(lateStart.isAccepted());
        assertEquals("DUPLICATE", lateStart.getResult());
        assertEquals(MiningExecutionStatus.SUCCESS, execution.getStatus());
        verify(miningExecutionDao, org.mockito.Mockito.times(1)).updateById(any());
    }

    @Test
    void oversizedResultSummaryIsReplacedWithTruncatedMarker() {
        when(taskInstanceDao.queryByIdForUpdate(9)).thenReturn(taskInstance(1001L, "DATA_MINING"));
        MiningExecutionPO execution = execution();
        when(miningExecutionDao.queryByExecutionNoAndProjectCode("mn001", 1001L)).thenReturn(execution);
        String hugeSummary = "{\"summary\":\"" + "x".repeat(70000) + "\"}";

        DataMiningReportAck ack = service.acceptReport(startRequest().toBuilder()
                .reportType("FINAL")
                .resultSummaryJson(hugeSummary)
                .build());

        assertTrue(ack.isAccepted());
        assertTrue(execution.getResultSummaryJson().contains("\"truncated\":true"));
        assertTrue(execution.getResultSummaryJson().contains("\"originalLength\":" + hugeSummary.length()));
        assertTrue(execution.getResultSummaryJson().length() < 200);
    }

    @Test
    void failedFinalRetryIsIdempotent() {
        when(taskInstanceDao.queryByIdForUpdate(9)).thenReturn(taskInstance(1001L, "DATA_MINING"));
        MiningExecutionPO execution = execution();
        when(miningExecutionDao.queryByExecutionNoAndProjectCode("mn001", 1001L)).thenReturn(execution);
        DataMiningReportRequest failed = startRequest().toBuilder()
                .reportType("FINAL")
                .errorCode("TIMEOUT")
                .workerErrorMessage("timed out")
                .build();
        assertTrue(service.acceptReport(failed).isAccepted());
        assertEquals(MiningExecutionStatus.FAILED, execution.getStatus());

        DataMiningReportAck retry = service.acceptReport(failed);
        assertTrue(retry.isAccepted());
        assertEquals("FINAL_ALREADY_ACCEPTED", retry.getResult());
        verify(miningExecutionDao, org.mockito.Mockito.times(1)).updateById(any());
    }

    private DataMiningReportRequest startRequest() {
        return DataMiningReportRequest.builder()
                .protocolVersion(1)
                .reportType("START")
                .executionNo("mn001")
                .taskInstanceId(9)
                .projectCode(1001L)
                .taskId(10L)
                .workflowInstanceId(88)
                .startedAt(System.currentTimeMillis())
                .build();
    }

    private TaskInstance taskInstance(long projectCode, String taskType) {
        TaskInstance taskInstance = new TaskInstance();
        taskInstance.setId(9);
        taskInstance.setProjectCode(projectCode);
        taskInstance.setTaskType(taskType);
        taskInstance.setWorkflowInstanceId(88);
        return taskInstance;
    }

    private MiningExecutionPO execution() {
        MiningExecutionPO execution = new MiningExecutionPO();
        execution.setId(1L);
        execution.setProjectCode(1001L);
        execution.setExecutionNo("mn001");
        execution.setTaskId(10L);
        execution.setTaskName("kmeans_task");
        execution.setAlgorithmCode("KMEANS");
        execution.setEngineType("PYTHON");
        execution.setStatus(MiningExecutionStatus.PENDING);
        execution.setOperatorName("tester");
        execution.setCreateTime(new Date());
        execution.setUpdateTime(new Date());
        return execution;
    }
}
