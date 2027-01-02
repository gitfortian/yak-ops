package io.yak.ops.dao.repository.mining;

import io.yak.ops.dao.entity.MiningExecutionPO;
import io.yak.ops.dao.repository.IDao;

import java.util.Date;
import java.util.List;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;

public interface MiningExecutionDao extends IDao<MiningExecutionPO> {

    IPage<MiningExecutionPO> queryPage(Page<MiningExecutionPO> page, long projectCode, Long taskId,
                                       String algorithmCode, String status, Date startTime, Date endTime);

    MiningExecutionPO queryByIdAndProjectCode(long id, long projectCode);

    MiningExecutionPO queryByIdAndProjectCodeForUpdate(long id, long projectCode);

    MiningExecutionPO queryByExecutionNoAndProjectCode(String executionNo, long projectCode);

    MiningExecutionPO queryByTaskInstanceIdAndProjectCode(int taskInstanceId, long projectCode);

    String queryParamsJsonByExecutionNo(String executionNo, long projectCode);

    MiningExecutionPO queryActiveByTaskId(long projectCode, long taskId);

    boolean existsActiveByTaskId(long projectCode, long taskId);

    boolean updateWorkflowInstanceId(long id, long projectCode, int workflowInstanceId, Date updateTime);

    boolean markTriggerFailed(long id, long projectCode, Date finishedAt, long durationMs,
                              String errorMessage, Date updateTime);

    List<MiningExecutionPO> queryRecentByTaskId(long projectCode, long taskId, int limit);
}
