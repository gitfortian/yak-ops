package io.yak.ops.dao.repository.mining;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.yak.ops.common.enums.MiningExecutionStatus;
import io.yak.ops.common.enums.MiningTaskStatus;
import io.yak.ops.common.enums.MiningTriggerType;
import io.yak.ops.dao.BaseDaoTest;
import io.yak.ops.dao.entity.MiningExecutionPO;
import io.yak.ops.dao.entity.MiningTaskPO;

import java.util.Date;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;

class MiningDaoTest extends BaseDaoTest {

    @Autowired
    private MiningTaskDao miningTaskDao;

    @Autowired
    private MiningExecutionDao miningExecutionDao;

    @Test
    void taskCrudAndProjectIsolation() {
        MiningTaskPO task = newTask(100L, "kmeans_task");
        miningTaskDao.insert(task);
        assertNotNull(task.getId());

        assertNotNull(miningTaskDao.queryByIdAndProjectCode(task.getId(), 100L));
        assertNull(miningTaskDao.queryByIdAndProjectCode(task.getId(), 200L));
        assertNotNull(miningTaskDao.queryByName(100L, "kmeans_task", null));
        assertNull(miningTaskDao.queryByName(200L, "kmeans_task", null));

        IPage<MiningTaskPO> page = miningTaskDao.queryPage(new Page<>(1, 10), 100L, "%kmeans%", "KMEANS",
                "ENABLED");
        assertEquals(1, page.getTotal());
        assertEquals("kmeans_task", page.getRecords().get(0).getName());

        task.setName("kmeans_task_renamed");
        task.setRevision(2);
        assertTrue(miningTaskDao.updateById(task));
        assertEquals("kmeans_task_renamed",
                miningTaskDao.queryByIdAndProjectCode(task.getId(), 100L).getName());

        assertTrue(miningTaskDao.updateLastExecution(task.getId(), 100L, "mn001", "RUNNING",
                new Date(), new Date()));
        assertEquals("mn001", miningTaskDao.queryByIdAndProjectCode(task.getId(), 100L).getLastExecutionNo());

        assertFalse(miningTaskDao.deleteByIdAndProjectCode(task.getId(), 200L));
        assertTrue(miningTaskDao.deleteByIdAndProjectCode(task.getId(), 100L));
    }

    @Test
    void executionSnapshotQueryAndStateHelpers() {
        MiningTaskPO task = newTask(300L, "apriori_task");
        miningTaskDao.insert(task);

        MiningExecutionPO execution = newExecution(task, 300L, "mn20250101001");
        miningExecutionDao.insert(execution);
        assertNotNull(execution.getId());

        MiningExecutionPO loaded = miningExecutionDao.queryByExecutionNoAndProjectCode("mn20250101001", 300L);
        assertNotNull(loaded);
        assertEquals(MiningExecutionStatus.PENDING, loaded.getStatus());
        assertEquals(MiningTriggerType.MANUAL, loaded.getTriggerType());
        assertEquals("{\"plan\":\"snapshot\"}",
                miningExecutionDao.queryParamsJsonByExecutionNo("mn20250101001", 300L));
        assertNull(miningExecutionDao.queryByExecutionNoAndProjectCode("mn20250101001", 400L));

        assertTrue(miningExecutionDao.existsActiveByTaskId(300L, task.getId()));
        assertNotNull(miningExecutionDao.queryActiveByTaskId(300L, task.getId()));

        assertTrue(miningExecutionDao.updateWorkflowInstanceId(execution.getId(), 300L, 999, new Date()));
        assertEquals(999,
                miningExecutionDao.queryByIdAndProjectCode(execution.getId(), 300L).getWorkflowInstanceId());

        assertTrue(miningExecutionDao.markTriggerFailed(execution.getId(), 300L, new Date(), 10L,
                "trigger failed", new Date()));
        MiningExecutionPO failed = miningExecutionDao.queryByIdAndProjectCode(execution.getId(), 300L);
        assertEquals(MiningExecutionStatus.FAILED, failed.getStatus());
        assertEquals("INTERNAL_ERROR", failed.getErrorCode());
        assertFalse(miningExecutionDao.existsActiveByTaskId(300L, task.getId()));
    }

    private MiningTaskPO newTask(long projectCode, String name) {
        Date now = new Date();
        MiningTaskPO task = new MiningTaskPO();
        task.setProjectCode(projectCode);
        task.setName(name);
        task.setAlgorithmCode("KMEANS");
        task.setEngineType("PYTHON");
        task.setInputConfig("{\"datasourceId\":1,\"table\":\"source\"}");
        task.setParamsJson("{\"k\":3}");
        task.setOutputConfig("{\"datasourceId\":2,\"tables\":{\"RESULT\":\"out\"}}");
        task.setWorkflowDefinitionCode(0L);
        task.setWorkerGroup("default");
        task.setTenantCode("default");
        task.setStatus(MiningTaskStatus.ENABLED);
        task.setRevision(1);
        task.setCreatedBy("tester");
        task.setUpdatedBy("tester");
        task.setCreateTime(now);
        task.setUpdateTime(now);
        return task;
    }

    private MiningExecutionPO newExecution(MiningTaskPO task, long projectCode, String executionNo) {
        Date now = new Date();
        MiningExecutionPO execution = new MiningExecutionPO();
        execution.setProjectCode(projectCode);
        execution.setExecutionNo(executionNo);
        execution.setTaskId(task.getId());
        execution.setTaskName(task.getName());
        execution.setAlgorithmCode(task.getAlgorithmCode());
        execution.setEngineType("PYTHON");
        execution.setPlanVersion(1);
        execution.setTriggerType(MiningTriggerType.MANUAL);
        execution.setStatus(MiningExecutionStatus.PENDING);
        execution.setParamsJson("{\"plan\":\"snapshot\"}");
        execution.setOperatorName("tester");
        execution.setCreateTime(now);
        execution.setUpdateTime(now);
        return execution;
    }
}
