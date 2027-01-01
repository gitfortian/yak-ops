package io.yak.ops.multimodal.service.impl;

import io.yak.ops.common.service.BaseServiceImpl;
import io.yak.ops.dao.entity.MultimodalAssetPO;
import io.yak.ops.dao.entity.MultimodalAssetVersionPO;
import io.yak.ops.dao.entity.MultimodalDatasetPO;
import io.yak.ops.dao.entity.MultimodalLineagePO;
import io.yak.ops.dao.entity.MultimodalRunPO;
import io.yak.ops.dao.entity.MultimodalScanPO;
import io.yak.ops.dao.entity.MultimodalSourcePO;
import io.yak.ops.dao.repository.multimodal.MultimodalAssetDao;
import io.yak.ops.dao.repository.multimodal.MultimodalLineageDao;
import io.yak.ops.dao.repository.multimodal.MultimodalScanDao;
import io.yak.ops.dao.repository.multimodal.MultimodalSourceDao;
import io.yak.ops.multimodal.api.dto.ImportRequest;
import io.yak.ops.multimodal.api.dto.SourceRequest;
import io.yak.ops.multimodal.api.dto.SourceScheduleRequest;
import io.yak.ops.multimodal.api.vo.RunVO;
import io.yak.ops.multimodal.api.vo.SourceImportResultVO;
import io.yak.ops.multimodal.api.vo.SourceScanVO;
import io.yak.ops.multimodal.api.vo.SourceVO;
import io.yak.ops.multimodal.config.MultimodalProperties;
import io.yak.ops.multimodal.domain.MultimodalNotFoundException;
import io.yak.ops.multimodal.service.MultimodalDatasetService;
import io.yak.ops.multimodal.service.MultimodalJobService;
import io.yak.ops.multimodal.service.MultimodalSourceService;
import io.yak.ops.multimodal.source.FileSourceConnector;
import io.yak.ops.multimodal.source.RemoteObject;
import io.yak.ops.multimodal.source.SourceConnectorRegistry;
import io.yak.ops.multimodal.source.SourceObjectPage;
import io.yak.ops.multimodal.storage.BlobStorageService;
import io.yak.ops.multimodal.support.MultimodalConstants;
import io.yak.ops.multimodal.support.MultimodalCron;
import io.yak.ops.multimodal.support.MultimodalDigest;
import io.yak.ops.multimodal.support.MultimodalPayloadBuilder;
import io.yak.ops.multimodal.support.MultimodalViewFactory;
import io.yak.ops.plugin.datasource.api.utils.PasswordUtils;

import org.apache.commons.lang3.StringUtils;

import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Slf4j
@Service
@RequiredArgsConstructor
public class MultimodalSourceServiceImpl extends BaseServiceImpl implements MultimodalSourceService {

    private static final String TRIGGER_IMPORT = "IMPORT";

    private static final String TRIGGER_SCHEDULE = "SCHEDULE";

    private static final List<String> COUNTER_KEYS = Arrays.asList(
            "objects", "imported", "skipped", "failed", "deleted");

    private final MultimodalSourceDao sourceDao;
    private final MultimodalAssetDao assetDao;
    private final MultimodalLineageDao lineageDao;
    private final MultimodalScanDao scanDao;
    private final MultimodalDatasetService datasetService;
    private final MultimodalJobService jobService;
    private final BlobStorageService blobStorageService;
    private final SourceConnectorRegistry connectorRegistry;
    private final MultimodalPayloadBuilder payloadBuilder;
    private final MultimodalViewFactory viewFactory;
    private final MultimodalProperties properties;
    private final PlatformTransactionManager transactionManager;

