package io.yak.ops.multimodal.service.impl;

import io.yak.ops.common.service.BaseServiceImpl;
import io.yak.ops.common.utils.JSONUtils;
import io.yak.ops.dao.entity.DataSource;
import io.yak.ops.dao.entity.MultimodalArtifactPO;
import io.yak.ops.dao.entity.MultimodalAssetPO;
import io.yak.ops.dao.entity.MultimodalAssetVersionPO;
import io.yak.ops.dao.entity.MultimodalDatasetPO;
import io.yak.ops.dao.entity.MultimodalJobPO;
import io.yak.ops.dao.entity.MultimodalLineagePO;
import io.yak.ops.dao.entity.MultimodalRunPO;
import io.yak.ops.dao.repository.multimodal.MultimodalAssetDao;
import io.yak.ops.dao.repository.multimodal.MultimodalDatasetDao;
import io.yak.ops.dao.repository.multimodal.MultimodalJobDao;
import io.yak.ops.dao.repository.multimodal.MultimodalLineageDao;
import io.yak.ops.multimodal.api.vo.JobVO;
import io.yak.ops.multimodal.api.vo.RunVO;
import io.yak.ops.multimodal.api.vo.WorkerJobVO;
import io.yak.ops.multimodal.config.MultimodalProperties;
import io.yak.ops.multimodal.domain.MultimodalNotFoundException;
import io.yak.ops.multimodal.index.RetrievalIndex;
import io.yak.ops.multimodal.service.MultimodalJobService;
import io.yak.ops.multimodal.storage.BlobStorageService;
import io.yak.ops.multimodal.support.MultimodalConstants;
import io.yak.ops.multimodal.support.MultimodalIndexSupport;
import io.yak.ops.multimodal.support.MultimodalViewFactory;
import io.yak.ops.multimodal.support.MultimodalVisibility;

import org.apache.commons.lang3.StringUtils;

import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Slf4j
@Service
@RequiredArgsConstructor
public class MultimodalJobServiceImpl extends BaseServiceImpl implements MultimodalJobService {

    private final MultimodalJobDao jobDao;
    private final MultimodalDatasetDao datasetDao;
    private final MultimodalAssetDao assetDao;
    private final MultimodalLineageDao lineageDao;
    private final MultimodalViewFactory viewFactory;
    private final BlobStorageService blobStorageService;
    private final RetrievalIndex retrievalIndex;
    private final MultimodalIndexSupport indexSupport;
    private final MultimodalProperties properties;

    @Override
    public MultimodalRunPO createRun(long projectCode, long datasetId, String triggerType, String createdBy) {
        Date now = new Date();
        MultimodalRunPO run = new MultimodalRunPO();
        run.setProjectCode(projectCode);
        run.setDatasetId(datasetId);
        run.setTriggerType(triggerType);
        run.setStatus(MultimodalConstants.STATUS_RUNNING);
        run.setCountersJson("{}");
        run.setCreatedBy(createdBy);
        run.setStartedAt(now);
        run.setCreateTime(now);
        run.setUpdateTime(now);
        jobDao.insertRun(run);
        return run;
    }

    @Override
    public MultimodalJobPO enqueue(long projectCode, long datasetId, long runId, Long assetId, Long versionId,
                                   String jobType, Map<String, Object> payload) {
        Date now = new Date();
        MultimodalJobPO job = new MultimodalJobPO();
        job.setProjectCode(projectCode);
        job.setDatasetId(datasetId);
        job.setRunId(runId);
        job.setAssetId(assetId);
        job.setVersionId(versionId);
        job.setJobType(jobType);
        job.setStatus(MultimodalConstants.STATUS_PENDING);
        job.setAttempts(0);
        job.setMaxAttempts(properties.getMaxJobAttempts());
        job.setPayloadJson(payload == null ? "{}" : JSONUtils.toJsonString(payload));
        job.setCreateTime(now);
        job.setUpdateTime(now);
        jobDao.insertJob(job);
        return job;
    }

