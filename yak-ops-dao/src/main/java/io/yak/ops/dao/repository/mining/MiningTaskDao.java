package io.yak.ops.dao.repository.mining;

import io.yak.ops.dao.entity.MiningTaskPO;
import io.yak.ops.dao.repository.IDao;

import java.util.Date;
import java.util.List;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;

public interface MiningTaskDao extends IDao<MiningTaskPO> {

    IPage<MiningTaskPO> queryPage(Page<MiningTaskPO> page, long projectCode, String keywordLike,
                                  String algorithmCode, String status);

    MiningTaskPO queryByIdAndProjectCode(long id, long projectCode);

    MiningTaskPO queryByIdAndProjectCodeForUpdate(long id, long projectCode);

    MiningTaskPO queryByName(long projectCode, String name, Long excludeId);

    MiningTaskPO queryByWorkflowDefinitionCode(long projectCode, long workflowDefinitionCode);

    List<MiningTaskPO> queryByProjectCode(long projectCode);

    boolean deleteByIdAndProjectCode(long id, long projectCode);

    boolean updateLastExecution(long id, long projectCode, String executionNo, String status,
                                Date runTime, Date updateTime);
}