    @Override
    public List<SourceVO> listSources(long projectCode) {
        return sourceDao.listByProject(projectCode).stream().map(viewFactory::toSourceVO)
                .collect(Collectors.toList());
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public SourceVO createSource(long projectCode, SourceRequest request, String userName) {
        ValidatedSource values = validate(projectCode, request, null);
        Date now = new Date();
        MultimodalSourcePO source = new MultimodalSourcePO();
        source.setProjectCode(projectCode);
        source.setName(values.name);
        source.setType(values.type);
        source.setEndpoint(StringUtils.trimToNull(request.getEndpoint()));
        source.setRegion(StringUtils.trimToNull(request.getRegion()));
        source.setBucket(values.bucket);
        source.setBasePrefix(StringUtils.trimToNull(request.getBasePrefix()));
        source.setAccessKey(values.accessKey);
        source.setSecretKey(PasswordUtils.encodePassword(request.getSecretKey()));
        source.setDescription(StringUtils.trimToNull(request.getDescription()));
        source.setOwner(userName);
        source.setScheduleEnabled(false);
        source.setCreateTime(now);
        source.setUpdateTime(now);
        sourceDao.insert(source);
        return viewFactory.toSourceVO(source);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public SourceVO updateSource(long projectCode, long id, SourceRequest request, String userName) {
        MultimodalSourcePO existing = requireSource(projectCode, id);
        ValidatedSource values = validate(projectCode, request, id);
        existing.setName(values.name);
        existing.setType(values.type);
        existing.setEndpoint(StringUtils.trimToNull(request.getEndpoint()));
        existing.setRegion(StringUtils.trimToNull(request.getRegion()));
        existing.setBucket(values.bucket);
        existing.setBasePrefix(StringUtils.trimToNull(request.getBasePrefix()));
        existing.setAccessKey(values.accessKey);
        if (StringUtils.isNotBlank(request.getSecretKey())) {
            existing.setSecretKey(PasswordUtils.encodePassword(request.getSecretKey()));
        }
        existing.setDescription(StringUtils.trimToNull(request.getDescription()));
        existing.setUpdateTime(new Date());
        sourceDao.updateById(existing);
        return viewFactory.toSourceVO(existing);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public SourceVO updateSchedule(long projectCode, long id, SourceScheduleRequest request, String userName) {
        MultimodalSourcePO existing = requireSource(projectCode, id);
        if (request == null) {
            throw new IllegalArgumentException("请求参数不能为空");
        }
        resolvePageSize(request.getMaxObjects());
        boolean enabled = Boolean.TRUE.equals(request.getEnabled());
        String cron = StringUtils.trimToNull(request.getCron());
        if (enabled && cron == null) {
            throw new IllegalArgumentException("启用定时同步必须配置 Cron 表达式");
        }
        Date now = new Date();
        Date nextScanTime = cron == null ? null : MultimodalCron.next(cron, now);
        ImportRequest config = null;
        if (request.getDatasetId() != null) {
            MultimodalDatasetPO dataset = datasetService.requireDataset(projectCode, request.getDatasetId());
            if (!MultimodalConstants.STATUS_ACTIVE.equalsIgnoreCase(dataset.getStatus())) {
                throw new IllegalArgumentException("数据集不可用");
            }
            config = buildScheduleConfig(request);
        } else if (enabled) {
            throw new IllegalArgumentException("启用定时同步必须选择数据集");
        }
        scanDao.cancelActiveScans(projectCode, id, TRIGGER_SCHEDULE, now);
        existing.setScheduleEnabled(enabled);
        existing.setScheduleCron(cron);
        existing.setScheduleConfigJson(config == null ? null : viewFactory.importRequestJson(config));
        existing.setNextScanTime(enabled ? nextScanTime : null);
        existing.setUpdateTime(now);
        sourceDao.updateById(existing);
        return viewFactory.toSourceVO(existing);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void deleteSource(long projectCode, long id) {
        requireSource(projectCode, id);
        scanDao.deleteBySource(projectCode, id);
        sourceDao.deleteById(id);
    }

    @Override
    public Map<String, Object> testSource(long projectCode, long id) {
        MultimodalSourcePO source = requireSource(projectCode, id);
        FileSourceConnector connector = connectorRegistry.require(source);
        connector.test(source);
        Map<String, Object> result = new HashMap<>();
        result.put("ok", true);
        return result;
    }

    @Override
    public List<RemoteObject> listObjects(long projectCode, long id, String prefix, Integer maxObjects) {
        MultimodalSourcePO source = requireSource(projectCode, id);
        FileSourceConnector connector = connectorRegistry.require(source);
        int limit = maxObjects == null
                ? properties.getMaxObjectsPerImport()
                : Math.max(1, Math.min(properties.getMaxObjectsPerPage(), maxObjects));
        SourceObjectPage page = connector.listPage(source, joinPrefix(source.getBasePrefix(), prefix), null, limit);
        return page == null || page.getObjects() == null ? Collections.emptyList() : page.getObjects();
    }

    @Override
    public SourceImportResultVO importObjects(long projectCode, long id, ImportRequest request, String userName) {
        if (request == null || request.getDatasetId() == null) {
            throw new IllegalArgumentException("datasetId 不能为空");
        }
        MultimodalSourcePO source = requireSource(projectCode, id);
        ImportRequest config = normalizeImportConfig(request);
        validateImportTarget(projectCode, config);
        MultimodalScanPO scan = createScan(projectCode, source, config, TRIGGER_IMPORT, userName);
        insertScan(scan);
        return processScanPageWithFailureHandling(projectCode, source.getId(), scan.getId(), userName);
    }

    @Override
    public SourceImportResultVO resumeScan(long projectCode, long sourceId, long scanId, String userName) {
        MultimodalSourcePO source = requireSource(projectCode, sourceId);
        MultimodalScanPO scan = scanDao.queryByIdAndProject(scanId, projectCode);
        if (scan == null || !source.getId().equals(scan.getSourceId())) {
            throw new MultimodalNotFoundException("扫描任务不存在: " + scanId);
        }
        if (isScanFinished(scan.getStatus())) {
            throw new IllegalArgumentException("扫描任务已结束: " + scanId);
        }
        return processScanPageWithFailureHandling(projectCode, source.getId(), scanId, userName);
    }

    @Override
    public List<SourceScanVO> listScans(long projectCode, long sourceId, Integer limit) {
        requireSource(projectCode, sourceId);
        int max = limit == null ? 20 : Math.max(1, Math.min(100, limit));
        return scanDao.listBySource(projectCode, sourceId, max).stream().map(viewFactory::toScanVO)
                .collect(Collectors.toList());
    }

    @Override
    public SourceScanVO cancelScan(long projectCode, long sourceId, long scanId) {
        MultimodalSourcePO source = requireSource(projectCode, sourceId);
        MultimodalScanPO scan = scanDao.queryByIdAndProject(scanId, projectCode);
        if (scan == null || !source.getId().equals(scan.getSourceId())) {
            throw new MultimodalNotFoundException("扫描任务不存在: " + scanId);
        }
        if (!MultimodalConstants.STATUS_CANCELLED.equalsIgnoreCase(scan.getStatus())) {
            if (isScanFinished(scan.getStatus())) {
                throw new IllegalArgumentException("扫描任务已结束: " + scanId);
            }
            int updated = scanDao.cancelById(scanId, new Date());
            if (updated == 0) {
                throw new IllegalArgumentException("扫描任务已结束: " + scanId);
            }
            scan = scanDao.queryByIdAndProject(scanId, projectCode);
        }
        return viewFactory.toScanVO(scan);
    }

    @Override
    public SourceImportResultVO runScheduledScan(long projectCode, long sourceId) {
        MultimodalSourcePO source = requireSource(projectCode, sourceId);
        if (!Boolean.TRUE.equals(source.getScheduleEnabled())) {
            return null;
        }
        MultimodalScanPO active = scanDao.findActiveScheduledScan(projectCode, sourceId);
        if (active == null) {
            ImportRequest rawConfig = viewFactory.parseImportRequest(source.getScheduleConfigJson());
            if (rawConfig == null || rawConfig.getDatasetId() == null) {
                throw new IllegalArgumentException("定时同步未配置导入数据集");
            }
            ImportRequest config = normalizeImportConfig(rawConfig);
            validateImportTarget(projectCode, config);
            active = createScan(projectCode, source, config, TRIGGER_SCHEDULE,
                    StringUtils.defaultIfBlank(source.getOwner(), "system"));
            insertScan(active);
        }
        return processScanPageWithFailureHandling(projectCode, source.getId(), active.getId(), active.getCreatedBy());
    }

    @Override
    public List<MultimodalSourcePO> listDueScheduledSources(Date now, int limit) {
        return sourceDao.listDueScheduled(now, limit);
    }

    @Override
    public boolean claimScheduledScan(long sourceId, Date now, Date nextScanTime) {
        return sourceDao.claimDueScan(sourceId, now, nextScanTime);
    }

    @Override
    public void recordScheduledScan(long sourceId, String status, String message, Long runId, Date nextScanTime) {
        sourceDao.updateScanResult(sourceId, new Date(), status,
                StringUtils.left(StringUtils.defaultString(message), 1000), runId, nextScanTime);
    }

    private void insertScan(MultimodalScanPO scan) {
        transactionTemplate().executeWithoutResult(status -> scanDao.insert(scan));
    }

    private TransactionTemplate transactionTemplate() {
        return new TransactionTemplate(transactionManager);
    }

    private SourceImportResultVO processScanPageWithFailureHandling(long projectCode, long sourceId,
                                                                    long scanId, String userName) {
        try {
            return transactionTemplate().execute(
                    status -> processScanPage(projectCode, sourceId, scanId, userName));
        } catch (RuntimeException exception) {
            try {
                String message = StringUtils.left(
                        StringUtils.defaultIfBlank(exception.getMessage(), "扫描失败"), 1000);
                scanDao.markFailed(scanId, message, new Date());
            } catch (Exception markException) {
                log.warn("记录扫描任务失败状态失败 scanId={}: {}", scanId, markException.getMessage());
            }
            throw exception;
        }
    }

    private SourceImportResultVO processScanPage(long projectCode, long sourceId, long scanId, String userName) {
        MultimodalScanPO scan = scanDao.queryByIdAndProjectForUpdate(scanId, projectCode);
        if (scan == null) {
            throw new MultimodalNotFoundException("扫描任务不存在: " + scanId);
        }
        if (isScanFinished(scan.getStatus())) {
            throw new IllegalArgumentException("扫描任务已结束: " + scanId);
        }
        MultimodalSourcePO source = sourceDao.queryByIdAndProjectForUpdate(sourceId, projectCode);
        if (source == null) {
            throw new MultimodalNotFoundException("文件源不存在: " + sourceId);
        }
        ImportRequest config = viewFactory.parseImportRequest(scan.getConfigJson());
        if (config == null || config.getDatasetId() == null) {
            throw new IllegalArgumentException("扫描任务配置缺失");
        }
        MultimodalDatasetPO dataset = datasetService.requireDataset(projectCode, config.getDatasetId());
        if (!MultimodalConstants.STATUS_ACTIVE.equalsIgnoreCase(dataset.getStatus())) {
            throw new IllegalArgumentException("数据集不可用");
        }
        if (StringUtils.isNotBlank(dataset.getPendingIndexTable())) {
            throw new IllegalArgumentException("数据集索引重建中，请稍后再试");
        }
        FileSourceConnector connector = connectorRegistry.require(source);
        int pageSize = resolvePageSize(config.getMaxObjects());
        String prefix = joinPrefix(source.getBasePrefix(), config.getPrefix());
        SourceObjectPage page = connector.listPage(source, prefix, scan.getContinuationToken(), pageSize);
        if (page == null) {
            page = new SourceObjectPage();
        }
        String nextToken = StringUtils.trimToNull(page.getNextToken());
        boolean hasMore = nextToken != null;
        List<RemoteObject> objects = page.getObjects() == null ? Collections.emptyList() : page.getObjects();
        Set<String> extensions = includeExtensions(config.getIncludeExtensions());
        Set<String> excluded = normalizeExtensions(config.getExcludeExtensions());
        String operator = StringUtils.defaultIfBlank(userName, scan.getCreatedBy());
        MultimodalRunPO run = jobService.createRun(projectCode, dataset.getId(), scan.getTriggerType(), operator);
        TransactionTemplate objectTransaction = transactionTemplate();
        objectTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_NESTED);
        int imported = 0;
        int skipped = 0;
        int failed = 0;
        int deleted = 0;
        for (RemoteObject object : objects) {
            if (StringUtils.isBlank(object.getKey())) {
                skipped++;
                continue;
            }
            String sourcePath = StringUtils.left(object.getKey(), 1000);
            assetDao.markSourceAssetSeen(projectCode, dataset.getId(), source.getId(), sourcePath, scanId);
            String extension = MultimodalConstants.extension(object.getKey());
            if (!extensions.contains(extension) || excluded.contains(extension)) {
                skipped++;
                continue;
            }
            String modality = MultimodalConstants.modality(extension);
            if (modality == null || object.getSize() <= 0) {
                skipped++;
                continue;
            }
            if (object.getSize() > properties.getMaxUploadBytes()) {
                failed++;
                log.warn("导入对象超过大小限制 sourceId={} key={} size={}", source.getId(), object.getKey(),
                        object.getSize());
                continue;
            }
            try {
                Boolean created = objectTransaction.execute(status -> {
                    try {
                        return importObject(projectCode, dataset, source, connector, object, extension,
                                modality, operator, run.getId(), scanId);
                    } catch (RuntimeException exception) {
                        throw exception;
                    } catch (Exception exception) {
                        throw new IllegalStateException(exception.getMessage(), exception);
                    }
                });
                if (Boolean.TRUE.equals(created)) {
                    imported++;
                } else {
                    skipped++;
                }
            } catch (RuntimeException exception) {
                failed++;
                log.warn("导入对象失败 sourceId={} key={}: {}", source.getId(), object.getKey(),
                        exception.getMessage());
            }
        }
        if (!hasMore && Boolean.TRUE.equals(config.getDeleteMissing())) {
            deleted = deleteMissingAssets(projectCode, dataset, source, prefix, scanId, run.getId());
        }
        Map<String, Object> pageCounters = new HashMap<>();
        pageCounters.put("objects", objects.size());
        pageCounters.put("imported", imported);
        pageCounters.put("skipped", skipped);
        pageCounters.put("failed", failed);
        pageCounters.put("deleted", deleted);
        jobService.refreshRun(run.getId());
        Map<String, Object> runCounters = new HashMap<>(pageCounters);
        Object importFailed = runCounters.remove("failed");
        if (intValue(importFailed) > 0) {
            runCounters.put("importFailed", importFailed);
        }
        jobService.mergeRunCounters(run.getId(), runCounters);

        Map<String, Object> totals = viewFactory.parseMap(scan.getCountersJson());
        for (String key : COUNTER_KEYS) {
            totals.put(key, intValue(totals.get(key)) + intValue(pageCounters.get(key)));
        }
        Date now = new Date();
        scan.setStatus(hasMore ? MultimodalConstants.STATUS_RUNNING : MultimodalConstants.STATUS_SUCCEEDED);
        scan.setContinuationToken(hasMore ? nextToken : null);
        scan.setPages((scan.getPages() == null ? 0 : scan.getPages()) + 1);
        scan.setCountersJson(viewFactory.mapJson(totals));
        scan.setLastRunId(run.getId());
        scan.setError(null);
        scan.setFinishedAt(hasMore ? null : now);
        scan.setUpdateTime(now);
        scanDao.updateById(scan);

        RunVO runVO = jobService.getRun(projectCode, run.getId());
        SourceImportResultVO result = new SourceImportResultVO();
        result.setScan(viewFactory.toScanVO(scan));
        result.setRun(runVO);
        return result;
    }

    private int deleteMissingAssets(long projectCode, MultimodalDatasetPO dataset, MultimodalSourcePO source,
                                    String prefix, long scanId, long runId) {
        int deleted = 0;
        List<MultimodalAssetPO> assets = assetDao.listAssetsByDataset(projectCode, dataset.getId());
        for (MultimodalAssetPO asset : assets) {
            if (!"SOURCE".equalsIgnoreCase(asset.getSourceType())
                    || asset.getSourceId() == null || !asset.getSourceId().equals(source.getId())
                    || StringUtils.isBlank(asset.getSourcePath())
                    || !asset.getSourcePath().startsWith(prefix)
                    || asset.getLastSeenScanId() != null && asset.getLastSeenScanId() >= scanId
                    || MultimodalConstants.STATUS_DELETING.equalsIgnoreCase(asset.getStatus())
                    || MultimodalConstants.STATUS_DELETED.equalsIgnoreCase(asset.getStatus())) {
                continue;
            }
            jobService.cancelJobsForAsset(projectCode, asset.getId());
            asset.setStatus(MultimodalConstants.STATUS_DELETING);
            asset.setUpdateTime(new Date());
            assetDao.updateById(asset);
            Map<String, Object> cleanupPayload = new HashMap<>();
            cleanupPayload.put("assetId", asset.getId());
            jobService.enqueue(projectCode, dataset.getId(), runId, asset.getId(),
                    asset.getCurrentVersionId(), MultimodalConstants.JOB_CLEANUP, cleanupPayload);
            deleted++;
        }
        return deleted;
    }

    private boolean importObject(long projectCode, MultimodalDatasetPO dataset, MultimodalSourcePO source,
                                 FileSourceConnector connector, RemoteObject object, String extension,
                                 String modality, String userName, long runId, long scanId) throws Exception {
        String sourcePath = StringUtils.left(object.getKey(), 1000);
        MultimodalAssetPO existing = assetDao.findAssetBySource(
                projectCode, dataset.getId(), source.getId(), sourcePath);
        MultimodalAssetVersionPO existingVersion = existing == null || existing.getCurrentVersionId() == null
                ? null
                : assetDao.queryVersionById(existing.getCurrentVersionId());
        if (existingVersion != null
                && StringUtils.equals(StringUtils.trimToEmpty(existingVersion.getSourceEtag()),
                        StringUtils.trimToEmpty(object.getEtag()))
                && Long.valueOf(object.getSize()).equals(existingVersion.getSize())) {
            return false;
        }
        File temp = File.createTempFile("yak-mm-source-", ".tmp");
        String storedKey = null;
        try {
            connector.download(source, object.getKey(), temp);
            String sha256 = MultimodalDigest.sha256(temp);
            MultimodalAssetVersionPO sameContent = assetDao.findVersionByDatasetAndSha(dataset.getId(), sha256);
            if (sameContent != null) {
                MultimodalAssetPO sameAsset = assetDao.queryAssetByIdAndProject(
                        sameContent.getAssetId(), projectCode);
                if (sameAsset != null
                        && !MultimodalConstants.STATUS_DELETING.equalsIgnoreCase(sameAsset.getStatus())
                        && !MultimodalConstants.STATUS_DELETED.equalsIgnoreCase(sameAsset.getStatus())) {
                    return false;
                }
            }
            long size = temp.length();
            Date now = new Date();
            MultimodalAssetPO asset;
            int versionNo;
            if (existing == null) {
                if (assetDao.countAssetsByDataset(projectCode, dataset.getId()) >= properties
                        .getMaxAssetsPerDataset()) {
                    throw new IllegalStateException("数据集资产数量已达上限");
                }
                asset = new MultimodalAssetPO();
                asset.setProjectCode(projectCode);
                asset.setDatasetId(dataset.getId());
                asset.setName(StringUtils.left(fileName(object.getKey()), 500));
                asset.setModality(modality);
                asset.setMimeType(MultimodalConstants.mimeType(extension));
                asset.setExtension(extension);
                asset.setSourceType("SOURCE");
                asset.setSourceId(source.getId());
                asset.setSourcePath(sourcePath);
                asset.setStatus(MultimodalConstants.STATUS_PROCESSING);
                asset.setSensitivity(properties.getDefaultSensitivity());
                asset.setOwner(userName);
                asset.setLastSeenScanId(scanId);
                asset.setCreateTime(now);
                asset.setUpdateTime(now);
                assetDao.insert(asset);
                versionNo = 1;
            } else {
                asset = existing;
                asset.setLastSeenScanId(scanId);
                versionNo = (existing.getCurrentVersionNo() == null ? 0 : existing.getCurrentVersionNo()) + 1;
            }
            String storageKey = "multimodal/" + projectCode + "/raw/" + asset.getId() + "/v" + versionNo
                    + "/" + sha256 + "." + extension;
            try (InputStream input = new FileInputStream(temp)) {
                blobStorageService.store(input, storageKey);
            }
            storedKey = storageKey;
            MultimodalAssetVersionPO version = new MultimodalAssetVersionPO();
            version.setProjectCode(projectCode);
            version.setDatasetId(dataset.getId());
            version.setAssetId(asset.getId());
            version.setVersionNo(versionNo);
            version.setSha256(sha256);
            version.setSize(size);
            version.setStorageKey(storageKey);
            version.setSourceEtag(object.getEtag());
            version.setSourceMtime(object.getLastModified());
            version.setStatus(MultimodalConstants.STATUS_PROCESSING);
            version.setCreateTime(now);
            version.setUpdateTime(now);
            assetDao.insertVersion(version);
            asset.setCurrentVersionId(version.getId());
            asset.setCurrentVersionNo(versionNo);
            asset.setStatus(MultimodalConstants.STATUS_PROCESSING);
            asset.setLastError(null);
            asset.setUpdateTime(now);
            assetDao.updateById(asset);
            MultimodalLineagePO edge = new MultimodalLineagePO();
            edge.setProjectCode(projectCode);
            edge.setFromType("ASSET");
            edge.setFromId(asset.getId());
            edge.setToType("ASSET_VERSION");
            edge.setToId(version.getId());
            edge.setRelation("VERSIONED");
            edge.setTransform("SOURCE_IMPORT");
            edge.setCreateTime(now);
            lineageDao.insert(edge);
            jobService.enqueue(projectCode, dataset.getId(), runId, asset.getId(), version.getId(),
                    MultimodalConstants.JOB_EXTRACT,
                    payloadBuilder.extractPayload(dataset, asset, version, asset.getName()));
            return true;
        } catch (RuntimeException exception) {
            if (storedKey != null) {
                try {
                    blobStorageService.delete(storedKey);
                } catch (Exception ignored) {
                    // 嵌套事务回滚后尽力清理已写入的原始文件。
                }
            }
            throw exception;
        } finally {
            if (temp.exists()) {
                Files.deleteIfExists(temp.toPath());
            }
        }
    }

    private MultimodalScanPO createScan(long projectCode, MultimodalSourcePO source, ImportRequest config,
                                        String triggerType, String userName) {
        Date now = new Date();
        MultimodalScanPO scan = new MultimodalScanPO();
        scan.setProjectCode(projectCode);
        scan.setSourceId(source.getId());
        scan.setDatasetId(config.getDatasetId());
        scan.setTriggerType(triggerType);
        scan.setStatus(MultimodalConstants.STATUS_RUNNING);
        scan.setConfigJson(viewFactory.importRequestJson(config));
        scan.setPages(0);
        scan.setCountersJson("{}");
        scan.setCreatedBy(userName);
        scan.setStartedAt(now);
        scan.setCreateTime(now);
        scan.setUpdateTime(now);
        return scan;
    }

    private ImportRequest normalizeImportConfig(ImportRequest request) {
        ImportRequest config = new ImportRequest();
        config.setDatasetId(request.getDatasetId());
        config.setPrefix(StringUtils.trimToNull(request.getPrefix()));
        config.setIncludeExtensions(normalizeExtensionList(request.getIncludeExtensions()));
        config.setExcludeExtensions(normalizeExtensionList(request.getExcludeExtensions()));
        config.setMaxObjects(resolvePageSize(request.getMaxObjects()));
        config.setDeleteMissing(Boolean.TRUE.equals(request.getDeleteMissing()));
        return config;
    }

    private int resolvePageSize(Integer requested) {
        int value = requested == null ? properties.getMaxObjectsPerImport() : requested;
        if (value <= 0) {
            throw new IllegalArgumentException("每页对象数必须大于 0");
        }
        if (value > properties.getMaxObjectsPerPage()) {
            throw new IllegalArgumentException("每页对象数不能超过 " + properties.getMaxObjectsPerPage());
        }
        return value;
    }

    private void validateImportTarget(long projectCode, ImportRequest config) {
        MultimodalDatasetPO dataset = datasetService.requireDataset(projectCode, config.getDatasetId());
        if (!MultimodalConstants.STATUS_ACTIVE.equalsIgnoreCase(dataset.getStatus())) {
            throw new IllegalArgumentException("数据集不可用");
        }
    }

    private boolean isScanFinished(String status) {
        return MultimodalConstants.STATUS_SUCCEEDED.equalsIgnoreCase(status)
                || MultimodalConstants.STATUS_CANCELLED.equalsIgnoreCase(status);
    }

    private int intValue(Object value) {
        if (value instanceof Number) {
            return ((Number) value).intValue();
        }
        if (value instanceof String) {
            try {
                return Integer.parseInt((String) value);
            } catch (NumberFormatException ignored) {
                return 0;
            }
        }
        return 0;
    }

    private ImportRequest buildScheduleConfig(SourceScheduleRequest request) {
        ImportRequest config = new ImportRequest();
        config.setDatasetId(request.getDatasetId());
        config.setPrefix(StringUtils.trimToNull(request.getPrefix()));
        config.setIncludeExtensions(normalizeExtensionList(request.getIncludeExtensions()));
        config.setExcludeExtensions(normalizeExtensionList(request.getExcludeExtensions()));
        config.setMaxObjects(request.getMaxObjects());
        config.setDeleteMissing(Boolean.TRUE.equals(request.getDeleteMissing()));
        return config;
    }

    private List<String> normalizeExtensionList(List<String> requested) {
        if (requested == null) {
            return null;
        }
        Set<String> normalized = normalizeExtensions(requested);
        if (normalized.isEmpty()) {
            return null;
        }
        return new ArrayList<>(normalized);
    }

    private MultimodalSourcePO requireSource(long projectCode, long id) {
        MultimodalSourcePO source = sourceDao.queryByIdAndProject(id, projectCode);
        if (source == null) {
            throw new MultimodalNotFoundException("文件源不存在: " + id);
        }
        return source;
    }

    private ValidatedSource validate(long projectCode, SourceRequest request, Long excludeId) {
        if (request == null) {
            throw new IllegalArgumentException("请求参数不能为空");
        }
        String name = StringUtils.trimToNull(request.getName());
        if (name == null) {
            throw new IllegalArgumentException("文件源名称不能为空");
        }
        if (sourceDao.existsName(projectCode, name, excludeId)) {
            throw new IllegalArgumentException("文件源名称已存在: " + name);
        }
        String type = StringUtils.defaultIfBlank(request.getType(), "").toUpperCase(Locale.ROOT);
        if (!MultimodalConstants.SOURCE_S3.equals(type) && !MultimodalConstants.SOURCE_OSS.equals(type)) {
            throw new IllegalArgumentException("文件源类型仅支持 S3 或 OSS");
        }
        String bucket = StringUtils.trimToNull(request.getBucket());
        if (bucket == null) {
            throw new IllegalArgumentException("bucket 不能为空");
        }
        if (MultimodalConstants.SOURCE_OSS.equals(type) && StringUtils.isBlank(request.getEndpoint())) {
            throw new IllegalArgumentException("OSS 必须配置 endpoint");
        }
        String accessKey = StringUtils.trimToNull(request.getAccessKey());
        if (accessKey == null) {
            throw new IllegalArgumentException("accessKey 不能为空");
        }
        if (excludeId == null && StringUtils.isBlank(request.getSecretKey())) {
            throw new IllegalArgumentException("secretKey 不能为空");
        }
        ValidatedSource values = new ValidatedSource();
        values.name = name;
        values.type = type;
        values.bucket = bucket;
        values.accessKey = accessKey;
        return values;
    }

    private Set<String> includeExtensions(List<String> requested) {
        if (requested == null || requested.isEmpty()) {
            return MultimodalConstants.supportedExtensions();
        }
        return normalizeExtensions(requested);
    }

    private Set<String> normalizeExtensions(List<String> requested) {
        Set<String> result = new HashSet<>();
        if (requested != null) {
            for (String extension : requested) {
                if (StringUtils.isNotBlank(extension)) {
                    result.add(extension.trim().toLowerCase(Locale.ROOT));
                }
            }
        }
        return result;
    }

    private String joinPrefix(String base, String prefix) {
        String left = StringUtils.strip(StringUtils.defaultString(base), "/");
        String right = StringUtils.strip(StringUtils.defaultString(prefix), "/");
        if (StringUtils.isBlank(left)) {
            return StringUtils.isBlank(right) ? "" : right + "/";
        }
        if (StringUtils.isBlank(right)) {
            return left + "/";
        }
        return left + "/" + right + "/";
    }

    private String fileName(String key) {
        int index = key.lastIndexOf('/');
        return index >= 0 ? key.substring(index + 1) : key;
    }

    private static class ValidatedSource {

        private String name;

        private String type;

        private String bucket;

        private String accessKey;
    }
}
