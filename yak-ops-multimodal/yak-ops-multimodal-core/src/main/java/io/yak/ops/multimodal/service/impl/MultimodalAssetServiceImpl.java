package io.yak.ops.multimodal.service.impl;

import io.yak.ops.common.service.BaseServiceImpl;
import io.yak.ops.dao.entity.MultimodalArtifactPO;
import io.yak.ops.dao.entity.MultimodalAssetPO;
import io.yak.ops.dao.entity.MultimodalAssetVersionPO;
import io.yak.ops.dao.entity.MultimodalChunkPO;
import io.yak.ops.dao.entity.MultimodalDatasetPO;
import io.yak.ops.dao.entity.MultimodalLineagePO;
import io.yak.ops.dao.entity.MultimodalRunPO;
import io.yak.ops.dao.repository.multimodal.MultimodalAssetDao;
import io.yak.ops.dao.repository.multimodal.MultimodalDatasetDao;
import io.yak.ops.dao.repository.multimodal.MultimodalLineageDao;
import io.yak.ops.multimodal.api.dto.AssetDownloadInfo;
import io.yak.ops.multimodal.api.vo.ArtifactVO;
import io.yak.ops.multimodal.api.vo.AssetDetailVO;
import io.yak.ops.multimodal.api.vo.AssetVO;
import io.yak.ops.multimodal.api.vo.AssetVersionVO;
import io.yak.ops.multimodal.api.vo.ChunkVO;
import io.yak.ops.multimodal.api.vo.LineageVO;
import io.yak.ops.multimodal.config.MultimodalProperties;
import io.yak.ops.multimodal.domain.MultimodalNotFoundException;
import io.yak.ops.multimodal.service.MultimodalAssetService;
import io.yak.ops.multimodal.service.MultimodalDatasetService;
import io.yak.ops.multimodal.service.MultimodalJobService;
import io.yak.ops.multimodal.storage.BlobStorageService;
import io.yak.ops.multimodal.support.MultimodalConstants;
import io.yak.ops.multimodal.support.MultimodalDigest;
import io.yak.ops.multimodal.support.MultimodalPayloadBuilder;
import io.yak.ops.multimodal.support.MultimodalViewFactory;

import org.apache.commons.lang3.StringUtils;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.multipart.MultipartFile;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Slf4j
@Service
@RequiredArgsConstructor
public class MultimodalAssetServiceImpl extends BaseServiceImpl implements MultimodalAssetService {

    private final MultimodalDatasetService datasetService;
    private final MultimodalDatasetDao datasetDao;
    private final MultimodalAssetDao assetDao;
    private final MultimodalLineageDao lineageDao;
    private final MultimodalJobService jobService;
    private final BlobStorageService blobStorageService;
    private final MultimodalPayloadBuilder payloadBuilder;
    private final MultimodalViewFactory viewFactory;
    private final MultimodalProperties properties;
    private final PlatformTransactionManager transactionManager;

