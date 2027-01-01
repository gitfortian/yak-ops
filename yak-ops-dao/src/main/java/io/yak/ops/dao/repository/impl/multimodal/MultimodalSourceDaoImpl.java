package io.yak.ops.dao.repository.impl.multimodal;

import io.yak.ops.dao.entity.MultimodalSourcePO;
import io.yak.ops.dao.mapper.MultimodalSourceMapper;
import io.yak.ops.dao.repository.BaseDao;
import io.yak.ops.dao.repository.multimodal.MultimodalSourceDao;

import java.util.Date;
import java.util.List;

import org.springframework.stereotype.Repository;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;

import lombok.NonNull;

@Repository
public class MultimodalSourceDaoImpl extends BaseDao<MultimodalSourcePO, MultimodalSourceMapper>
        implements
            MultimodalSourceDao {

    public MultimodalSourceDaoImpl(@NonNull MultimodalSourceMapper mapper) {
        super(mapper);
    }

    @Override
    public MultimodalSourcePO queryByIdAndProject(long id, long projectCode) {
        return mybatisMapper.selectOne(new QueryWrapper<MultimodalSourcePO>()
                .eq("id", id).eq("project_code", projectCode));
    }

    @Override
    public MultimodalSourcePO queryByIdAndProjectForUpdate(long id, long projectCode) {
        return mybatisMapper.selectOne(new QueryWrapper<MultimodalSourcePO>()
                .eq("id", id).eq("project_code", projectCode).last("FOR UPDATE"));
    }

    @Override
    public List<MultimodalSourcePO> listByProject(long projectCode) {
        return mybatisMapper.selectList(new QueryWrapper<MultimodalSourcePO>()
                .eq("project_code", projectCode).orderByDesc("id"));
    }

    @Override
    public boolean existsName(long projectCode, String name, Long excludeId) {
        QueryWrapper<MultimodalSourcePO> wrapper = new QueryWrapper<MultimodalSourcePO>()
                .eq("project_code", projectCode).eq("name", name);
        if (excludeId != null) {
            wrapper.ne("id", excludeId);
        }
        return mybatisMapper.selectCount(wrapper) > 0;
    }

    @Override
    public List<MultimodalSourcePO> listDueScheduled(Date now, int limit) {
        QueryWrapper<MultimodalSourcePO> wrapper = new QueryWrapper<MultimodalSourcePO>()
                .eq("schedule_enabled", true)
                .isNotNull("next_scan_time")
                .le("next_scan_time", now)
                .orderByAsc("next_scan_time")
                .last("LIMIT " + Math.max(1, limit));
        return mybatisMapper.selectList(wrapper);
    }

    @Override
    public boolean claimDueScan(long id, Date now, Date nextScanTime) {
        UpdateWrapper<MultimodalSourcePO> wrapper = new UpdateWrapper<MultimodalSourcePO>()
                .eq("id", id)
                .eq("schedule_enabled", true)
                .le("next_scan_time", now)
                .set("next_scan_time", nextScanTime)
                .set("update_time", now);
        return mybatisMapper.update(null, wrapper) > 0;
    }

    @Override
    public void updateScanResult(long id, Date scanTime, String status, String message, Long runId,
                                 Date nextScanTime) {
        UpdateWrapper<MultimodalSourcePO> wrapper = new UpdateWrapper<MultimodalSourcePO>()
                .eq("id", id)
                .set("last_scan_time", scanTime)
                .set("last_scan_status", status)
                .set("last_scan_message", message)
                .set("last_scan_run_id", runId)
                .set(nextScanTime != null, "next_scan_time", nextScanTime)
                .set("update_time", scanTime);
        mybatisMapper.update(null, wrapper);
    }
}
