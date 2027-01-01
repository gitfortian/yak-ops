package io.yak.ops.multimodal.service.impl;

import io.yak.ops.common.service.BaseServiceImpl;
import io.yak.ops.common.utils.JSONUtils;
import io.yak.ops.dao.entity.DataSource;
import io.yak.ops.dao.entity.MultimodalArtifactPO;
import io.yak.ops.dao.entity.MultimodalAssetPO;
import io.yak.ops.dao.entity.MultimodalAssetVersionPO;
import io.yak.ops.dao.entity.MultimodalChunkPO;
import io.yak.ops.dao.entity.MultimodalDatasetPO;
import io.yak.ops.dao.entity.MultimodalJobPO;
import io.yak.ops.dao.entity.MultimodalLineagePO;
import io.yak.ops.dao.entity.MultimodalProviderPO;
import io.yak.ops.dao.repository.multimodal.MultimodalAssetDao;
import io.yak.ops.dao.repository.multimodal.MultimodalDatasetDao;
import io.yak.ops.dao.repository.multimodal.MultimodalLineageDao;
import io.yak.ops.dao.repository.multimodal.MultimodalProviderDao;
import io.yak.ops.dao.repository.multimodal.MultimodalScanDao;
import io.yak.ops.multimodal.api.dto.DatasetConfig;
import io.yak.ops.multimodal.config.MultimodalProperties;
import io.yak.ops.multimodal.content.ChunkDraft;
import io.yak.ops.multimodal.content.ContentChunker;
import io.yak.ops.multimodal.content.ContentIr;
import io.yak.ops.multimodal.index.IndexChunk;
import io.yak.ops.multimodal.index.RetrievalIndex;
import io.yak.ops.multimodal.provider.AsrProvider;
import io.yak.ops.multimodal.provider.AsrResult;
import io.yak.ops.multimodal.provider.EmbeddingProvider;
import io.yak.ops.multimodal.service.MultimodalProcessingService;
import io.yak.ops.multimodal.storage.BlobStorageService;
import io.yak.ops.multimodal.support.MultimodalConstants;
import io.yak.ops.multimodal.support.MultimodalIndexSupport;
import io.yak.ops.multimodal.support.MultimodalViewFactory;

import org.apache.commons.lang3.StringUtils;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Slf4j
@Service
@RequiredArgsConstructor
public class MultimodalProcessingServiceImpl extends BaseServiceImpl implements MultimodalProcessingService {

    private final MultimodalDatasetDao datasetDao;
    private final MultimodalAssetDao assetDao;
    private final MultimodalLineageDao lineageDao;
    private final MultimodalProviderDao providerDao;
    private final MultimodalScanDao scanDao;
    private final MultimodalIndexSupport indexSupport;
    private final BlobStorageService blobStorageService;
    private final EmbeddingProvider embeddingProvider;
    private final AsrProvider asrProvider;
    private final RetrievalIndex retrievalIndex;
    private final ContentChunker contentChunker;
    private final MultimodalViewFactory viewFactory;
    private final MultimodalProperties properties;

