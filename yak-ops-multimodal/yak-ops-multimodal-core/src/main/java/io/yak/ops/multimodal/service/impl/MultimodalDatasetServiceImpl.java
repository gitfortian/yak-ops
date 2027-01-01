package io.yak.ops.multimodal.service.impl;

import io.yak.ops.common.service.BaseServiceImpl;
import io.yak.ops.dao.entity.DataSource;
import io.yak.ops.dao.entity.MultimodalAssetPO;
import io.yak.ops.dao.entity.MultimodalDatasetPO;
import io.yak.ops.dao.entity.MultimodalProviderPO;
import io.yak.ops.dao.entity.MultimodalRunPO;
import io.yak.ops.dao.entity.MultimodalSourcePO;
import io.yak.ops.dao.repository.DataSourceDao;
import io.yak.ops.dao.repository.multimodal.MultimodalAssetDao;
import io.yak.ops.dao.repository.multimodal.MultimodalDatasetDao;
import io.yak.ops.dao.repository.multimodal.MultimodalProviderDao;
import io.yak.ops.dao.repository.multimodal.MultimodalScanDao;
import io.yak.ops.dao.repository.multimodal.MultimodalSourceDao;
import io.yak.ops.multimodal.api.dto.DatasetConfig;
import io.yak.ops.multimodal.api.dto.DatasetRequest;
import io.yak.ops.multimodal.api.dto.ImportRequest;
import io.yak.ops.multimodal.api.vo.DatasetStatsVO;
import io.yak.ops.multimodal.api.vo.DatasetVO;
import io.yak.ops.multimodal.api.vo.RunVO;
import io.yak.ops.multimodal.config.MultimodalProperties;
import io.yak.ops.multimodal.domain.MultimodalNotFoundException;
import io.yak.ops.multimodal.index.RetrievalIndex;
import io.yak.ops.multimodal.service.MultimodalDatasetService;
import io.yak.ops.multimodal.service.MultimodalJobService;
import io.yak.ops.multimodal.support.MultimodalConstants;
import io.yak.ops.multimodal.support.MultimodalIndexSupport;
import io.yak.ops.multimodal.support.MultimodalViewFactory;
import io.yak.ops.multimodal.support.MultimodalVisibility;
import io.yak.ops.spi.enums.DbType;

import org.apache.commons.lang3.StringUtils;

import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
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
public class MultimodalDatasetServiceImpl extends BaseServiceImpl implements MultimodalDatasetService {

    private final MultimodalDatasetDao datasetDao;
    private final MultimodalAssetDao assetDao;
    private final MultimodalProviderDao providerDao;
    private final MultimodalScanDao scanDao;
    private final MultimodalSourceDao sourceDao;
    private final DataSourceDao dataSourceDao;
    private final MultimodalJobService jobService;
    private final RetrievalIndex retrievalIndex;
    private final MultimodalIndexSupport indexSupport;
    private final MultimodalViewFactory viewFactory;
    private final MultimodalProperties properties;

    @Override
    public IPage<DatasetVO> listDatasets(long projectCode, String keyword, String viewer, boolean includePrivate,
                                         int pageNo, int pageSize) {
        IPage<MultimodalDatasetPO> page = datasetDao.queryPageByProject(
                new Page<MultimodalDatasetPO>(pageNo, pageSize), projectCode,
                StringUtils.trimToNull(keyword), viewer, includePrivate);
        Page<DatasetVO> result = new Page<>(page.getCurrent(), page.getSize(), page.getTotal());
        List<DatasetVO> records = page.getRecords().stream().map(viewFactory::toDatasetVO)
                .collect(Collectors.toList());
        result.setRecords(records);
        return result;
    }

    @Override
    public DatasetVO getDataset(long projectCode, long id, String viewer, boolean includePrivate) {
        return viewFactory.toDatasetVO(requireVisible(projectCode, id, viewer, includePrivate));
    }

    private MultimodalDatasetPO requireDatasetForUpdate(long projectCode, long id) {
        MultimodalDatasetPO dataset = datasetDao.queryByIdAndProjectForUpdate(id, projectCode);
        if (dataset == null) {
            throw new MultimodalNotFoundException("数据集不存在: " + id);
        }
        return dataset;
    }

    @Override
    public MultimodalDatasetPO requireDataset(long projectCode, long id) {
        MultimodalDatasetPO dataset = datasetDao.queryByIdAndProject(id, projectCode);
        if (dataset == null) {
            throw new MultimodalNotFoundException("数据集不存在: " + id);
        }
        return dataset;
    }

