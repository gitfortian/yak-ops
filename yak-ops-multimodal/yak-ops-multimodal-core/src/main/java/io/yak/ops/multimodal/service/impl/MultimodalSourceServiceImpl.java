package io.yak.ops.multimodal.service.impl;

import io.yak.ops.common.service.BaseServiceImpl;
import io.yak.ops.dao.entity.MultimodalAssetPO;
import io.yak.ops.dao.entity.MultimodalAssetVersionPO;
import io.yak.ops.dao.entity.MultimodalDatasetPO;
import io.yak.ops.dao.entity.MultimodalLineagePO;
import io.yak.ops.dao.entity.MultimodalRunPO;
import io.yak.ops.dao.entity.MultimodalSourcePO;
import io.yak.ops.dao.repository.multimodal.MultimodalAssetDao;
import io.yak.ops.dao.repository.multimodal.MultimodalLineageDao;
import io.yak.ops.dao.repository.multimodal.MultimodalSourceDao;
import io.yak.ops.multimodal.api.dto.ImportRequest;
import io.yak.ops.multimodal.api.dto.SourceRequest;
import io.yak.ops.multimodal.api.dto.SourceScheduleRequest;
import io.yak.ops.multimodal.api.vo.RunVO;
import io.yak.ops.multimodal.api.vo.SourceVO;
import io.yak.ops.multimodal.config.MultimodalProperties;
import io.yak.ops.multimodal.domain.MultimodalNotFoundException;
import io.yak.ops.multimodal.service.MultimodalDatasetService;
import io.yak.ops.multimodal.service.MultimodalJobService;
import io.yak.ops.multimodal.service.MultimodalSourceService;
import io.yak.ops.multimodal.source.FileSourceConnector;
import io.yak.ops.multimodal.source.RemoteObject;
import io.yak.ops.multimodal.source.SourceConnectorRegistry;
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
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Slf4j
@Service
@RequiredArgsConstructor
public class MultimodalSourceServiceImpl extends BaseServiceImpl implements MultimodalSourceService {

