package io.yak.ops.dao.repository.impl.multimodal;

import io.yak.ops.dao.entity.MultimodalScanPO;
import io.yak.ops.dao.mapper.MultimodalScanMapper;
import io.yak.ops.dao.repository.BaseDao;
import io.yak.ops.dao.repository.multimodal.MultimodalScanDao;

import java.util.Arrays;
import java.util.Date;
import java.util.List;

import org.springframework.stereotype.Repository;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;

import lombok.NonNull;

@Repository
public class MultimodalScanDaoImpl extends BaseDao<MultimodalScanPO, MultimodalScanMapper>
        implements
            MultimodalScanDao {

    private static final String STATUS_RUNNING = "RUNNING";

    private static final String STATUS_FAILED = "FAILED";

    private static final String STATUS_CANCELLED = "CANCELLED";

    public MultimodalScanDaoImpl(@NonNull MultimodalScanMapper mapper) {
        super(mapper);
    }

    @Override
    public MultimodalScanPO queryByIdAndProject(long id, long projectCode) {
        return mybatisMapper.selectOne(new QueryWrapper<MultimodalScanPO>()
                .eq("id", id).eq("project_code", projectCode));
    }

    @Override
    public MultimodalScanPO queryByIdAndProjectForUpdate(long id, long projectCode) {
        return mybatisMapper.selectOne(new QueryWrapper<MultimodalScanPO>()
                .eq("id", id).eq("project_code", projectCode).last("FOR UPDATE"));
    }

    @Override
    public List<MultimodalScanPO> listBySource(long projectCode, long sourceId, int limit) {
        return mybatisMapper.selectList(new QueryWrapper<MultimodalScanPO>()
                .eq("project_code", projectCode).eq("source_id", sourceId)
                .orderByDesc("id").last("LIMIT " + Math.max(1, limit)));
    }

    @Override
    public MultimodalScanPO findActiveScheduledScan(long projectCode, long sourceId) {
        List<MultimodalScanPO> rows = mybatisMapper.selectList(new QueryWrapper<MultimodalScanPO>()
                .eq("project_code", projectCode).eq("source_id", sourceId)
                .eq("trigger_type", "SCHEDULE")
                .in("status", Arrays.asList(STATUS_RUNNING, STATUS_FAILED))
                .orderByDesc("id").last("LIMIT 1"));
        return rows.isEmpty() ? null : rows.get(0);
    }

    @Override
    public int cancelActiveScans(long projectCode, long sourceId, String triggerType, Date now) {
        UpdateWrapper<MultimodalScanPO> wrapper = new UpdateWrapper<MultimodalScanPO>()
                .eq("project_code", projectCode).eq("source_id", sourceId)
                .in("status", Arrays.asList(STATUS_RUNNING, STATUS_FAILED))
                .set("status", STATUS_CANCELLED)
                .set("finished_at", now)
                .set("update_time", now);
        if (triggerType != null) {
            wrapper.eq("trigger_type", triggerType);
        }
        return mybatisMapper.update(null, wrapper);
    }

    @Override
    public int cancelById(long id, Date now) {
        return mybatisMapper.update(null, new UpdateWrapper<MultimodalScanPO>()
                .eq("id", id)
                .in("status", Arrays.asList(STATUS_RUNNING, STATUS_FAILED))
                .set("status", STATUS_CANCELLED)
                .set("finished_at", now)
                .set("update_time", now));
    }

    @Override
    public int markFailed(long id, String error, Date now) {
        return mybatisMapper.update(null, new UpdateWrapper<MultimodalScanPO>()
                .eq("id", id)
                .in("status", Arrays.asList(STATUS_RUNNING, STATUS_FAILED))
                .set("status", STATUS_FAILED)
                .set("error", error)
                .set("update_time", now));
    }

    @Override
    public int deleteBySource(long projectCode, long sourceId) {
        return mybatisMapper.delete(new QueryWrapper<MultimodalScanPO>()
                .eq("project_code", projectCode).eq("source_id", sourceId));
    }

    @Override
    public int deleteByDataset(long projectCode, long datasetId) {
        return mybatisMapper.delete(new QueryWrapper<MultimodalScanPO>()
                .eq("project_code", projectCode).eq("dataset_id", datasetId));
    }
}