    @Override
    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> processEnrichIndex(MultimodalJobPO job) {
        MultimodalDatasetPO dataset = requireDataset(job);
        MultimodalDatasetPO indexDataset = StringUtils.isNotBlank(dataset.getPendingIndexTable())
                ? indexSupport.withIndexTable(dataset, dataset.getPendingIndexTable())
                : dataset;
        MultimodalAssetPO asset = assetDao.queryAssetByIdAndProjectForUpdate(
                job.getAssetId(), job.getProjectCode());
        MultimodalAssetVersionPO version = assetDao.queryVersionById(job.getVersionId());
        if (asset == null || version == null) {
            throw new IllegalStateException("资产或版本不存在");
        }
        if (MultimodalConstants.STATUS_DELETING.equalsIgnoreCase(asset.getStatus())
                || MultimodalConstants.STATUS_DELETED.equalsIgnoreCase(asset.getStatus())
                || !version.getId().equals(asset.getCurrentVersionId())) {
            Map<String, Object> stale = new HashMap<>();
            stale.put("stale", true);
            stale.put("chunks", 0);
            return stale;
        }
        List<MultimodalArtifactPO> artifacts = assetDao.listArtifactsByVersion(version.getId());
        MultimodalArtifactPO contentIrArtifact = null;
        MultimodalArtifactPO audioArtifact = null;
        for (MultimodalArtifactPO artifact : artifacts) {
            if (MultimodalConstants.ARTIFACT_CONTENT_IR.equals(artifact.getType())) {
                contentIrArtifact = artifact;
            } else if (MultimodalConstants.ARTIFACT_AUDIO_WAV.equals(artifact.getType())) {
                audioArtifact = artifact;
            }
        }
        if (contentIrArtifact == null) {
            throw new IllegalStateException("缺少 CONTENT_IR 解析产物");
        }
        String contentJson = blobStorageService.readString(contentIrArtifact.getStorageKey());
        ContentIr ir = JSONUtils.parseObject(contentJson, ContentIr.class);
        if (ir == null) {
            throw new IllegalStateException("解析产物为空");
        }
        if (ir.getSegments() == null) {
            ir.setSegments(new ArrayList<>());
        }
        applyAsr(job, dataset, asset, ir, audioArtifact);

        DatasetConfig config = viewFactory.parseConfig(dataset.getConfigJson());
        List<ChunkDraft> drafts = contentChunker.chunk(ir, config);
        if (drafts.isEmpty()) {
            throw new IllegalStateException("解析产物没有可索引文本");
        }
        List<List<Float>> embeddings = null;
        MultimodalProviderPO embeddingProviderPo = null;
        if (dataset.getEmbeddingProviderId() != null) {
            embeddingProviderPo = providerDao.queryByIdAndProject(
                    dataset.getEmbeddingProviderId(), job.getProjectCode());
            if (embeddingProviderPo == null) {
                throw new IllegalStateException("Embedding Provider 不存在");
            }
            embeddings = embedAll(embeddingProviderPo, drafts);
        }
        DataSource dataSource = indexSupport.requireDorisDataSource(job.getProjectCode(), indexDataset);
        Integer dimensions = embeddingProviderPo == null ? null : embeddingProviderPo.getDimensions();
        ensureIndexTable(indexDataset);
        retrievalIndex.ensureTable(indexDataset, dataSource, dimensions);

        Date now = new Date();
        assetDao.deleteChunksByAsset(asset.getId());
        lineageDao.deleteChunkEdgesByVersion(job.getProjectCode(), version.getId());
        List<IndexChunk> indexChunks = new ArrayList<>(drafts.size());
        int chunkNo = 0;
        for (ChunkDraft draft : drafts) {
            String chunkId = "a" + asset.getId() + "-v" + version.getId() + "-c" + chunkNo;
            MultimodalChunkPO chunk = new MultimodalChunkPO();
            chunk.setProjectCode(job.getProjectCode());
            chunk.setDatasetId(dataset.getId());
            chunk.setAssetId(asset.getId());
            chunk.setVersionId(version.getId());
            chunk.setArtifactId(contentIrArtifact.getId());
            chunk.setChunkNo(chunkNo);
            chunk.setModality(draft.getModality());
            chunk.setTextHash(draft.getTextHash());
            chunk.setCharCount(draft.getCharCount());
            chunk.setLocatorJson(draft.getLocatorJson());
            chunk.setMetadataJson(draft.getMetadataJson());
            chunk.setIndexState("INDEXED");
            chunk.setCreateTime(now);
            assetDao.insertChunk(chunk);
            MultimodalLineagePO chunkEdge = new MultimodalLineagePO();
            chunkEdge.setProjectCode(job.getProjectCode());
            chunkEdge.setFromType("ASSET_VERSION");
            chunkEdge.setFromId(version.getId());
            chunkEdge.setToType("CHUNK");
            chunkEdge.setToId(chunk.getId());
            chunkEdge.setRelation("CHUNKED");
            chunkEdge.setTransform("chunk-" + chunkNo);
            chunkEdge.setCreateTime(now);
            lineageDao.insert(chunkEdge);

            IndexChunk indexChunk = new IndexChunk();
            indexChunk.setChunkId(chunkId);
            indexChunk.setAssetId(asset.getId());
            indexChunk.setVersionId(version.getId());
            indexChunk.setModality(draft.getModality());
            indexChunk.setText(draft.getText());
            indexChunk.setLocatorJson(draft.getLocatorJson());
            indexChunk.setMetadataJson(draft.getMetadataJson());
            if (embeddings != null) {
                indexChunk.setEmbedding(embeddings.get(chunkNo));
            }
            indexChunks.add(indexChunk);
            chunkNo++;
        }
        retrievalIndex.replaceAssetChunks(indexDataset, dataSource, asset.getId(), version.getId(), indexChunks);

        MultimodalLineagePO edge = new MultimodalLineagePO();
        edge.setProjectCode(job.getProjectCode());
        edge.setFromType("ASSET_VERSION");
        edge.setFromId(version.getId());
        edge.setToType("DATASET");
        edge.setToId(dataset.getId());
        edge.setRelation("INDEXED");
        edge.setTransform("ENRICH_INDEX");
        edge.setMetadataJson("{\"chunks\":" + drafts.size() + "}");
        edge.setCreateTime(now);
        lineageDao.insert(edge);

        version.setStatus(MultimodalConstants.STATUS_READY);
        version.setError(null);
        version.setUpdateTime(now);
        assetDao.updateVersion(version);
        asset.setStatus(MultimodalConstants.STATUS_READY);
        asset.setLastError(null);
        asset.setUpdateTime(now);
        assetDao.updateById(asset);

        Map<String, Object> result = new HashMap<>();
        result.put("chunks", drafts.size());
        result.put("indexTable", indexDataset.getIndexTable());
        if (dimensions != null) {
            result.put("dimensions", dimensions);
        }
        return result;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void cleanupAsset(long projectCode, long datasetId, long assetId) {
        MultimodalDatasetPO dataset = datasetDao.queryByIdAndProject(datasetId, projectCode);
        MultimodalAssetPO asset = assetDao.queryAssetByIdAndProjectForUpdate(assetId, projectCode);
        if (asset == null) {
            finalizeDatasetDeletionIfEmpty(projectCode, datasetId);
            return;
        }
        if (!MultimodalConstants.STATUS_DELETING.equalsIgnoreCase(asset.getStatus())) {
            return;
        }
        List<MultimodalAssetVersionPO> versions = assetDao.listVersionsByAsset(assetId);
        List<MultimodalArtifactPO> artifacts = assetDao.listArtifactsByAsset(assetId);
        if (dataset != null) {
            DataSource dataSource = indexSupport.requireDorisDataSource(projectCode, dataset);
            if (StringUtils.isNotBlank(dataset.getIndexTable())) {
                retrievalIndex.deleteAsset(dataset, dataSource, assetId);
            }
            if (StringUtils.isNotBlank(dataset.getPendingIndexTable())) {
                retrievalIndex.deleteAsset(
                        indexSupport.withIndexTable(dataset, dataset.getPendingIndexTable()),
                        dataSource, assetId);
            }
        }
        for (MultimodalArtifactPO artifact : artifacts) {
            deleteBlob(artifact.getStorageKey());
        }
        for (MultimodalAssetVersionPO version : versions) {
            deleteBlob(version.getStorageKey());
        }
        List<Long> versionIds = new ArrayList<>();
        for (MultimodalAssetVersionPO version : versions) {
            versionIds.add(version.getId());
        }
        List<Long> artifactIds = new ArrayList<>();
        for (MultimodalArtifactPO artifact : artifacts) {
            artifactIds.add(artifact.getId());
        }
        lineageDao.deleteByAsset(projectCode, assetId, versionIds, artifactIds);
        assetDao.deleteChunksByAsset(assetId);
        assetDao.deleteArtifactsByAsset(assetId);
        assetDao.deleteVersionsByAsset(assetId);
        assetDao.deleteById(assetId);
        finalizeDatasetDeletionIfEmpty(projectCode, datasetId);
    }

    private void finalizeDatasetDeletionIfEmpty(long projectCode, long datasetId) {
        MultimodalDatasetPO dataset = datasetDao.queryByIdAndProjectForUpdate(datasetId, projectCode);
        if (dataset == null || !MultimodalConstants.STATUS_DELETING.equalsIgnoreCase(dataset.getStatus())
                || assetDao.countAssetsByDataset(projectCode, datasetId) > 0) {
            return;
        }
        DataSource dataSource = indexSupport.requireDorisDataSource(projectCode, dataset);
        if (StringUtils.isNotBlank(dataset.getIndexTable())) {
            retrievalIndex.dropTable(dataset.getIndexTable(), dataSource);
        }
        if (StringUtils.isNotBlank(dataset.getPendingIndexTable())) {
            retrievalIndex.dropTable(dataset.getPendingIndexTable(), dataSource);
        }
        scanDao.deleteByDataset(projectCode, datasetId);
        datasetDao.deleteById(datasetId);
    }

    private void applyAsr(MultimodalJobPO job, MultimodalDatasetPO dataset, MultimodalAssetPO asset,
                          ContentIr ir, MultimodalArtifactPO audioArtifact) {
        boolean audio = MultimodalConstants.MODALITY_AUDIO.equals(asset.getModality());
        boolean video = MultimodalConstants.MODALITY_VIDEO.equals(asset.getModality());
        if (!audio && !video) {
            return;
        }
        if (dataset.getAsrProviderId() == null) {
            if (audio) {
                throw new IllegalStateException("音频处理需要在数据集中配置 ASR Provider");
            }
            return;
        }
        if (audioArtifact == null) {
            if (audio) {
                throw new IllegalStateException("缺少音频抽取产物");
            }
            return;
        }
        MultimodalProviderPO provider = providerDao.queryByIdAndProject(
                dataset.getAsrProviderId(), job.getProjectCode());
        if (provider == null) {
            throw new IllegalStateException("ASR Provider 不存在");
        }
        if (!MultimodalConstants.PROVIDER_ASR.equalsIgnoreCase(provider.getType())) {
            throw new IllegalStateException("ASR Provider 类型不匹配");
        }
        byte[] audioBytes = blobStorageService.readBytes(audioArtifact.getStorageKey());
        AsrResult transcription = asrProvider.transcribe(provider, audioBytes, "audio.wav");
        List<ContentIr.ContentSegment> transcript = new ArrayList<>();
        if (transcription.getSegments() != null && !transcription.getSegments().isEmpty()) {
            for (AsrResult.AsrSegment asrSegment : transcription.getSegments()) {
                if (StringUtils.isBlank(asrSegment.getText())) {
                    continue;
                }
                ContentIr.ContentSegment segment = new ContentIr.ContentSegment();
                segment.setType("AUDIO");
                segment.setText(asrSegment.getText().trim());
                ContentIr.Locator locator = new ContentIr.Locator();
                locator.setTimeFromMs(asrSegment.getStartMs());
                locator.setTimeToMs(asrSegment.getEndMs());
                segment.setLocator(locator);
                transcript.add(segment);
            }
        }
        if (transcript.isEmpty() && StringUtils.isNotBlank(transcription.getText())) {
            ContentIr.ContentSegment segment = new ContentIr.ContentSegment();
            segment.setType("AUDIO");
            segment.setText(transcription.getText().trim());
            ContentIr.Locator locator = new ContentIr.Locator();
            locator.setTimeFromMs(0L);
            locator.setTimeToMs(transcription.getDurationMs());
            segment.setLocator(locator);
            transcript.add(segment);
        }
        if (audio) {
            ir.setSegments(transcript);
            return;
        }
        List<ContentIr.ContentSegment> merged = new ArrayList<>(ir.getSegments());
        merged.addAll(transcript);
        merged.sort(Comparator.comparingLong(segment -> timeStart(segment)));
        ir.setSegments(merged);
    }

    private long timeStart(ContentIr.ContentSegment segment) {
        if (segment.getLocator() == null || segment.getLocator().getTimeFromMs() == null) {
            return 0L;
        }
        return segment.getLocator().getTimeFromMs();
    }

    private List<List<Float>> embedAll(MultimodalProviderPO provider, List<ChunkDraft> drafts) {
        if (!MultimodalConstants.PROVIDER_EMBEDDING.equalsIgnoreCase(provider.getType())) {
            throw new IllegalStateException("Embedding Provider 类型不匹配");
        }
        List<List<Float>> result = new ArrayList<>(drafts.size());
        int batchSize = Math.max(1, properties.getEmbeddingBatchSize());
        for (int start = 0; start < drafts.size(); start += batchSize) {
            int end = Math.min(drafts.size(), start + batchSize);
            List<String> texts = new ArrayList<>(end - start);
            for (int i = start; i < end; i++) {
                texts.add(drafts.get(i).getText());
            }
            List<List<Float>> vectors = embeddingProvider.embed(provider, texts);
            if (vectors == null || vectors.size() != texts.size()) {
                throw new IllegalStateException("Embedding 服务返回的向量数量不一致");
            }
            for (List<Float> vector : vectors) {
                if (vector == null || vector.isEmpty()) {
                    throw new IllegalStateException("Embedding 服务返回空向量");
                }
                if (provider.getDimensions() != null && vector.size() != provider.getDimensions()) {
                    throw new IllegalStateException("Embedding 向量维度与配置不一致");
                }
                result.add(vector);
            }
        }
        return result;
    }

    private void ensureIndexTable(MultimodalDatasetPO dataset) {
        if (StringUtils.isBlank(dataset.getIndexTable())) {
            int generation = dataset.getIndexGeneration() == null ? 1 : dataset.getIndexGeneration();
            String table = "yak_ops_mm_chunks_" + dataset.getId() + "_" + generation;
            dataset.setIndexGeneration(generation);
            dataset.setIndexTable(table);
            dataset.setUpdateTime(new Date());
            datasetDao.updateIndexTable(dataset.getId(), dataset.getProjectCode(), generation, table,
                    dataset.getUpdateTime());
        }
    }

    private MultimodalDatasetPO requireDataset(MultimodalJobPO job) {
        MultimodalDatasetPO dataset = datasetDao.queryByIdAndProject(job.getDatasetId(), job.getProjectCode());
        if (dataset == null) {
            throw new IllegalStateException("数据集不存在: " + job.getDatasetId());
        }
        return dataset;
    }

    private void deleteBlob(String storageKey) {
        if (StringUtils.isBlank(storageKey)) {
            return;
        }
        if (blobStorageService.exists(storageKey)) {
            blobStorageService.delete(storageKey);
        }
    }
}
