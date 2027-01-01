package io.yak.ops.multimodal.service;

import io.yak.ops.dao.entity.MultimodalJobPO;
import io.yak.ops.dao.entity.MultimodalRunPO;
import io.yak.ops.multimodal.api.vo.JobVO;
import io.yak.ops.multimodal.api.vo.RunVO;
import io.yak.ops.multimodal.api.vo.WorkerJobVO;

import java.util.List;
import java.util.Map;

import com.baomidou.mybatisplus.core.metadata.IPage;

public interface MultimodalJobService {

    MultimodalRunPO createRun(long projectCode, long datasetId, String triggerType, String createdBy);

    MultimodalJobPO enqueue(long projectCode, long datasetId, long runId, Long assetId, Long versionId,
                            String jobType, Map<String, Object> payload);

    WorkerJobVO claimWorkerJob(String workerId);

    void heartbeatWorkerJob(long jobId, String workerId);

    void completeWorkerJob(long jobId, String workerId, Map<String, Object> result);

    void failWorkerJob(long jobId, String workerId, String error);

    MultimodalJobPO claimCoordinatorJob(String owner, List<String> jobTypes);

    void completeCoordinatorJob(MultimodalJobPO job, String owner, Map<String, Object> result);

    void failCoordinatorJob(MultimodalJobPO job, String owner, String error);

    void markAssetFailed(MultimodalJobPO job, String error);

    void refreshRun(long runId);

    int requeueExpired();

    void cancelJobsForAsset(long projectCode, long assetId);

    void cancelJobsForDataset(long projectCode, long datasetId);

    RunVO getRun(long projectCode, long runId);

    void mergeRunCounters(long runId, Map<String, Object> counters);

    IPage<RunVO> listRuns(long projectCode, Long datasetId, String viewer, boolean includePrivate,
                          int pageNo, int pageSize);

    List<JobVO> listJobs(long projectCode, long runId, String viewer, boolean includePrivate);

    RunVO retryFailedJobs(long projectCode, long runId, String viewer, boolean includePrivate,
                          String userName);
}