    @Override
    public WorkerJobVO claimWorkerJob(String workerId) {
        if (StringUtils.isBlank(workerId)) {
            throw new IllegalArgumentException("workerId 不能为空");
        }
        Date now = new Date();
        Date leaseUntil = new Date(now.getTime() + properties.getWorkerLeaseSeconds() * 1000L);
        MultimodalJobPO job = jobDao.claimNext(
                java.util.Collections.singletonList(MultimodalConstants.JOB_EXTRACT), workerId, now, leaseUntil);
        if (job == null) {
            return null;
        }
        WorkerJobVO vo = new WorkerJobVO();
        vo.setId(job.getId());
        vo.setProjectCode(job.getProjectCode());
        vo.setDatasetId(job.getDatasetId());
        vo.setRunId(job.getRunId());
        vo.setAssetId(job.getAssetId());
        vo.setVersionId(job.getVersionId());
        vo.setJobType(job.getJobType());
        vo.setLeaseSeconds(properties.getWorkerLeaseSeconds());
        vo.setPayload(viewFactory.parseMap(job.getPayloadJson()));
        return vo;
    }

    @Override
    public void heartbeatWorkerJob(long jobId, String workerId) {
        Date now = new Date();
        Date leaseUntil = new Date(now.getTime() + properties.getWorkerLeaseSeconds() * 1000L);
        if (!jobDao.heartbeat(jobId, workerId, leaseUntil, now)) {
            throw new IllegalArgumentException("任务租约已失效");
        }
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void completeWorkerJob(long jobId, String workerId, Map<String, Object> result) {
        MultimodalJobPO job = requireOwnedJob(jobId, workerId);
        Map<String, Object> resultMap = result == null ? new HashMap<>() : result;
        List<Map<String, Object>> artifacts = artifactList(resultMap);
        MultimodalAssetVersionPO version = job.getVersionId() == null
                ? null
                : assetDao.queryVersionById(job.getVersionId());
        if (version == null) {
            throw new MultimodalNotFoundException("资产版本不存在: " + job.getVersionId());
        }
        MultimodalAssetPO asset = job.getAssetId() == null ? null
                : assetDao.queryAssetByIdAndProjectForUpdate(job.getAssetId(), job.getProjectCode());
        Date now = new Date();
        if (asset == null
                || MultimodalConstants.STATUS_DELETING.equalsIgnoreCase(asset.getStatus())
                || MultimodalConstants.STATUS_DELETED.equalsIgnoreCase(asset.getStatus())
                || !version.getId().equals(asset.getCurrentVersionId())) {
            Map<String, Object> staleResult = new HashMap<>();
            staleResult.put("stale", true);
            if (!jobDao.completeJob(jobId, workerId, JSONUtils.toJsonString(staleResult), now)) {
                throw new IllegalArgumentException("任务状态更新失败");
            }
            refreshRun(job.getRunId());
            return;
        }
        String expectedPrefix = "multimodal/" + job.getProjectCode() + "/artifacts/"
                + job.getAssetId() + "/v" + version.getVersionNo() + "/";
        boolean hasContentIr = false;
        for (Map<String, Object> item : artifacts) {
            String type = stringValue(item.get("type"));
            String storageKey = stringValue(item.get("storageKey"));
            if (StringUtils.isBlank(type) || StringUtils.isBlank(storageKey)) {
                throw new IllegalArgumentException("解析产物缺少 type 或 storageKey");
            }
            if (!storageKey.startsWith(expectedPrefix)) {
                throw new IllegalArgumentException("解析产物存储键非法: " + storageKey);
            }
            blobStorageService.validateKey(storageKey);
            MultimodalArtifactPO artifact = new MultimodalArtifactPO();
            artifact.setProjectCode(job.getProjectCode());
            artifact.setDatasetId(job.getDatasetId());
            artifact.setAssetId(job.getAssetId());
            artifact.setVersionId(job.getVersionId());
            artifact.setType(type);
            artifact.setStorageKey(storageKey);
            artifact.setFormat(stringValue(item.get("format")));
            artifact.setSha256(stringValue(item.get("sha256")));
            artifact.setSize(longValue(item.get("size")));
            artifact.setProcessor(stringValue(item.get("processor")));
            artifact.setProcessorVersion(stringValue(item.get("processorVersion")));
            Object metadata = item.get("metadata");
            artifact.setMetadataJson(metadata == null ? null : JSONUtils.toJsonString(metadata));
            artifact.setCreateTime(now);
            assetDao.insertArtifact(artifact);
            MultimodalLineagePO edge = new MultimodalLineagePO();
            edge.setProjectCode(job.getProjectCode());
            edge.setFromType("ASSET_VERSION");
            edge.setFromId(job.getVersionId());
            edge.setToType("ARTIFACT");
            edge.setToId(artifact.getId());
            edge.setRelation("DERIVED");
            edge.setTransform(StringUtils.defaultIfBlank(artifact.getProcessor(), "extract"));
            edge.setCreateTime(now);
            lineageDao.insert(edge);
            if (MultimodalConstants.ARTIFACT_CONTENT_IR.equals(type)) {
                hasContentIr = true;
            }
        }
        if (!hasContentIr) {
            throw new IllegalArgumentException("解析结果缺少 CONTENT_IR 产物");
        }
        Object metadata = resultMap.get("metadata");
        if (metadata != null) {
            version.setMetadataJson(JSONUtils.toJsonString(metadata));
        }
        version.setStatus(MultimodalConstants.STATUS_INDEXING);
        version.setError(null);
        version.setUpdateTime(now);
        assetDao.updateVersion(version);

        asset.setStatus(MultimodalConstants.STATUS_INDEXING);
        asset.setLastError(null);
        asset.setUpdateTime(now);
        assetDao.updateById(asset);
        if (!jobDao.completeJob(jobId, workerId, JSONUtils.toJsonString(resultMap), now)) {
            throw new IllegalArgumentException("任务状态更新失败");
        }
        Map<String, Object> enrichPayload = new HashMap<>();
        enrichPayload.put("assetId", job.getAssetId());
        enrichPayload.put("versionId", job.getVersionId());
        enqueue(job.getProjectCode(), job.getDatasetId(), job.getRunId(), job.getAssetId(), job.getVersionId(),
                MultimodalConstants.JOB_ENRICH_INDEX, enrichPayload);
        refreshRun(job.getRunId());
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void failWorkerJob(long jobId, String workerId, String error) {
        MultimodalJobPO job = jobDao.queryJobById(jobId);
        if (job == null) {
            return;
        }
        if (StringUtils.isBlank(workerId) || !StringUtils.equals(workerId, job.getLeaseOwner())) {
            throw new IllegalArgumentException("任务租约不属于当前 Worker");
        }
        failOrRequeue(job, workerId, error);
    }

    @Override
    public MultimodalJobPO claimCoordinatorJob(String owner, List<String> jobTypes) {
        Date now = new Date();
        Date leaseUntil = new Date(now.getTime() + properties.getWorkerLeaseSeconds() * 4000L);
        return jobDao.claimNext(jobTypes, owner, now, leaseUntil);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void completeCoordinatorJob(MultimodalJobPO job, String owner, Map<String, Object> result) {
        Date now = new Date();
        if (!jobDao.completeJob(job.getId(), owner, JSONUtils.toJsonString(result == null ? new HashMap<>() : result),
                now)) {
            throw new IllegalArgumentException("任务状态更新失败");
        }
        refreshRun(job.getRunId());
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void failCoordinatorJob(MultimodalJobPO job, String owner, String error) {
        failOrRequeue(job, owner, error);
    }

    @Override
    public void markAssetFailed(MultimodalJobPO job, String error) {
        if (job == null || job.getAssetId() == null) {
            return;
        }
        Date now = new Date();
        String message = StringUtils.left(StringUtils.defaultString(error, "处理失败"), 1000);
        if (job.getVersionId() != null) {
            MultimodalAssetVersionPO version = assetDao.queryVersionById(job.getVersionId());
            if (version != null) {
                version.setStatus(MultimodalConstants.STATUS_FAILED);
                version.setError(message);
                version.setUpdateTime(now);
                assetDao.updateVersion(version);
            }
        }
        MultimodalAssetPO asset = assetDao.queryAssetByIdAndProject(job.getAssetId(), job.getProjectCode());
        if (asset != null) {
            asset.setStatus(MultimodalConstants.STATUS_FAILED);
            asset.setLastError(message);
            asset.setUpdateTime(now);
            assetDao.updateById(asset);
        }
    }

    @Override
    public void refreshRun(long runId) {
        MultimodalRunPO run = jobDao.queryRunByIdForUpdate(runId);
        if (run == null) {
            return;
        }
        List<MultimodalJobPO> jobs = jobDao.listJobsByRun(runId);
        int pending = 0;
        int running = 0;
        int succeeded = 0;
        int failed = 0;
        String firstError = null;
        for (MultimodalJobPO job : jobs) {
            if (MultimodalConstants.STATUS_PENDING.equals(job.getStatus())) {
                pending++;
            } else if (MultimodalConstants.STATUS_RUNNING.equals(job.getStatus())) {
                running++;
            } else if (MultimodalConstants.STATUS_SUCCEEDED.equals(job.getStatus())) {
                succeeded++;
            } else if (MultimodalConstants.STATUS_FAILED.equals(job.getStatus())) {
                failed++;
                if (firstError == null) {
                    firstError = job.getError();
                }
            }
        }
        Map<String, Object> counters = viewFactory.parseMap(run.getCountersJson());
        counters.put("total", jobs.size());
        counters.put("pending", pending);
        counters.put("running", running);
        counters.put("succeeded", succeeded);
        counters.put("failed", failed);
        Date now = new Date();
        String status;
        if (pending + running > 0) {
            status = MultimodalConstants.STATUS_RUNNING;
        } else if (failed == 0) {
            status = MultimodalConstants.STATUS_SUCCEEDED;
        } else if (succeeded > 0) {
            status = MultimodalConstants.STATUS_PARTIAL;
        } else {
            status = MultimodalConstants.STATUS_FAILED;
        }
        run.setStatus(status);
        run.setCountersJson(JSONUtils.toJsonString(counters));
        if (!MultimodalConstants.STATUS_RUNNING.equals(status)) {
            run.setFinishedAt(now);
            run.setError(failed > 0 ? StringUtils.left(firstError, 1000) : null);
        }
        run.setUpdateTime(now);
        jobDao.updateRun(run);
        finalizeRebuildIfNeeded(run, status);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public int requeueExpired() {
        Date now = new Date();
        List<MultimodalJobPO> expired = jobDao.listExpiredJobs(now);
        java.util.Set<Long> runIds = new java.util.HashSet<>();
        int changed = 0;
        for (MultimodalJobPO job : expired) {
            int attempts = job.getAttempts() == null ? 0 : job.getAttempts();
            int maxAttempts = job.getMaxAttempts() == null ? properties.getMaxJobAttempts() : job.getMaxAttempts();
            if (attempts >= maxAttempts) {
                if (jobDao.failExpiredJob(job.getId(), job.getLeaseOwner(),
                        "任务租约超时且超过最大重试次数", now)) {
                    if (!isRebuildJob(job)) {
                        markAssetFailed(job, "任务租约超时且超过最大重试次数");
                    }
                    runIds.add(job.getRunId());
                    changed++;
                }
            } else if (jobDao.requeueExpiredJob(job.getId(), job.getLeaseOwner(),
                    "任务租约超时，重新入队", now)) {
                runIds.add(job.getRunId());
                changed++;
            }
        }
        for (Long runId : runIds) {
            refreshRun(runId);
        }
        return changed;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void cancelJobsForAsset(long projectCode, long assetId) {
        List<MultimodalJobPO> jobs = jobDao.listJobsByAsset(projectCode, assetId);
        if (jobs.isEmpty()) {
            return;
        }
        java.util.Set<Long> runIds = new java.util.HashSet<>();
        for (MultimodalJobPO job : jobs) {
            if (MultimodalConstants.STATUS_PENDING.equals(job.getStatus())
                    || MultimodalConstants.STATUS_RUNNING.equals(job.getStatus())) {
                runIds.add(job.getRunId());
            }
        }
        jobDao.deleteJobsByAsset(projectCode, assetId);
        for (Long runId : runIds) {
            refreshRun(runId);
        }
    }

    @Override
    public void cancelJobsForDataset(long projectCode, long datasetId) {
        jobDao.deleteJobsByDataset(projectCode, datasetId);
    }

    @Override
    public RunVO getRun(long projectCode, long runId) {
        MultimodalRunPO run = jobDao.queryRunByIdAndProject(runId, projectCode);
        if (run == null) {
            throw new MultimodalNotFoundException("运行记录不存在: " + runId);
        }
        return viewFactory.toRunVO(run);
    }

    @Override
    public void mergeRunCounters(long runId, Map<String, Object> counters) {
        MultimodalRunPO run = jobDao.queryRunByIdForUpdate(runId);
        if (run == null || counters == null || counters.isEmpty()) {
            return;
        }
        Map<String, Object> merged = viewFactory.parseMap(run.getCountersJson());
        merged.putAll(counters);
        run.setCountersJson(JSONUtils.toJsonString(merged));
        run.setUpdateTime(new Date());
        jobDao.updateRun(run);
    }

    @Override
    public IPage<RunVO> listRuns(long projectCode, Long datasetId, String viewer, boolean includePrivate,
                                 int pageNo, int pageSize) {
        java.util.Collection<Long> datasetIds = null;
        if (datasetId != null) {
            MultimodalDatasetPO dataset = datasetDao.queryByIdAndProject(datasetId, projectCode);
            if (dataset == null || !MultimodalVisibility.isVisible(dataset, viewer, includePrivate)) {
                throw new MultimodalNotFoundException("运行记录不存在: " + datasetId);
            }
        } else if (!includePrivate) {
            datasetIds = datasetDao.listByProject(projectCode).stream()
                    .filter(dataset -> MultimodalVisibility.isVisible(dataset, viewer, includePrivate))
                    .map(MultimodalDatasetPO::getId)
                    .collect(Collectors.toList());
        }
        IPage<MultimodalRunPO> page = jobDao.queryRunPage(
                new Page<MultimodalRunPO>(pageNo, pageSize), projectCode, datasetId, datasetIds);
        Page<RunVO> result = new Page<>(page.getCurrent(), page.getSize(), page.getTotal());
        List<RunVO> records = page.getRecords().stream().map(viewFactory::toRunVO).collect(Collectors.toList());
        result.setRecords(records);
        return result;
    }

    @Override
    public List<JobVO> listJobs(long projectCode, long runId, String viewer, boolean includePrivate) {
        MultimodalRunPO run = jobDao.queryRunByIdAndProject(runId, projectCode);
        if (run == null) {
            throw new MultimodalNotFoundException("运行记录不存在: " + runId);
        }
        MultimodalDatasetPO dataset = datasetDao.queryByIdAndProject(run.getDatasetId(), projectCode);
        if (dataset == null || !MultimodalVisibility.isVisible(dataset, viewer, includePrivate)) {
            throw new MultimodalNotFoundException("运行记录不存在: " + runId);
        }
        return jobDao.listJobsByRun(runId).stream().map(viewFactory::toJobVO).collect(Collectors.toList());
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public RunVO retryFailedJobs(long projectCode, long runId, String viewer, boolean includePrivate,
                                 String userName) {
        MultimodalRunPO run = jobDao.queryRunByIdAndProject(runId, projectCode);
        if (run == null) {
            throw new MultimodalNotFoundException("运行记录不存在: " + runId);
        }
        MultimodalDatasetPO dataset = datasetDao.queryByIdAndProject(run.getDatasetId(), projectCode);
        if (dataset == null || !MultimodalVisibility.isVisible(dataset, viewer, includePrivate)) {
            throw new MultimodalNotFoundException("运行记录不存在: " + runId);
        }
        List<MultimodalJobPO> failedJobs = jobDao.listJobsByRun(runId).stream()
                .filter(job -> MultimodalConstants.STATUS_FAILED.equals(job.getStatus()))
                .collect(Collectors.toList());
        if (failedJobs.isEmpty()) {
            throw new IllegalArgumentException("当前运行没有失败的任务需要重试");
        }
        MultimodalRunPO newRun = createRun(projectCode, run.getDatasetId(), "RETRY", userName);
        Date now = new Date();
        int enqueued = 0;
        for (MultimodalJobPO job : failedJobs) {
            if (!resetFailedAsset(projectCode, job, now)) {
                continue;
            }
            Map<String, Object> payload = viewFactory.parseMap(job.getPayloadJson());
            enqueue(projectCode, run.getDatasetId(), newRun.getId(), job.getAssetId(), job.getVersionId(),
                    job.getJobType(), payload);
            enqueued++;
        }
        if (enqueued == 0) {
            throw new IllegalArgumentException("当前运行没有可重试的任务");
        }
        refreshRun(newRun.getId());
        return getRun(projectCode, newRun.getId());
    }

    private boolean resetFailedAsset(long projectCode, MultimodalJobPO job, Date now) {
        if (job.getAssetId() == null
                || MultimodalConstants.JOB_CLEANUP.equals(job.getJobType())) {
            return true;
        }
        MultimodalAssetPO asset = assetDao.queryAssetByIdAndProject(job.getAssetId(), projectCode);
        if (asset == null
                || MultimodalConstants.STATUS_DELETING.equalsIgnoreCase(asset.getStatus())
                || MultimodalConstants.STATUS_DELETED.equalsIgnoreCase(asset.getStatus())
                || (job.getVersionId() != null
                        && !job.getVersionId().equals(asset.getCurrentVersionId()))) {
            return false;
        }
        String assetStatus = MultimodalConstants.JOB_ENRICH_INDEX.equals(job.getJobType())
                ? MultimodalConstants.STATUS_INDEXING
                : MultimodalConstants.STATUS_PROCESSING;
        asset.setStatus(assetStatus);
        asset.setLastError(null);
        asset.setUpdateTime(now);
        assetDao.updateById(asset);
        if (job.getVersionId() != null) {
            MultimodalAssetVersionPO version = assetDao.queryVersionById(job.getVersionId());
            if (version != null) {
                version.setStatus(assetStatus);
                version.setError(null);
                version.setUpdateTime(now);
                assetDao.updateVersion(version);
            }
        }
        return true;
    }

    private void failOrRequeue(MultimodalJobPO job, String owner, String error) {
        Date now = new Date();
        int attempts = job.getAttempts() == null ? 0 : job.getAttempts();
        int maxAttempts = job.getMaxAttempts() == null ? properties.getMaxJobAttempts() : job.getMaxAttempts();
        String message = StringUtils.left(StringUtils.defaultString(error, "处理失败"), 2000);
        boolean transitioned;
        if (attempts >= maxAttempts) {
            transitioned = jobDao.failJobFinal(job.getId(), owner, message, now);
            if (transitioned && !isRebuildJob(job)) {
                markAssetFailed(job, message);
            }
        } else {
            transitioned = jobDao.requeueJob(job.getId(), owner, message, now);
        }
        if (!transitioned) {
            throw new IllegalArgumentException("任务状态已变更，操作未生效");
        }
        refreshRun(job.getRunId());
    }

    private boolean isRebuildJob(MultimodalJobPO job) {
        if (job.getRunId() == null) {
            return false;
        }
        MultimodalRunPO run = jobDao.queryRunById(job.getRunId());
        return run != null && "REBUILD".equalsIgnoreCase(run.getTriggerType());
    }

    private void finalizeRebuildIfNeeded(MultimodalRunPO run, String status) {
        if (!"REBUILD".equalsIgnoreCase(run.getTriggerType())) {
            return;
        }
        if (!MultimodalConstants.STATUS_SUCCEEDED.equalsIgnoreCase(status)
                && !MultimodalConstants.STATUS_PARTIAL.equalsIgnoreCase(status)
                && !MultimodalConstants.STATUS_FAILED.equalsIgnoreCase(status)) {
            return;
        }
        MultimodalDatasetPO dataset = datasetDao.queryByIdAndProjectForUpdate(
                run.getDatasetId(), run.getProjectCode());
        if (dataset == null || StringUtils.isBlank(dataset.getPendingIndexTable())) {
            return;
        }
        String pendingTable = dataset.getPendingIndexTable();
        String oldTable = dataset.getIndexTable();
        Integer pendingGeneration = dataset.getPendingIndexGeneration();
        dataset.setPendingIndexTable(null);
        dataset.setPendingIndexGeneration(null);
        dataset.setUpdateTime(new Date());
        if (MultimodalConstants.STATUS_SUCCEEDED.equalsIgnoreCase(status)) {
            dataset.setIndexTable(pendingTable);
            if (pendingGeneration != null) {
                dataset.setIndexGeneration(pendingGeneration);
            }
            datasetDao.updateById(dataset);
            if (StringUtils.isNotBlank(oldTable) && !oldTable.equals(pendingTable)) {
                dropTableAfterCommit(oldTable, dataset);
            }
        } else {
            datasetDao.updateById(dataset);
            dropTableAfterCommit(pendingTable, dataset);
        }
    }

    private void dropTableAfterCommit(String tableName, MultimodalDatasetPO dataset) {
        Runnable dropTask = () -> {
            try {
                DataSource dataSource = indexSupport.requireDorisDataSource(dataset.getProjectCode(), dataset);
                retrievalIndex.dropTable(tableName, dataSource);
            } catch (Exception exception) {
                log.warn("删除 Doris 检索表失败 table={}: {}", tableName, exception.getMessage());
            }
        };
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {

                @Override
                public void afterCommit() {
                    dropTask.run();
                }
            });
        } else {
            dropTask.run();
        }
    }

    private MultimodalJobPO requireOwnedJob(long jobId, String workerId) {
        MultimodalJobPO job = jobDao.queryJobById(jobId);
        if (job == null) {
            throw new MultimodalNotFoundException("任务不存在: " + jobId);
        }
        if (!MultimodalConstants.STATUS_RUNNING.equals(job.getStatus())
                || !StringUtils.equals(workerId, job.getLeaseOwner())) {
            throw new IllegalArgumentException("任务不可完成或租约不属于当前 Worker");
        }
        return job;
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> artifactList(Map<String, Object> result) {
        Object value = result.get("artifacts");
        if (!(value instanceof List)) {
            throw new IllegalArgumentException("Worker 结果缺少 artifacts");
        }
        List<Map<String, Object>> artifacts = new ArrayList<>();
        for (Object item : (List<?>) value) {
            if (!(item instanceof Map)) {
                throw new IllegalArgumentException("artifacts 元素格式不正确");
            }
            artifacts.add((Map<String, Object>) item);
        }
        return artifacts;
    }

    private String stringValue(Object value) {
        return value == null ? null : String.valueOf(value);
    }

    private Long longValue(Object value) {
        if (value instanceof Number) {
            return ((Number) value).longValue();
        }
        if (value == null) {
            return null;
        }
        return Long.parseLong(String.valueOf(value));
    }
}
