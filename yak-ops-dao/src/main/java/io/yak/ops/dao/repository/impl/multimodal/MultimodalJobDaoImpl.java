package io.yak.ops.dao.repository.impl.multimodal;

import io.yak.ops.dao.entity.MultimodalJobPO;
import io.yak.ops.dao.entity.MultimodalRunPO;
import io.yak.ops.dao.mapper.MultimodalJobMapper;
import io.yak.ops.dao.mapper.MultimodalRunMapper;
import io.yak.ops.dao.repository.multimodal.MultimodalJobDao;

import java.util.Collection;
import java.util.Collections;
import java.util.Date;
import java.util.List;

import org.springframework.stereotype.Repository;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;

import lombok.NonNull;

@Repository
public class MultimodalJobDaoImpl implements MultimodalJobDao {

    private final MultimodalRunMapper runMapper;
    private final MultimodalJobMapper jobMapper;

    public MultimodalJobDaoImpl(@NonNull MultimodalRunMapper runMapper, @NonNull MultimodalJobMapper jobMapper) {
        this.runMapper = runMapper;
        this.jobMapper = jobMapper;
    }

    @Override
    public int insertRun(MultimodalRunPO run) {
        return runMapper.insert(run);
    }

    @Override
    public boolean updateRun(MultimodalRunPO run) {
        return runMapper.updateById(run) > 0;
    }

    @Override
    public MultimodalRunPO queryRunById(long id) {
        return runMapper.selectById(id);
    }

    @Override
    public MultimodalRunPO queryRunByIdForUpdate(long id) {
        return runMapper.selectOne(new QueryWrapper<MultimodalRunPO>().eq("id", id).last("FOR UPDATE"));
    }

    @Override
    public MultimodalRunPO queryRunByIdAndProject(long id, long projectCode) {
        return runMapper.selectOne(new QueryWrapper<MultimodalRunPO>()
                .eq("id", id).eq("project_code", projectCode));
    }

    @Override
    public IPage<MultimodalRunPO> queryRunPage(Page<MultimodalRunPO> page, long projectCode, Long datasetId,
                                               Collection<Long> datasetIds) {
        QueryWrapper<MultimodalRunPO> wrapper = new QueryWrapper<MultimodalRunPO>()
                .eq("project_code", projectCode);
        if (datasetId != null) {
            wrapper.eq("dataset_id", datasetId);
        } else if (datasetIds != null) {
            if (datasetIds.isEmpty()) {
                return new Page<>(page.getCurrent(), page.getSize(), 0);
            }
            wrapper.in("dataset_id", datasetIds);
        }
        return runMapper.selectPage(page, wrapper.orderByDesc("id"));
    }

    @Override
    public int insertJob(MultimodalJobPO job) {
        return jobMapper.insert(job);
    }

    @Override
    public MultimodalJobPO queryJobById(long id) {
        return jobMapper.selectById(id);
    }

    @Override
    public MultimodalJobPO queryJobByIdAndProject(long id, long projectCode) {
        return jobMapper.selectOne(new QueryWrapper<MultimodalJobPO>()
                .eq("id", id).eq("project_code", projectCode));
    }

    @Override
    public List<MultimodalJobPO> listJobsByRun(long runId) {
        return jobMapper.selectList(new QueryWrapper<MultimodalJobPO>()
                .eq("run_id", runId).orderByAsc("id"));
    }

    @Override
    public List<MultimodalJobPO> listJobsByAsset(long projectCode, long assetId) {
        return jobMapper.selectList(new QueryWrapper<MultimodalJobPO>()
                .eq("project_code", projectCode).eq("asset_id", assetId));
    }

    @Override
    public List<MultimodalJobPO> listJobsByRunAndStatus(long runId, String status) {
        return jobMapper.selectList(new QueryWrapper<MultimodalJobPO>()
                .eq("run_id", runId).eq("status", status).orderByAsc("id"));
    }

    @Override
    public long countJobsByRun(long runId) {
        return jobMapper.selectCount(new QueryWrapper<MultimodalJobPO>().eq("run_id", runId));
    }

    @Override
    public long countJobsByRunAndStatus(long runId, String status) {
        return jobMapper.selectCount(new QueryWrapper<MultimodalJobPO>()
                .eq("run_id", runId).eq("status", status));
    }

    @Override
    public MultimodalJobPO claimNext(List<String> jobTypes, String workerId, Date now, Date leaseUntil) {
        if (jobTypes == null || jobTypes.isEmpty()) {
            return null;
        }
        for (int attempt = 0; attempt < 3; attempt++) {
            List<MultimodalJobPO> candidates = jobMapper.selectList(new QueryWrapper<MultimodalJobPO>()
                    .in("job_type", jobTypes)
                    .and(w -> w.eq("status", "PENDING")
                            .or(x -> x.eq("status", "RUNNING").lt("lease_expires_at", now)))
                    .orderByAsc("id")
                    .last("LIMIT 1"));
            if (candidates.isEmpty()) {
                return null;
            }
            MultimodalJobPO candidate = candidates.get(0);
            UpdateWrapper<MultimodalJobPO> update = new UpdateWrapper<MultimodalJobPO>()
                    .eq("id", candidate.getId())
                    .and(w -> w.eq("status", "PENDING")
                            .or(x -> x.eq("status", "RUNNING").lt("lease_expires_at", now)))
                    .set("status", "RUNNING")
                    .set("lease_owner", workerId)
                    .set("lease_expires_at", leaseUntil)
                    .set("started_at", candidate.getStartedAt() == null ? now : candidate.getStartedAt())
                    .set("update_time", now)
                    .setSql("attempts = attempts + 1");
            if (jobMapper.update(null, update) > 0) {
                return jobMapper.selectById(candidate.getId());
            }
        }
        return null;
    }

