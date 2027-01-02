package io.yak.ops.dao.repository.impl.mining;

import io.yak.ops.dao.entity.MiningTaskPO;
import io.yak.ops.dao.mapper.MiningTaskMapper;
import io.yak.ops.dao.repository.BaseDao;
import io.yak.ops.dao.repository.mining.MiningTaskDao;

import org.apache.commons.lang3.StringUtils;

import java.util.Date;
import java.util.List;

import org.springframework.stereotype.Repository;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;

import lombok.NonNull;

@Repository
public class MiningTaskDaoImpl extends BaseDao<MiningTaskPO, MiningTaskMapper> implements MiningTaskDao {

    public MiningTaskDaoImpl(@NonNull MiningTaskMapper mapper) {
        super(mapper);
    }

    @Override
    public IPage<MiningTaskPO> queryPage(Page<MiningTaskPO> page, long projectCode, String keywordLike,
                                         String algorithmCode, String status) {
        QueryWrapper<MiningTaskPO> wrapper = new QueryWrapper<>();
        wrapper.eq("project_code", projectCode);
        if (StringUtils.isNotBlank(keywordLike)) {
            wrapper.apply("LOWER(name) LIKE {0}", keywordLike);
        }
        if (StringUtils.isNotBlank(algorithmCode)) {
            wrapper.eq("algorithm_code", algorithmCode.trim().toUpperCase());
        }
        if (StringUtils.isNotBlank(status)) {
            wrapper.eq("status", status.trim().toUpperCase());
        }
        wrapper.orderByDesc("update_time", "id");
        return mybatisMapper.selectPage(page, wrapper);
    }

    @Override
    public MiningTaskPO queryByIdAndProjectCode(long id, long projectCode) {
        return mybatisMapper.selectOne(new QueryWrapper<MiningTaskPO>()
                .eq("id", id).eq("project_code", projectCode));
    }

    @Override
    public MiningTaskPO queryByIdAndProjectCodeForUpdate(long id, long projectCode) {
        return mybatisMapper.queryByIdAndProjectCodeForUpdate(id, projectCode);
    }

    @Override
    public MiningTaskPO queryByName(long projectCode, String name, Long excludeId) {
        QueryWrapper<MiningTaskPO> wrapper = new QueryWrapper<>();
        wrapper.eq("project_code", projectCode).eq("name", name);
        if (excludeId != null) {
            wrapper.ne("id", excludeId);
        }
        return mybatisMapper.selectOne(wrapper.last("LIMIT 1"));
    }

    @Override
    public MiningTaskPO queryByWorkflowDefinitionCode(long projectCode, long workflowDefinitionCode) {
        return mybatisMapper.selectOne(new QueryWrapper<MiningTaskPO>()
                .eq("project_code", projectCode)
                .eq("workflow_definition_code", workflowDefinitionCode)
                .last("LIMIT 1"));
    }

    @Override
    public List<MiningTaskPO> queryByProjectCode(long projectCode) {
        return mybatisMapper.selectList(new QueryWrapper<MiningTaskPO>()
                .eq("project_code", projectCode));
    }

    @Override
    public boolean deleteByIdAndProjectCode(long id, long projectCode) {
        return mybatisMapper.delete(new QueryWrapper<MiningTaskPO>()
                .eq("id", id).eq("project_code", projectCode)) > 0;
    }

    @Override
    public boolean updateLastExecution(long id, long projectCode, String executionNo, String status,
                                       Date runTime, Date updateTime) {
        return mybatisMapper.updateLastExecution(id, projectCode, executionNo, status, runTime, updateTime) > 0;
    }
}