    private final MultimodalSourceDao sourceDao;
    private final MultimodalAssetDao assetDao;
    private final MultimodalLineageDao lineageDao;
    private final MultimodalDatasetService datasetService;
    private final MultimodalJobService jobService;
    private final BlobStorageService blobStorageService;
    private final SourceConnectorRegistry connectorRegistry;
    private final MultimodalPayloadBuilder payloadBuilder;
    private final MultimodalViewFactory viewFactory;
    private final MultimodalProperties properties;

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
        if (request.getMaxObjects() != null && request.getMaxObjects() <= 0) {
            throw new IllegalArgumentException("最大对象数必须大于 0");
        }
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
        int limit = maxObjects == null ? properties.getMaxObjectsPerImport() : Math.max(1, maxObjects);
        return connector.list(source, joinPrefix(source.getBasePrefix(), prefix), limit);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public RunVO importObjects(long projectCode, long id, ImportRequest request, String userName) {
        return doImport(projectCode, id, request, userName, "IMPORT");
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public RunVO runScheduledScan(long projectCode, long sourceId) {
        MultimodalSourcePO source = requireSource(projectCode, sourceId);
        if (!Boolean.TRUE.equals(source.getScheduleEnabled())) {
            return null;
        }
        ImportRequest config = viewFactory.parseImportRequest(source.getScheduleConfigJson());
        if (config == null || config.getDatasetId() == null) {
            throw new IllegalArgumentException("定时同步未配置导入数据集");
        }
        return doImport(projectCode, sourceId, config,
                StringUtils.defaultIfBlank(source.getOwner(), "system"), "SCHEDULE");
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
    public void recordScheduledScan(long sourceId, String status, String message, Long runId) {
        sourceDao.updateScanResult(sourceId, new Date(), status,
                StringUtils.left(StringUtils.defaultString(message), 1000), runId);
    }

    private RunVO doImport(long projectCode, long id, ImportRequest request, String userName, String triggerType) {
        if (request == null || request.getDatasetId() == null) {
            throw new IllegalArgumentException("datasetId 不能为空");
        }
        MultimodalSourcePO source = requireSource(projectCode, id);
        MultimodalDatasetPO dataset = datasetService.requireDataset(projectCode, request.getDatasetId());
        if (!MultimodalConstants.STATUS_ACTIVE.equalsIgnoreCase(dataset.getStatus())) {
            throw new IllegalArgumentException("数据集不可用");
        }
        FileSourceConnector connector = connectorRegistry.require(source);
        int maxObjects = request.getMaxObjects() == null
                ? properties.getMaxObjectsPerImport()
                : Math.max(1, request.getMaxObjects());
        String prefix = joinPrefix(source.getBasePrefix(), request.getPrefix());
        List<RemoteObject> objects = connector.list(source, prefix, maxObjects);
        if (Boolean.TRUE.equals(request.getDeleteMissing()) && objects.size() >= maxObjects) {
            throw new IllegalArgumentException("对象数量达到最大扫描数量，无法确认全量列表，不能执行删除同步");
        }
        Set<String> listedKeys = objects.stream().map(RemoteObject::getKey).collect(Collectors.toSet());
        Set<String> extensions = includeExtensions(request.getIncludeExtensions());
        Set<String> excluded = normalizeExtensions(request.getExcludeExtensions());
        MultimodalRunPO run = jobService.createRun(projectCode, dataset.getId(), triggerType, userName);
        int imported = 0;
        int skipped = 0;
        int failed = 0;
        int deleted = 0;
        for (RemoteObject object : objects) {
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
            try {
                boolean created = importObject(projectCode, dataset, source, connector, object, extension,
                        modality, userName, run.getId());
                if (created) {
                    imported++;
                } else {
                    skipped++;
                }
            } catch (Exception exception) {
                failed++;
                log.warn("导入对象失败 sourceId={} key={}: {}", source.getId(), object.getKey(),
                        exception.getMessage());
            }
        }
        if (Boolean.TRUE.equals(request.getDeleteMissing())) {
            List<MultimodalAssetPO> assets = assetDao.listAssetsByDataset(projectCode, dataset.getId());
            for (MultimodalAssetPO asset : assets) {
                if (!"SOURCE".equalsIgnoreCase(asset.getSourceType())
                        || asset.getSourceId() == null || !asset.getSourceId().equals(source.getId())
                        || StringUtils.isBlank(asset.getSourcePath())
                        || !asset.getSourcePath().startsWith(prefix)
                        || listedKeys.contains(asset.getSourcePath())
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
                jobService.enqueue(projectCode, dataset.getId(), run.getId(), asset.getId(),
                        asset.getCurrentVersionId(), MultimodalConstants.JOB_CLEANUP, cleanupPayload);
                deleted++;
            }
        }
        jobService.refreshRun(run.getId());
        Map<String, Object> counters = new HashMap<>();
        counters.put("objects", objects.size());
        counters.put("imported", imported);
        counters.put("skipped", skipped);
        counters.put("failed", failed);
        counters.put("deleted", deleted);
        jobService.mergeRunCounters(run.getId(), counters);
        return jobService.getRun(projectCode, run.getId());
    }

    private boolean importObject(long projectCode, MultimodalDatasetPO dataset, MultimodalSourcePO source,
                                 FileSourceConnector connector, RemoteObject object, String extension,
                                 String modality, String userName, long runId) throws Exception {
        MultimodalAssetPO existing = assetDao.findAssetBySource(
                projectCode, dataset.getId(), source.getId(), object.getKey());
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
                asset.setSourcePath(StringUtils.left(object.getKey(), 1000));
                asset.setStatus(MultimodalConstants.STATUS_PROCESSING);
                asset.setSensitivity(properties.getDefaultSensitivity());
                asset.setOwner(userName);
                asset.setCreateTime(now);
                asset.setUpdateTime(now);
                assetDao.insert(asset);
                versionNo = 1;
            } else {
                asset = existing;
                versionNo = (existing.getCurrentVersionNo() == null ? 0 : existing.getCurrentVersionNo()) + 1;
            }
            String storageKey = "multimodal/" + projectCode + "/raw/" + asset.getId() + "/v" + versionNo
                    + "/" + sha256 + "." + extension;
            try (InputStream input = new FileInputStream(temp)) {
                blobStorageService.store(input, storageKey);
            }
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
        } finally {
            if (temp.exists()) {
                Files.deleteIfExists(temp.toPath());
            }
        }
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
