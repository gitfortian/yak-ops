package io.yak.ops.api.audit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.yak.ops.api.audit.enums.AuditType;
import io.yak.ops.api.audit.operator.impl.DataMiningExecutionAuditOperatorImpl;
import io.yak.ops.dao.entity.AuditLog;
import io.yak.ops.dao.entity.MiningExecutionPO;
import io.yak.ops.dao.repository.mining.MiningExecutionDao;

import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

/** Verifies execution audits identify both the task and execution number without parameters. */
class DataMiningExecutionAuditOperatorImplTest {

    @Test
    void resolvesExecutionNumberAndTaskIdentity() {
        MiningExecutionDao executionDao = mock(MiningExecutionDao.class);
        MiningExecutionPO execution = new MiningExecutionPO();
        execution.setTaskId(10L);
        execution.setTaskName("kmeans_task");
        execution.setExecutionNo("mn-123");
        when(executionDao.queryByExecutionNoAndProjectCode("mn-123", 1001L)).thenReturn(execution);
        DataMiningExecutionAuditOperatorImpl operator = new DataMiningExecutionAuditOperatorImpl();
        ReflectionTestUtils.setField(operator, "miningExecutionDao", executionDao);
        List<AuditLog> auditLogs = new ArrayList<>();
        AuditLog auditLog = new AuditLog();
        auditLog.setModelType("DataMining");
        auditLog.setOperationType("Stop");
        auditLog.setCreateTime(new Date());
        auditLogs.add(auditLog);
        Map<String, Object> params = new HashMap<>();
        params.put("executionNo", "mn-123");
        params.put("projectCode", 1001L);
        params.put("schedule", "{\"crontab\":\"0 0 3 * * ? *\"}");

        operator.setRequestParam(AuditType.DATA_MINING_EXECUTION_CANCEL, auditLogs, params);

        assertEquals(10L, auditLog.getModelId());
        assertEquals("kmeans_task [mn-123]", auditLog.getModelName());
        assertEquals(null, auditLog.getDetail());
    }

    @Test
    void recordsExecutionNumberWhenExecutionIsNotFound() {
        MiningExecutionDao executionDao = mock(MiningExecutionDao.class);
        when(executionDao.queryByExecutionNoAndProjectCode("mn-missing", 1001L)).thenReturn(null);
        DataMiningExecutionAuditOperatorImpl operator = new DataMiningExecutionAuditOperatorImpl();
        ReflectionTestUtils.setField(operator, "miningExecutionDao", executionDao);
        List<AuditLog> auditLogs = new ArrayList<>();
        auditLogs.add(new AuditLog());
        Map<String, Object> params = new HashMap<>();
        params.put("executionNo", "mn-missing");
        params.put("projectCode", 1001L);

        operator.setRequestParam(AuditType.DATA_MINING_EXECUTION_RERUN, auditLogs, params);

        assertEquals(null, auditLogs.get(0).getModelId());
        assertEquals("mn-missing", auditLogs.get(0).getModelName());
    }
}