    @Override
    public IPage<AssetVO> listAssets(long projectCode, Long datasetId, String keyword, String status, String modality,
                                     String viewer, boolean includePrivate, int pageNo, int pageSize) {
        List<Long> datasetIds = null;
        if (datasetId != null) {
            datasetService.requireVisible(projectCode, datasetId, viewer, includePrivate);
        } else if (!includePrivate) {
            datasetIds = datasetDao.listByProject(projectCode).stream()
                    .filter(dataset -> datasetService.isVisible(dataset, viewer, includePrivate))
                    .map(MultimodalDatasetPO::getId)
                    .collect(Collectors.toList());
        }
        IPage<MultimodalAssetPO> page = assetDao.queryAssetPage(
                new Page<MultimodalAssetPO>(pageNo, pageSize), projectCode, datasetId, datasetIds,
                StringUtils.trimToNull(keyword), StringUtils.trimToNull(status), StringUtils.trimToNull(modality));
        Page<AssetVO> result = new Page<>(page.getCurrent(), page.getSize(), page.getTotal());
        List<AssetVO> records = new ArrayList<>();
        for (MultimodalAssetPO asset : page.getRecords()) {
            MultimodalAssetVersionPO version = asset.getCurrentVersionId() == null ? null
                    : assetDao.queryVersionById(asset.getCurrentVersionId());
            records.add(viewFactory.toAssetVO(asset, version));
        }
        result.setRecords(records);
        return result;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public AssetVO upload(long projectCode, long datasetId, MultipartFile file, String userName) {
        if (file == null || file.isEmpty()) {
            throw new IllegalArgumentException("上传文件不能为空");
        }
        MultimodalDatasetPO dataset = datasetService.requireDataset(projectCode, datasetId);
        if (!MultimodalConstants.STATUS_ACTIVE.equalsIgnoreCase(dataset.getStatus())) {
            throw new IllegalArgumentException("数据集不可用");
        }
        if (StringUtils.isNotBlank(dataset.getPendingIndexTable())) {
            throw new IllegalArgumentException("数据集索引重建中，请稍后再试");
        }
        if (assetDao.countAssetsByDataset(projectCode, datasetId) >= properties.getMaxAssetsPerDataset()) {
            throw new IllegalArgumentException("数据集资产数量已达上限");
        }
        String filename = StringUtils.defaultIfBlank(file.getOriginalFilename(), "file");
        filename = new File(filename).getName();
        String extension = MultimodalConstants.extension(filename);
        String modality = MultimodalConstants.modality(extension);
        if (modality == null) {
            throw new IllegalArgumentException("暂不支持的文件类型: " + extension);
        }
        TempUpload temp = copyToTemp(file);
        try {
            MultimodalAssetVersionPO duplicated = assetDao.findVersionByDatasetAndSha(datasetId, temp.sha256);
            if (duplicated != null) {
                MultimodalAssetPO existing = assetDao.queryAssetByIdAndProject(
                        duplicated.getAssetId(), projectCode);
                if (existing != null
                        && !MultimodalConstants.STATUS_DELETING.equalsIgnoreCase(existing.getStatus())
                        && !MultimodalConstants.STATUS_DELETED.equalsIgnoreCase(existing.getStatus())) {
                    return viewFactory.toAssetVO(existing, duplicated);
                }
            }
            Date now = new Date();
            MultimodalAssetPO asset = new MultimodalAssetPO();
            asset.setProjectCode(projectCode);
            asset.setDatasetId(datasetId);
            asset.setName(StringUtils.left(filename, 500));
            asset.setModality(modality);
            asset.setMimeType(StringUtils.defaultIfBlank(MultimodalConstants.mimeType(extension),
                    file.getContentType()));
            asset.setExtension(extension);
            asset.setSourceType("UPLOAD");
            asset.setSourcePath(StringUtils.left(filename, 1000));
            asset.setStatus(MultimodalConstants.STATUS_PROCESSING);
            asset.setSensitivity(properties.getDefaultSensitivity());
            asset.setOwner(userName);
            asset.setCreateTime(now);
            asset.setUpdateTime(now);
            assetDao.insert(asset);

            String storageKey = rawKey(projectCode, asset.getId(), 1, temp.sha256, extension);
            try (InputStream input = new FileInputStream(temp.file)) {
                blobStorageService.store(input, storageKey);
            } catch (IOException exception) {
                throw new IllegalStateException("读取上传文件失败", exception);
            }
            MultimodalAssetVersionPO version = new MultimodalAssetVersionPO();
            version.setProjectCode(projectCode);
            version.setDatasetId(datasetId);
            version.setAssetId(asset.getId());
            version.setVersionNo(1);
            version.setSha256(temp.sha256);
            version.setSize(temp.size);
            version.setStorageKey(storageKey);
            version.setStatus(MultimodalConstants.STATUS_PROCESSING);
            version.setCreateTime(now);
            version.setUpdateTime(now);
            assetDao.insertVersion(version);
            asset.setCurrentVersionId(version.getId());
            asset.setCurrentVersionNo(version.getVersionNo());
            assetDao.updateById(asset);
            insertAssetVersionLineage(projectCode, asset.getId(), version.getId(), now);
            MultimodalRunPO run = jobService.createRun(projectCode, datasetId, "UPLOAD", userName);
            jobService.enqueue(projectCode, datasetId, run.getId(), asset.getId(), version.getId(),
                    MultimodalConstants.JOB_EXTRACT, payloadBuilder.extractPayload(dataset, asset, version, filename));
            jobService.refreshRun(run.getId());
            return viewFactory.toAssetVO(asset, version);
        } finally {
            if (temp.file != null && temp.file.exists()) {
                temp.file.delete();
            }
        }
    }

    @Override
    public AssetDetailVO detail(long projectCode, long assetId, String viewer, boolean includePrivate) {
        MultimodalAssetPO asset = assetDao.queryAssetByIdAndProject(assetId, projectCode);
        if (asset == null) {
            throw new MultimodalNotFoundException("资产不存在: " + assetId);
        }
        datasetService.requireVisible(projectCode, asset.getDatasetId(), viewer, includePrivate);
        MultimodalAssetVersionPO currentVersion = asset.getCurrentVersionId() == null ? null
                : assetDao.queryVersionById(asset.getCurrentVersionId());
        AssetDetailVO detail = new AssetDetailVO();
        detail.setAsset(viewFactory.toAssetVO(asset, currentVersion));
        List<MultimodalAssetVersionPO> versions = assetDao.listVersionsByAsset(assetId);
        List<Long> versionIds = new ArrayList<>();
        for (MultimodalAssetVersionPO version : versions) {
            versionIds.add(version.getId());
            AssetVersionVO vo = new AssetVersionVO();
            vo.setId(version.getId());
            vo.setVersionNo(version.getVersionNo());
            vo.setSha256(version.getSha256());
            vo.setSize(version.getSize());
            vo.setStatus(version.getStatus());
            vo.setError(version.getError());
            vo.setSourceEtag(version.getSourceEtag());
            vo.setSourceMtime(version.getSourceMtime());
            vo.setCreateTime(version.getCreateTime());
            vo.setUpdateTime(version.getUpdateTime());
            detail.getVersions().add(vo);
        }
        List<MultimodalArtifactPO> artifacts = assetDao.listArtifactsByAsset(assetId);
        List<Long> artifactIds = new ArrayList<>();
        for (MultimodalArtifactPO artifact : artifacts) {
            artifactIds.add(artifact.getId());
            ArtifactVO vo = new ArtifactVO();
            vo.setId(artifact.getId());
            vo.setVersionId(artifact.getVersionId());
            vo.setType(artifact.getType());
            vo.setFormat(artifact.getFormat());
            vo.setSha256(artifact.getSha256());
            vo.setSize(artifact.getSize());
            vo.setProcessor(artifact.getProcessor());
            vo.setProcessorVersion(artifact.getProcessorVersion());
            vo.setCreateTime(artifact.getCreateTime());
            detail.getArtifacts().add(vo);
        }
        if (currentVersion != null) {
            for (MultimodalChunkPO chunk : assetDao.listChunksByVersion(currentVersion.getId())) {
                ChunkVO vo = new ChunkVO();
                vo.setId(chunk.getId());
                vo.setVersionId(chunk.getVersionId());
                vo.setChunkNo(chunk.getChunkNo());
                vo.setModality(chunk.getModality());
                vo.setCharCount(chunk.getCharCount());
                vo.setIndexState(chunk.getIndexState());
                vo.setLocator(viewFactory.parseJson(chunk.getLocatorJson()));
                vo.setMetadata(viewFactory.parseMap(chunk.getMetadataJson()));
                detail.getChunks().add(vo);
            }
        }
        for (MultimodalLineagePO edge : lineageDao.listForAsset(projectCode, assetId, versionIds, artifactIds)) {
            LineageVO vo = new LineageVO();
            vo.setId(edge.getId());
            vo.setFromType(edge.getFromType());
            vo.setFromId(edge.getFromId());
            vo.setToType(edge.getToType());
            vo.setToId(edge.getToId());
            vo.setRelation(edge.getRelation());
            vo.setTransform(edge.getTransform());
            vo.setCreateTime(edge.getCreateTime());
            detail.getLineage().add(vo);
        }
        return detail;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public AssetVO reprocess(long projectCode, long assetId, String userName) {
        MultimodalAssetPO asset = assetDao.queryAssetByIdAndProjectForUpdate(assetId, projectCode);
        if (asset == null) {
            throw new MultimodalNotFoundException("资产不存在: " + assetId);
        }
        if (MultimodalConstants.STATUS_DELETING.equalsIgnoreCase(asset.getStatus())
                || MultimodalConstants.STATUS_DELETED.equalsIgnoreCase(asset.getStatus())) {
            throw new IllegalArgumentException("资产正在删除或已删除");
        }
        MultimodalDatasetPO dataset = datasetService.requireDataset(projectCode, asset.getDatasetId());
        if (!MultimodalConstants.STATUS_ACTIVE.equalsIgnoreCase(dataset.getStatus())) {
            throw new IllegalArgumentException("数据集不可用");
        }
        if (StringUtils.isNotBlank(dataset.getPendingIndexTable())) {
            throw new IllegalArgumentException("数据集索引重建中，请稍后再试");
        }
        MultimodalAssetVersionPO version = asset.getCurrentVersionId() == null ? null
                : assetDao.queryVersionById(asset.getCurrentVersionId());
        if (version == null) {
            throw new IllegalStateException("资产没有可重处理的版本");
        }
        jobService.cancelJobsForAsset(projectCode, assetId);
        List<MultimodalArtifactPO> artifacts = assetDao.listArtifactsByVersion(version.getId());
        List<String> artifactKeys = new ArrayList<>();
        for (MultimodalArtifactPO artifact : artifacts) {
            if (StringUtils.isNotBlank(artifact.getStorageKey())) {
                artifactKeys.add(artifact.getStorageKey());
            }
        }
        assetDao.deleteChunksByVersion(version.getId());
        assetDao.deleteArtifactsByVersion(version.getId());
        version.setStatus(MultimodalConstants.STATUS_PROCESSING);
        version.setError(null);
        version.setUpdateTime(new Date());
        assetDao.updateVersion(version);
        asset.setStatus(MultimodalConstants.STATUS_PROCESSING);
        asset.setLastError(null);
        asset.setUpdateTime(new Date());
        assetDao.updateById(asset);
        MultimodalRunPO run = jobService.createRun(projectCode, dataset.getId(), "REPROCESS", userName);
        jobService.enqueue(projectCode, dataset.getId(), run.getId(), asset.getId(), version.getId(),
                MultimodalConstants.JOB_EXTRACT,
                payloadBuilder.extractPayload(dataset, asset, version, asset.getName()));
        jobService.refreshRun(run.getId());
        deleteBlobsAfterCommit(artifactKeys);
        return viewFactory.toAssetVO(asset, version);
    }

    @Override
    public AssetDownloadInfo getDownloadInfo(long projectCode, long assetId, String viewer,
                                             boolean includePrivate) {
        MultimodalAssetPO asset = assetDao.queryAssetByIdAndProject(assetId, projectCode);
        if (asset == null) {
            throw new MultimodalNotFoundException("资产不存在: " + assetId);
        }
        datasetService.requireVisible(projectCode, asset.getDatasetId(), viewer, includePrivate);
        if (MultimodalConstants.STATUS_DELETING.equalsIgnoreCase(asset.getStatus())
                || MultimodalConstants.STATUS_DELETED.equalsIgnoreCase(asset.getStatus())) {
            throw new IllegalArgumentException("资产正在删除或已删除");
        }
        MultimodalAssetVersionPO version = asset.getCurrentVersionId() == null ? null
                : assetDao.queryVersionById(asset.getCurrentVersionId());
        if (version == null || StringUtils.isBlank(version.getStorageKey())) {
            throw new IllegalStateException("资产没有可下载的文件版本");
        }
        AssetDownloadInfo info = new AssetDownloadInfo();
        info.setFileName(asset.getName());
        info.setMimeType(StringUtils.defaultIfBlank(asset.getMimeType(), "application/octet-stream"));
        info.setStorageKey(version.getStorageKey());
        return info;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void delete(long projectCode, long assetId, String userName) {
        MultimodalAssetPO asset = assetDao.queryAssetByIdAndProjectForUpdate(assetId, projectCode);
        if (asset == null) {
            throw new MultimodalNotFoundException("资产不存在: " + assetId);
        }
        if (MultimodalConstants.STATUS_DELETING.equalsIgnoreCase(asset.getStatus())) {
            return;
        }
        jobService.cancelJobsForAsset(projectCode, assetId);
        Date now = new Date();
        asset.setStatus(MultimodalConstants.STATUS_DELETING);
        asset.setUpdateTime(now);
        assetDao.updateById(asset);
        MultimodalRunPO run = jobService.createRun(projectCode, asset.getDatasetId(), "DELETE", userName);
        Map<String, Object> payload = new HashMap<>();
        payload.put("assetId", assetId);
        jobService.enqueue(projectCode, asset.getDatasetId(), run.getId(), assetId, asset.getCurrentVersionId(),
                MultimodalConstants.JOB_CLEANUP, payload);
        jobService.refreshRun(run.getId());
    }

    @Override
    public Map<String, Object> batchReprocess(long projectCode, List<Long> assetIds, String userName) {
        return runBatch(projectCode, assetIds, userName, true);
    }

    @Override
    public Map<String, Object> batchDelete(long projectCode, List<Long> assetIds, String userName) {
        return runBatch(projectCode, assetIds, userName, false);
    }

    private Map<String, Object> runBatch(long projectCode, List<Long> assetIds, String userName,
                                         boolean reprocess) {
        if (assetIds == null || assetIds.isEmpty()) {
            throw new IllegalArgumentException("assetIds 不能为空");
        }
        Set<Long> uniqueIds = new LinkedHashSet<>();
        for (Long assetId : assetIds) {
            if (assetId != null && assetId > 0) {
                uniqueIds.add(assetId);
            }
        }
        if (uniqueIds.isEmpty()) {
            throw new IllegalArgumentException("assetIds 不能为空");
        }
        if (uniqueIds.size() > properties.getMaxBatchSize()) {
            throw new IllegalArgumentException("单次批量操作数量不能超过 " + properties.getMaxBatchSize());
        }
        TransactionTemplate template = new TransactionTemplate(transactionManager);
        int submitted = 0;
        int skipped = 0;
        int failed = 0;
        List<Map<String, Object>> errors = new ArrayList<>();
        for (Long assetId : uniqueIds) {
            try {
                template.execute(status -> {
                    if (reprocess) {
                        reprocess(projectCode, assetId, userName);
                    } else {
                        delete(projectCode, assetId, userName);
                    }
                    return null;
                });
                submitted++;
            } catch (MultimodalNotFoundException exception) {
                skipped++;
            } catch (RuntimeException exception) {
                failed++;
                if (errors.size() < 50) {
                    Map<String, Object> item = new HashMap<>();
                    item.put("assetId", assetId);
                    item.put("error", exception.getMessage());
                    errors.add(item);
                }
            }
        }
        Map<String, Object> result = new HashMap<>();
        result.put("submitted", submitted);
        result.put("skipped", skipped);
        result.put("failed", failed);
        result.put("errors", errors);
        return result;
    }

    private void deleteBlobsAfterCommit(List<String> keys) {
        if (keys == null || keys.isEmpty()) {
            return;
        }
        Runnable task = () -> {
            for (String key : keys) {
                try {
                    if (blobStorageService.exists(key)) {
                        blobStorageService.delete(key);
                    }
                } catch (Exception exception) {
                    log.warn("清理产物文件失败 key={}: {}", key, exception.getMessage());
                }
            }
        };
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {

                @Override
                public void afterCommit() {
                    task.run();
                }
            });
        } else {
            task.run();
        }
    }

    private void insertAssetVersionLineage(long projectCode, long assetId, long versionId, Date now) {
        MultimodalLineagePO edge = new MultimodalLineagePO();
        edge.setProjectCode(projectCode);
        edge.setFromType("ASSET");
        edge.setFromId(assetId);
        edge.setToType("ASSET_VERSION");
        edge.setToId(versionId);
        edge.setRelation("VERSIONED");
        edge.setTransform("INGEST");
        edge.setCreateTime(now);
        lineageDao.insert(edge);
    }

    private String rawKey(long projectCode, long assetId, int versionNo, String sha256, String extension) {
        return "multimodal/" + projectCode + "/raw/" + assetId + "/v" + versionNo + "/" + sha256 + "." + extension;
    }

    private TempUpload copyToTemp(MultipartFile file) {
        File temp = null;
        try {
            temp = File.createTempFile("yak-mm-upload-", ".tmp");
            long size = 0L;
            byte[] buffer = new byte[8192];
            try (InputStream input = file.getInputStream(); FileOutputStream output = new FileOutputStream(temp)) {
                int read;
                while ((read = input.read(buffer)) >= 0) {
                    if (read == 0) {
                        continue;
                    }
                    size += read;
                    if (size > properties.getMaxUploadBytes()) {
                        throw new IllegalArgumentException("文件超过大小限制: " + properties.getMaxUploadBytes());
                    }
                    output.write(buffer, 0, read);
                }
            }
            TempUpload upload = new TempUpload();
            upload.file = temp;
            upload.size = size;
            upload.sha256 = MultimodalDigest.sha256(temp);
            return upload;
        } catch (IOException exception) {
            deleteTempQuietly(temp);
            throw new IllegalStateException("保存上传文件失败: " + exception.getMessage(), exception);
        } catch (RuntimeException exception) {
            deleteTempQuietly(temp);
            throw exception;
        }
    }

    private void deleteTempQuietly(File temp) {
        if (temp != null && temp.exists()) {
            temp.delete();
        }
    }

    private static class TempUpload {

        private File file;

        private long size;

        private String sha256;
    }
}
