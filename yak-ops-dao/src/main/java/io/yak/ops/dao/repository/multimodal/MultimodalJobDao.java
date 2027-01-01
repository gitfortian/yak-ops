package io.yak.ops.dao.repository.multimodal;

import io.yak.ops.dao.entity.MultimodalJobPO;
import io.yak.ops.dao.entity.MultimodalRunPO;

import java.util.Collection;
import java.util.Date;
import java.util.List;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;

public interface MultimodalJobDao {

    int insertRun(MultimodalRunPO run);

    boolean updateRun(MultimodalRunPO run);

    MultimodalRunPO queryRunById(long id);

    MultimodalRunPO queryRunByIdForUpdate(long id);

    MultimodalRunPO queryRunByIdAndProject(long id, long projectCode);

    IPage<MultimodalRunPO> queryRunPage(Page<MultimodalRunPO> page, long projectCode, Long datasetId,
                                        Collection<Long> datasetIds);

    int insertJob(MultimodalJobPO job);

    MultimodalJobPO queryJobById(long id);

    MultimodalJobPO queryJobByIdAndProject(long id, long projectCode);

    List<MultimodalJobPO> listJobsByRun(long runId);

    List<MultimodalJobPO> listJobsByAsset(long projectCode, long assetId);

    List<MultimodalJobPO> listJobsByRunAndStatus(long runId, String status);

    long countJobsByRun(long runId);

    long countJobsByRunAndStatus(long runId, String status);

    MultimodalJobPO claimNext(List<String> jobTypes, String workerId, Date now, Date leaseUntil);

    boolean heartbeat(long jobId, String workerId, Date leaseUntil, Date now);

    boolean completeJob(long jobId, String workerId, String resultJson, Date now);

    boolean failJobFinal(long jobId, String workerId, String error, Date now);

    boolean requeueJob(long jobId, String workerId, String error, Date now);

    boolean failExpiredJob(long jobId, String leaseOwner, String error, Date now);

    boolean requeueExpiredJob(long jobId, String leaseOwner, String error, Date now);

    int requeueExpired(Date now);

    List<MultimodalJobPO> listExpiredJobs(Date now);

    int deleteJobsByAsset(long projectCode, long assetId);

    int deleteJobsByDataset(long projectCode, long datasetId);
}