    @Override
    public boolean heartbeat(long jobId, String workerId, Date leaseUntil, Date now) {
        return jobMapper.update(null, new UpdateWrapper<MultimodalJobPO>()
                .eq("id", jobId)
                .eq("status", "RUNNING")
                .eq("lease_owner", workerId)
                .set("lease_expires_at", leaseUntil)
                .set("update_time", now)) > 0;
    }

    @Override
    public boolean completeJob(long jobId, String workerId, String resultJson, Date now) {
        return jobMapper.update(null, new UpdateWrapper<MultimodalJobPO>()
                .eq("id", jobId)
                .eq("status", "RUNNING")
                .eq("lease_owner", workerId)
                .set("status", "SUCCEEDED")
                .set("result_json", resultJson)
                .set("error", null)
                .set("lease_owner", null)
                .set("lease_expires_at", null)
                .set("finished_at", now)
                .set("update_time", now)) > 0;
    }

    @Override
    public boolean failJobFinal(long jobId, String workerId, String error, Date now) {
        UpdateWrapper<MultimodalJobPO> update = new UpdateWrapper<MultimodalJobPO>()
                .eq("id", jobId)
                .eq("status", "RUNNING")
                .set("status", "FAILED")
                .set("error", error)
                .set("lease_owner", null)
                .set("lease_expires_at", null)
                .set("finished_at", now)
                .set("update_time", now);
        if (workerId != null) {
            update.eq("lease_owner", workerId);
        }
        return jobMapper.update(null, update) > 0;
    }

    @Override
    public boolean requeueJob(long jobId, String workerId, String error, Date now) {
        UpdateWrapper<MultimodalJobPO> update = new UpdateWrapper<MultimodalJobPO>()
                .eq("id", jobId)
                .eq("status", "RUNNING")
                .set("status", "PENDING")
                .set("error", error)
                .set("lease_owner", null)
                .set("lease_expires_at", null)
                .set("update_time", now);
        if (workerId != null) {
            update.eq("lease_owner", workerId);
        }
        return jobMapper.update(null, update) > 0;
    }

    @Override
    public boolean failExpiredJob(long jobId, String leaseOwner, String error, Date now) {
        UpdateWrapper<MultimodalJobPO> update = new UpdateWrapper<MultimodalJobPO>()
                .eq("id", jobId)
                .eq("status", "RUNNING")
                .lt("lease_expires_at", now)
                .set("status", "FAILED")
                .set("error", error)
                .set("lease_owner", null)
                .set("lease_expires_at", null)
                .set("finished_at", now)
                .set("update_time", now);
        if (leaseOwner != null) {
            update.eq("lease_owner", leaseOwner);
        }
        return jobMapper.update(null, update) > 0;
    }

    @Override
    public boolean requeueExpiredJob(long jobId, String leaseOwner, String error, Date now) {
        UpdateWrapper<MultimodalJobPO> update = new UpdateWrapper<MultimodalJobPO>()
                .eq("id", jobId)
                .eq("status", "RUNNING")
                .lt("lease_expires_at", now)
                .set("status", "PENDING")
                .set("error", error)
                .set("lease_owner", null)
                .set("lease_expires_at", null)
                .set("update_time", now);
        if (leaseOwner != null) {
            update.eq("lease_owner", leaseOwner);
        }
        return jobMapper.update(null, update) > 0;
    }

    @Override
    public int requeueExpired(Date now) {
        List<MultimodalJobPO> expired = jobMapper.selectList(new QueryWrapper<MultimodalJobPO>()
                .eq("status", "RUNNING").lt("lease_expires_at", now));
        int count = 0;
        for (MultimodalJobPO job : expired) {
            int attempts = job.getAttempts() == null ? 0 : job.getAttempts();
            int maxAttempts = job.getMaxAttempts() == null ? 3 : job.getMaxAttempts();
            UpdateWrapper<MultimodalJobPO> update = new UpdateWrapper<MultimodalJobPO>()
                    .eq("id", job.getId())
                    .eq("status", "RUNNING")
                    .lt("lease_expires_at", now);
            if (attempts >= maxAttempts) {
                update.set("status", "FAILED").set("error", "任务超时且超过最大重试次数")
                        .set("finished_at", now);
            } else {
                update.set("status", "PENDING").set("error", "任务租约超时，重新入队");
            }
            update.set("lease_owner", null).set("lease_expires_at", null).set("update_time", now);
            count += jobMapper.update(null, update);
        }
        return count;
    }

    @Override
    public List<MultimodalJobPO> listExpiredJobs(Date now) {
        return jobMapper.selectList(new QueryWrapper<MultimodalJobPO>()
                .eq("status", "RUNNING").lt("lease_expires_at", now));
    }

    @Override
    public int deleteJobsByAsset(long projectCode, long assetId) {
        return jobMapper.delete(new QueryWrapper<MultimodalJobPO>()
                .eq("project_code", projectCode).eq("asset_id", assetId)
                .in("status", "PENDING", "RUNNING"));
    }

    @Override
    public int deleteJobsByDataset(long projectCode, long datasetId) {
        return jobMapper.delete(new QueryWrapper<MultimodalJobPO>()
                .eq("project_code", projectCode).eq("dataset_id", datasetId));
    }

    public List<MultimodalJobPO> listJobsByIds(List<Long> ids) {
        if (ids == null || ids.isEmpty()) {
            return Collections.emptyList();
        }
        return jobMapper.selectBatchIds(ids);
    }
}
