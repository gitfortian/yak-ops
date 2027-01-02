package io.yak.ops.dao.repository.impl.mining;

import io.yak.ops.common.enums.MiningExecutionStatus;
import io.yak.ops.dao.entity.MiningExecutionPO;
import io.yak.ops.dao.mapper.MiningExecutionMapper;
import io.yak.ops.dao.repository.BaseDao;
import io.yak.ops.dao.repository.mining.MiningExecutionDao;

import org.apache.commons.lang3.StringUtils;

import java.util.Date;
import java.util.List;

import org.springframework.stereotype.Repository;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;

import lombok.NonNull;

@Repository
public class MiningExecutionDaoImpl extends BaseDao<MiningExecutionPO, MiningExecutionMapper>
        implements
            MiningExecutionDao {

    public MiningExecutionDaoImpl(@NonNull MiningExecutionMapper mapper) {
        super(mapper);
    }

    @Override
    public IPage<MiningExecutionPO> queryPage(Page<MiningExecutionPO> page, long projectCode, Long taskId,
                                              String algorithmCode, String status, Date startTime, Date endTime) {
        QueryWrapper<MiningExecutionPO> wrapper = new QueryWrapper<>();
        wrapper.eq("project_code", projectCode);
        if (taskId != null) {
            wrapper.eq("task_id", taskId);
        }
        if (StringUtils.isNotBlank(algorithmCode)) {
            wrapper.eq("algorithm_code", algorithmCode.trim().toUpperCase());
        }
        if (StringUtils.isNotBlank(status)) {
            wrapper.eq("status", status.trim().toUpperCase());
        }
        if (startTime != null) {
            wrapper.ge("create_time", startTime);
        }
        if (endTime != null) {
            wrapper.le("create_time", endTime);
        }
        wrapper.orderByDesc("create_time", "id");
        return mybatisMapper.selectPage(page, wrapper);
    }

    @Override
    public MiningExecutionPO queryByIdAndProjectCode(long id, long projectCode) {
        return mybatisMapper.selectOne(new QueryWrapper<MiningExecutionPO>()
                .eq("id", id).eq("project_code", projectCode));
    }

    @Override
    public MiningExecutionPO queryByIdAndProjectCodeForUpdate(long id, long projectCode) {
        return mybatisMapper.queryByIdAndProjectCodeForUpdate(id, projectCode);
    }

    @Override
    public MiningExecutionPO queryByExecutionNoAndProjectCode(String executionNo, long projectCode) {
        return mybatisMapper.queryByExecutionNoAndProjectCode(executionNo, projectCode);
    }

    @Override
    public MiningExecutionPO queryByTaskInstanceIdAndProjectCode(int taskInstanceId, long projectCode) {
        return mybatisMapper.queryByTaskInstanceIdAndProjectCode(taskInstanceId, projectCode);
    }

    @Override
    public String queryParamsJsonByExecutionNo(String executionNo, long projectCode) {
        return mybatisMapper.queryParamsJsonByExecutionNo(executionNo, projectCode);
    }

    @Override
    public MiningExecutionPO queryActiveByTaskId(long projectCode, long taskId) {
        return mybatisMapper.selectOne(new QueryWrapper<MiningExecutionPO>()
                .eq("project_code", projectCode)
                .eq("task_id", taskId)
                .in("status", MiningExecutionStatus.PENDING.name(), MiningExecutionStatus.RUNNING.name())
                .orderByDesc("id")
                .last("LIMIT 1"));
    }

    @Override
    public boolean existsActiveByTaskId(long projectCode, long taskId) {
        return mybatisMapper.selectCount(new QueryWrapper<MiningExecutionPO>()
                .eq("project_code", projectCode)
                .eq("task_id", taskId)
                .in("status", MiningExecutionStatus.PENDING.name(), MiningExecutionStatus.RUNNING.name())) > 0;
    }

    @Override
    public boolean updateWorkflowInstanceId(long id, long projectCode, int workflowInstanceId, Date updateTime) {
        return mybatisMapper.updateWorkflowInstanceId(id, projectCode, workflowInstanceId, updateTime) > 0;
    }

    @Override
    public boolean markTriggerFailed(long id, long projectCode, Date finishedAt, long durationMs,
                                     String errorMessage, Date updateTime) {
        return mybatisMapper.markTriggerFailed(id, projectCode, finishedAt, durationMs, errorMessage,
                updateTime) > 0;
    }

    @Override
    public List<MiningExecutionPO> queryRecentByTaskId(long projectCode, long taskId, int limit) {
        int safeLimit = limit <= 0 ? 10 : Math.min(limit, 100);
        return mybatisMapper.selectList(new QueryWrapper<MiningExecutionPO>()
                .eq("project_code", projectCode)
                .eq("task_id", taskId)
                .orderByDesc("create_time", "id")
                .last("LIMIT " + safeLimit));
    }
}