    @Override
    public MultimodalDatasetPO requireVisible(long projectCode, long id, String viewer, boolean includePrivate) {
        MultimodalDatasetPO dataset = datasetDao.queryByIdAndProject(id, projectCode);
        if (dataset == null || !isVisible(dataset, viewer, includePrivate)) {
            throw new MultimodalNotFoundException("数据集不存在或无权访问: " + id);
        }
        return dataset;
    }

    @Override
    public boolean isVisible(MultimodalDatasetPO dataset, String viewer, boolean includePrivate) {
        return MultimodalVisibility.isVisible(dataset, viewer, includePrivate);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public DatasetVO createDataset(long projectCode, DatasetRequest request, String userName) {
        ValidatedDataset values = validate(projectCode, request, null);
        Date now = new Date();
        MultimodalDatasetPO dataset = new MultimodalDatasetPO();
        dataset.setProjectCode(projectCode);
        dataset.setName(values.name);
        dataset.setDescription(StringUtils.trimToNull(request.getDescription()));
        dataset.setVisibility(values.visibility);
        dataset.setOwner(userName);
        dataset.setEmbeddingProviderId(request.getEmbeddingProviderId());
        dataset.setAsrProviderId(request.getAsrProviderId());
        dataset.setIndexDataSourceId(request.getIndexDataSourceId());
        dataset.setConfigJson(viewFactory.configJson(values.config));
        dataset.setIndexGeneration(1);
        dataset.setIndexTable(null);
        dataset.setStatus(MultimodalConstants.STATUS_ACTIVE);
        dataset.setCreateTime(now);
        dataset.setUpdateTime(now);
        datasetDao.insert(dataset);
        return viewFactory.toDatasetVO(dataset);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public DatasetVO updateDataset(long projectCode, long id, DatasetRequest request, String userName) {
        MultimodalDatasetPO existing = requireDatasetForUpdate(projectCode, id);
        if (MultimodalConstants.STATUS_DELETING.equalsIgnoreCase(existing.getStatus())) {
            throw new IllegalArgumentException("数据集删除中，无法修改");
        }
        ValidatedDataset values = validate(projectCode, request, id);
        DatasetConfig oldConfig = viewFactory.parseConfig(existing.getConfigJson());
        DatasetConfig newConfig = values.config;
        boolean materialChange = !Objects.equals(existing.getEmbeddingProviderId(),
                request.getEmbeddingProviderId())
                || !Objects.equals(existing.getAsrProviderId(), request.getAsrProviderId())
                || !Objects.equals(oldConfig.getChunkMaxChars(), newConfig.getChunkMaxChars())
                || !Objects.equals(oldConfig.getChunkOverlap(), newConfig.getChunkOverlap())
                || !Objects.equals(oldConfig.getOcrEnabled(), newConfig.getOcrEnabled())
                || !Objects.equals(oldConfig.getVideoKeyframeIntervalSeconds(),
                        newConfig.getVideoKeyframeIntervalSeconds())
                || !Objects.equals(existing.getIndexDataSourceId(), request.getIndexDataSourceId());
        boolean dataSourceChange = !Objects.equals(existing.getIndexDataSourceId(),
                request.getIndexDataSourceId());
        if (materialChange) {
            requireActive(existing);
            if (StringUtils.isNotBlank(existing.getPendingIndexTable())) {
                throw new IllegalArgumentException("索引重建进行中，请稍后再修改配置");
            }
        }
        String oldTable = existing.getIndexTable();
        MultimodalDatasetPO oldIndexDataset = dataSourceChange && StringUtils.isNotBlank(oldTable)
                ? indexSupport.withIndexTable(existing, oldTable)
                : null;
        existing.setName(values.name);
        existing.setDescription(StringUtils.trimToNull(request.getDescription()));
        existing.setVisibility(values.visibility);
        existing.setEmbeddingProviderId(request.getEmbeddingProviderId());
        existing.setAsrProviderId(request.getAsrProviderId());
        existing.setIndexDataSourceId(request.getIndexDataSourceId());
        existing.setConfigJson(viewFactory.configJson(newConfig));
        if (dataSourceChange) {
            existing.setIndexTable(null);
        }
        existing.setUpdateTime(new Date());
        datasetDao.updateById(existing);
        if (dataSourceChange && oldIndexDataset != null) {
            dropTableAfterCommit(oldTable, oldIndexDataset);
        }
        if (materialChange) {
            startRebuild(projectCode, existing, userName);
            MultimodalDatasetPO refreshed = datasetDao.queryByIdAndProject(id, projectCode);
            return viewFactory.toDatasetVO(refreshed == null ? existing : refreshed);
        }
        return viewFactory.toDatasetVO(existing);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void deleteDataset(long projectCode, long id, String userName) {
        MultimodalDatasetPO dataset = requireDatasetForUpdate(projectCode, id);
        if (MultimodalConstants.STATUS_DELETING.equalsIgnoreCase(dataset.getStatus())) {
            return;
        }
        detachSchedulesForDataset(projectCode, id, new Date());
        jobService.cancelJobsForDataset(projectCode, id);
        List<MultimodalAssetPO> assets = assetDao.listAssetsByDataset(projectCode, id);
        if (assets.isEmpty()) {
            cleanupDatasetRecord(dataset);
            return;
        }
        dataset.setStatus(MultimodalConstants.STATUS_DELETING);
        dataset.setUpdateTime(new Date());
        datasetDao.updateById(dataset);
        MultimodalRunPO run = jobService.createRun(projectCode, id, "DELETE", userName);
        for (MultimodalAssetPO asset : assets) {
            asset.setStatus(MultimodalConstants.STATUS_DELETING);
            asset.setUpdateTime(new Date());
            assetDao.updateById(asset);
            Map<String, Object> payload = new HashMap<>();
            payload.put("assetId", asset.getId());
            jobService.enqueue(projectCode, id, run.getId(), asset.getId(), asset.getCurrentVersionId(),
                    MultimodalConstants.JOB_CLEANUP, payload);
        }
        jobService.refreshRun(run.getId());
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public DatasetVO setEnabled(long projectCode, long id, boolean enabled) {
        MultimodalDatasetPO dataset = requireDataset(projectCode, id);
        if (MultimodalConstants.STATUS_DELETING.equalsIgnoreCase(dataset.getStatus())) {
            throw new IllegalArgumentException("数据集删除中，无法启停");
        }
        dataset.setStatus(enabled ? MultimodalConstants.STATUS_ACTIVE : "DISABLED");
        dataset.setUpdateTime(new Date());
        datasetDao.updateById(dataset);
        return viewFactory.toDatasetVO(dataset);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public RunVO rebuild(long projectCode, long id, String userName) {
        MultimodalDatasetPO dataset = requireDatasetForUpdate(projectCode, id);
        requireActive(dataset);
        return startRebuild(projectCode, dataset, userName);
    }

    private RunVO startRebuild(long projectCode, MultimodalDatasetPO dataset, String userName) {
        if (StringUtils.isNotBlank(dataset.getPendingIndexTable())) {
            throw new IllegalArgumentException("索引重建进行中");
        }
        DataSource dataSource = indexSupport.requireDorisDataSource(projectCode, dataset);
        Integer dimensions = null;
        if (dataset.getEmbeddingProviderId() != null) {
            MultimodalProviderPO provider = providerDao.queryByIdAndProject(
                    dataset.getEmbeddingProviderId(), projectCode);
            if (provider == null) {
                throw new IllegalArgumentException("Embedding Provider 不存在");
            }
            dimensions = provider.getDimensions();
        }
        int generation = (dataset.getIndexGeneration() == null ? 1 : dataset.getIndexGeneration()) + 1;
        String pendingTable = "yak_ops_mm_chunks_" + dataset.getId() + "_" + generation;
        retrievalIndex.ensureTable(indexSupport.withIndexTable(dataset, pendingTable), dataSource, dimensions);
        dataset.setPendingIndexTable(pendingTable);
        dataset.setPendingIndexGeneration(generation);
        dataset.setUpdateTime(new Date());
        datasetDao.updateById(dataset);
        MultimodalRunPO run = jobService.createRun(projectCode, dataset.getId(), "REBUILD", userName);
        List<MultimodalAssetPO> assets = assetDao.listReadyAssetsByDataset(projectCode, dataset.getId());
        for (MultimodalAssetPO asset : assets) {
            Map<String, Object> payload = new HashMap<>();
            payload.put("assetId", asset.getId());
            payload.put("versionId", asset.getCurrentVersionId());
            jobService.enqueue(projectCode, dataset.getId(), run.getId(), asset.getId(),
                    asset.getCurrentVersionId(), MultimodalConstants.JOB_ENRICH_INDEX, payload);
        }
        jobService.refreshRun(run.getId());
        return jobService.getRun(projectCode, run.getId());
    }

    @Override
    public DatasetStatsVO getStats(long projectCode, long id, String viewer, boolean includePrivate) {
        MultimodalDatasetPO dataset = requireVisible(projectCode, id, viewer, includePrivate);
        List<MultimodalAssetPO> assets = assetDao.listAssetsByDataset(projectCode, id);
        DatasetStatsVO stats = new DatasetStatsVO();
        stats.setDatasetId(dataset.getId());
        stats.setStatus(dataset.getStatus());
        stats.setRetrievalMode(dataset.getEmbeddingProviderId() == null ? "LEXICAL" : "HYBRID");
        stats.setIndexGeneration(dataset.getIndexGeneration());
        stats.setIndexTable(dataset.getIndexTable());
        stats.setTotalAssets((long) assets.size());
        stats.setTotalChunks(assetDao.countChunksByDataset(projectCode, id));
        long totalSize = 0L;
        long ready = 0L;
        long failed = 0L;
        long deleting = 0L;
        long processing = 0L;
        Map<String, Long> statusCounts = new HashMap<>();
        Map<String, Long> modalityCounts = new HashMap<>();
        Map<String, Long> errorCounts = new HashMap<>();
        for (MultimodalAssetPO asset : assets) {
            String status = StringUtils.defaultIfBlank(asset.getStatus(), "UNKNOWN");
            statusCounts.merge(status, 1L, Long::sum);
            if (MultimodalConstants.STATUS_READY.equalsIgnoreCase(status)) {
                ready++;
            } else if (MultimodalConstants.STATUS_FAILED.equalsIgnoreCase(status)) {
                failed++;
                if (StringUtils.isNotBlank(asset.getLastError())) {
                    errorCounts.merge(StringUtils.left(asset.getLastError(), 200), 1L, Long::sum);
                }
            } else if (MultimodalConstants.STATUS_DELETING.equalsIgnoreCase(status)) {
                deleting++;
            } else {
                processing++;
            }
            if (StringUtils.isNotBlank(asset.getModality())) {
                modalityCounts.merge(asset.getModality(), 1L, Long::sum);
            }
            if (asset.getCurrentVersionId() != null) {
                io.yak.ops.dao.entity.MultimodalAssetVersionPO version =
                        assetDao.queryVersionById(asset.getCurrentVersionId());
                if (version != null && version.getSize() != null) {
                    totalSize += version.getSize();
                }
            }
        }
        stats.setReadyAssets(ready);
        stats.setFailedAssets(failed);
        stats.setDeletingAssets(deleting);
        stats.setProcessingAssets(processing);
        stats.setTotalSize(totalSize);
        stats.setStatusCounts(statusCounts);
        stats.setModalityCounts(modalityCounts);
        List<Map<String, Object>> topErrors = new java.util.ArrayList<>();
        errorCounts.entrySet().stream()
                .sorted(Map.Entry.<String, Long>comparingByValue().reversed())
                .limit(5)
                .forEach(entry -> {
                    Map<String, Object> item = new HashMap<>();
                    item.put("reason", entry.getKey());
                    item.put("count", entry.getValue());
                    topErrors.add(item);
                });
        stats.setTopErrors(topErrors);
        IPage<RunVO> runs = jobService.listRuns(projectCode, id, viewer, includePrivate, 1, 1);
        if (!runs.getRecords().isEmpty()) {
            stats.setLastRunStatus(runs.getRecords().get(0).getStatus());
        }
        return stats;
    }

    private void cleanupDatasetRecord(MultimodalDatasetPO dataset) {
        if (StringUtils.isNotBlank(dataset.getIndexTable())) {
            dropTableOrThrow(dataset.getIndexTable(), dataset.getProjectCode(), dataset);
        }
        if (StringUtils.isNotBlank(dataset.getPendingIndexTable())) {
            dropTableOrThrow(dataset.getPendingIndexTable(), dataset.getProjectCode(), dataset);
        }
        scanDao.deleteByDataset(dataset.getProjectCode(), dataset.getId());
        datasetDao.deleteById(dataset.getId());
    }

    private void dropTableOrThrow(String tableName, long projectCode, MultimodalDatasetPO dataset) {
        DataSource dataSource = indexSupport.requireDorisDataSource(projectCode, dataset);
        retrievalIndex.dropTable(tableName, dataSource);
    }

    private void dropTableAfterCommit(String tableName, MultimodalDatasetPO dataset) {
        Runnable dropTask = () -> {
            try {
                dropTableOrThrow(tableName, dataset.getProjectCode(), dataset);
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

    private void detachSchedulesForDataset(long projectCode, long datasetId, Date now) {
        for (MultimodalSourcePO source : sourceDao.listByProject(projectCode)) {
            ImportRequest schedule = viewFactory.parseImportRequest(source.getScheduleConfigJson());
            if (schedule == null || schedule.getDatasetId() == null
                    || !schedule.getDatasetId().equals(datasetId)) {
                continue;
            }
            scanDao.cancelActiveScans(projectCode, source.getId(), "SCHEDULE", now);
            source.setScheduleEnabled(false);
            source.setScheduleCron(null);
            source.setScheduleConfigJson(null);
            source.setNextScanTime(null);
            source.setUpdateTime(now);
            sourceDao.updateById(source);
        }
    }

    private void requireActive(MultimodalDatasetPO dataset) {
        if (!MultimodalConstants.STATUS_ACTIVE.equalsIgnoreCase(dataset.getStatus())) {
            throw new IllegalArgumentException("数据集不可用");
        }
    }

    private ValidatedDataset validate(long projectCode, DatasetRequest request, Long excludeId) {
        if (request == null) {
            throw new IllegalArgumentException("请求参数不能为空");
        }
        String name = StringUtils.trimToNull(request.getName());
        if (name == null) {
            throw new IllegalArgumentException("数据集名称不能为空");
        }
        if (datasetDao.existsName(projectCode, name, excludeId)) {
            throw new IllegalArgumentException("数据集名称已存在: " + name);
        }
        if (request.getIndexDataSourceId() == null || request.getIndexDataSourceId() <= 0) {
            throw new IllegalArgumentException("必须选择 Doris 检索数据源");
        }
        DataSource dataSource = dataSourceDao.queryByIdAndProjectCode(
                request.getIndexDataSourceId().intValue(), projectCode);
        if (dataSource == null) {
            throw new IllegalArgumentException("检索数据源不存在");
        }
        if (dataSource.getType() != DbType.DORIS) {
            throw new IllegalArgumentException("检索数据源必须为 Doris 类型");
        }
        if (request.getEmbeddingProviderId() != null) {
            MultimodalProviderPO provider = providerDao.queryByIdAndProject(
                    request.getEmbeddingProviderId(), projectCode);
            if (provider == null) {
                throw new IllegalArgumentException("Embedding Provider 不存在");
            }
            if (!MultimodalConstants.PROVIDER_EMBEDDING.equalsIgnoreCase(provider.getType())) {
                throw new IllegalArgumentException("所选的 Embedding Provider 类型不匹配");
            }
            if (provider.getDimensions() == null || provider.getDimensions() <= 0) {
                throw new IllegalArgumentException("Embedding Provider 缺少向量维度配置");
            }
        }
        if (request.getAsrProviderId() != null) {
            MultimodalProviderPO provider = providerDao.queryByIdAndProject(
                    request.getAsrProviderId(), projectCode);
            if (provider == null) {
                throw new IllegalArgumentException("ASR Provider 不存在");
            }
            if (!MultimodalConstants.PROVIDER_ASR.equalsIgnoreCase(provider.getType())) {
                throw new IllegalArgumentException("所选的 ASR Provider 类型不匹配");
            }
        }
        DatasetConfig config = new DatasetConfig();
        config.setChunkMaxChars(request.getChunkMaxChars() == null
                ? properties.getChunkMaxChars()
                : request.getChunkMaxChars());
        config.setChunkOverlap(request.getChunkOverlap() == null
                ? properties.getChunkOverlap()
                : request.getChunkOverlap());
        config.setOcrEnabled(request.getOcrEnabled() == null ? Boolean.TRUE : request.getOcrEnabled());
        config.setVideoKeyframeIntervalSeconds(request.getVideoKeyframeIntervalSeconds() == null
                ? 10
                : request.getVideoKeyframeIntervalSeconds());
        if (config.getChunkMaxChars() <= 0) {
            throw new IllegalArgumentException("chunkMaxChars 必须大于 0");
        }
        if (config.getChunkOverlap() < 0 || config.getChunkOverlap() >= config.getChunkMaxChars()) {
            throw new IllegalArgumentException("chunkOverlap 必须大于等于 0 且小于 chunkMaxChars");
        }
        String visibility = StringUtils.defaultIfBlank(request.getVisibility(), "PROJECT")
                .toUpperCase(Locale.ROOT);
        if (!"PROJECT".equals(visibility) && !"PRIVATE".equals(visibility)) {
            throw new IllegalArgumentException("visibility 仅支持 PROJECT 或 PRIVATE");
        }
        ValidatedDataset values = new ValidatedDataset();
        values.name = name;
        values.visibility = visibility;
        values.config = config;
        return values;
    }

    private static class ValidatedDataset {

        private String name;

        private String visibility;

        private DatasetConfig config;
    }
}
