package io.yak.ops.multimodal.service.impl;

import io.yak.ops.common.service.BaseServiceImpl;
import io.yak.ops.dao.entity.DataSource;
import io.yak.ops.dao.entity.MultimodalAssetPO;
import io.yak.ops.dao.entity.MultimodalDatasetPO;
import io.yak.ops.dao.entity.MultimodalProviderPO;
import io.yak.ops.dao.repository.multimodal.MultimodalAssetDao;
import io.yak.ops.dao.repository.multimodal.MultimodalProviderDao;
import io.yak.ops.multimodal.api.dto.SearchRequest;
import io.yak.ops.multimodal.api.vo.SearchHit;
import io.yak.ops.multimodal.api.vo.SearchResponse;
import io.yak.ops.multimodal.config.MultimodalProperties;
import io.yak.ops.multimodal.index.IndexChunk;
import io.yak.ops.multimodal.index.RetrievalIndex;
import io.yak.ops.multimodal.provider.EmbeddingProvider;
import io.yak.ops.multimodal.service.MultimodalDatasetService;
import io.yak.ops.multimodal.service.MultimodalRetrievalService;
import io.yak.ops.multimodal.support.MultimodalConstants;
import io.yak.ops.multimodal.support.MultimodalIndexSupport;
import io.yak.ops.multimodal.support.MultimodalViewFactory;

import org.apache.commons.lang3.StringUtils;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.springframework.stereotype.Service;

import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
public class MultimodalRetrievalServiceImpl extends BaseServiceImpl implements MultimodalRetrievalService {

    private static final int RRF_K = 60;

    private final MultimodalDatasetService datasetService;
    private final MultimodalProviderDao providerDao;
    private final MultimodalIndexSupport indexSupport;
    private final MultimodalAssetDao assetDao;
    private final EmbeddingProvider embeddingProvider;
    private final RetrievalIndex retrievalIndex;
    private final MultimodalViewFactory viewFactory;
    private final MultimodalProperties properties;

    @Override
    public SearchResponse search(long projectCode, long datasetId, SearchRequest request, String viewer,
                                 boolean includePrivate) {
        if (request == null || StringUtils.isBlank(request.getQuery())) {
            throw new IllegalArgumentException("检索 query 不能为空");
        }
        MultimodalDatasetPO dataset = datasetService.requireVisible(projectCode, datasetId, viewer, includePrivate);
        if ("DISABLED".equalsIgnoreCase(dataset.getStatus())) {
            throw new IllegalArgumentException("数据集已停用");
        }
        if (StringUtils.isBlank(dataset.getIndexTable())) {
            throw new IllegalArgumentException("数据集索引尚未构建，请先处理资产或重建索引");
        }
        DataSource dataSource = indexSupport.requireDorisDataSource(projectCode, dataset);
        String mode = StringUtils.defaultIfBlank(request.getMode(), "HYBRID").toUpperCase(Locale.ROOT);
        if (!"HYBRID".equals(mode) && !"VECTOR".equals(mode) && !"KEYWORD".equals(mode)) {
            throw new IllegalArgumentException("检索模式仅支持 HYBRID、VECTOR、KEYWORD");
        }
        int topK = request.getTopK() == null ? 10 : Math.max(1, Math.min(100, request.getTopK()));
        int candidate = Math.max(topK, Math.min(properties.getRetrievalCandidateLimit(), topK * 4));
        List<IndexChunk> keywordResults = Collections.emptyList();
        List<IndexChunk> vectorResults = Collections.emptyList();
        if (!"VECTOR".equals(mode)) {
            keywordResults = retrievalIndex.searchKeyword(dataset, dataSource, request.getQuery(),
                    request.getAssetIds(), request.getModality(), candidate);
        }
        boolean vectorAvailable = dataset.getEmbeddingProviderId() != null;
        if ("VECTOR".equals(mode) && !vectorAvailable) {
            throw new IllegalArgumentException("数据集未配置 Embedding Provider，无法进行向量检索");
        }
        String actualMode = mode;
        if (vectorAvailable && !"KEYWORD".equals(mode)) {
            MultimodalProviderPO provider = providerDao.queryByIdAndProject(
                    dataset.getEmbeddingProviderId(), projectCode);
            if (provider == null) {
                throw new IllegalStateException("Embedding Provider 不存在");
            }
            List<List<Float>> vectors =
                    embeddingProvider.embed(provider, Collections.singletonList(request.getQuery()));
            if (vectors == null || vectors.isEmpty() || vectors.get(0) == null || vectors.get(0).isEmpty()) {
                throw new IllegalStateException("查询向量生成失败");
            }
            vectorResults = retrievalIndex.searchVector(dataset, dataSource, vectors.get(0),
                    request.getAssetIds(), request.getModality(), candidate);
        } else if ("HYBRID".equals(mode) && !vectorAvailable) {
            actualMode = "KEYWORD";
        }

        Map<String, MergedChunk> merged = new LinkedHashMap<>();
        merge(merged, keywordResults);
        merge(merged, vectorResults);
        List<MergedChunk> ordered = new ArrayList<>(merged.values());
        if (request.getScoreThreshold() != null) {
            ordered.removeIf(item -> item.getScore() < request.getScoreThreshold());
        }
        Map<Long, MultimodalAssetPO> assets = loadAssets(projectCode, dataset.getId(), ordered);
        ordered.removeIf(item -> {
            MultimodalAssetPO asset = assets.get(item.getChunk().getAssetId());
            return asset == null || !MultimodalConstants.STATUS_READY.equalsIgnoreCase(asset.getStatus());
        });
        if (request.getTimeFromMs() != null && request.getTimeToMs() != null
                && request.getTimeToMs() < request.getTimeFromMs()) {
            throw new IllegalArgumentException("结束时间不能小于开始时间");
        }
        List<String> filterTags = request.getTags();
        if (filterTags != null && !filterTags.isEmpty()) {
            ordered.removeIf(item -> {
                MultimodalAssetPO asset = assets.get(item.getChunk().getAssetId());
                List<String> assetTags = asset == null ? Collections.emptyList()
                        : viewFactory.parseStringList(asset.getTagsJson());
                return !assetTags.containsAll(filterTags);
            });
        }
        if (request.getTimeFromMs() != null || request.getTimeToMs() != null) {
            ordered.removeIf(item -> !matchesTime(item.getChunk(), request.getTimeFromMs(), request.getTimeToMs()));
        }
        ordered.sort(Comparator.comparingDouble(MergedChunk::getScore).reversed());
        if (ordered.size() > topK) {
            ordered = new ArrayList<>(ordered.subList(0, topK));
        }
        SearchResponse response = new SearchResponse();
        response.setMode(actualMode);
        response.setTotal(ordered.size());
        for (MergedChunk item : ordered) {
            IndexChunk chunk = item.getChunk();
            SearchHit hit = new SearchHit();
            hit.setChunkId(chunk.getChunkId());
            hit.setAssetId(chunk.getAssetId());
            MultimodalAssetPO asset = assets.get(chunk.getAssetId());
            hit.setAssetName(asset == null ? null : asset.getName());
            hit.setVersionId(chunk.getVersionId());
            hit.setModality(chunk.getModality());
            hit.setText(chunk.getText());
            hit.setHighlight(buildHighlight(chunk.getText(), request.getQuery()));
            hit.setScore(item.getScore());
            hit.setLocator(parseMap(chunk.getLocatorJson()));
            hit.setMetadata(parseMap(chunk.getMetadataJson()));
            response.getHits().add(hit);
        }
        return response;
    }

    private void merge(Map<String, MergedChunk> merged, List<IndexChunk> chunks) {
        if (chunks == null) {
            return;
        }
        int rank = 1;
        for (IndexChunk chunk : chunks) {
            if (StringUtils.isBlank(chunk.getChunkId())) {
                continue;
            }
            MergedChunk entry = merged.get(chunk.getChunkId());
            if (entry == null) {
                entry = new MergedChunk();
                entry.setChunk(chunk);
                merged.put(chunk.getChunkId(), entry);
            }
            entry.setScore(entry.getScore() + 1D / (RRF_K + rank));
            rank++;
        }
    }

    private Map<Long, MultimodalAssetPO> loadAssets(long projectCode, long datasetId, List<MergedChunk> ordered) {
        List<Long> assetIds = new ArrayList<>();
        for (MergedChunk item : ordered) {
            if (item.getChunk().getAssetId() != null && !assetIds.contains(item.getChunk().getAssetId())) {
                assetIds.add(item.getChunk().getAssetId());
            }
        }
        Map<Long, MultimodalAssetPO> assets = new HashMap<>();
        if (assetIds.isEmpty()) {
            return assets;
        }
        for (MultimodalAssetPO asset : assetDao.queryByIds(assetIds)) {
            if (Long.valueOf(projectCode).equals(asset.getProjectCode())
                    && Long.valueOf(datasetId).equals(asset.getDatasetId())) {
                assets.put(asset.getId(), asset);
            }
        }
        return assets;
    }

    private boolean matchesTime(IndexChunk chunk, Long filterFrom, Long filterTo) {
        Map<String, Object> locator = parseMap(chunk.getLocatorJson());
        Long chunkFrom = asLong(locator.get("timeFromMs"));
        Long chunkTo = asLong(locator.get("timeToMs"));
        if (chunkFrom == null && chunkTo == null) {
            return false;
        }
        long start = chunkFrom == null ? 0L : chunkFrom;
        long end = chunkTo == null ? start : chunkTo;
        if (filterFrom != null && end < filterFrom) {
            return false;
        }
        if (filterTo != null && start > filterTo) {
            return false;
        }
        return true;
    }

    private Long asLong(Object value) {
        if (value instanceof Number) {
            return ((Number) value).longValue();
        }
        if (value == null) {
            return null;
        }
        try {
            return Long.parseLong(String.valueOf(value));
        } catch (NumberFormatException exception) {
            return null;
        }
    }

    private String buildHighlight(String text, String query) {
        if (StringUtils.isBlank(text)) {
            return "";
        }
        String snippet = text.length() > 240 ? text.substring(0, 240) : text;
        String escaped = escapeHtml(snippet);
        for (String term : queryTerms(query)) {
            String escapedTerm = escapeHtml(term);
            Pattern pattern = Pattern.compile(Pattern.quote(escapedTerm), Pattern.CASE_INSENSITIVE);
            Matcher matcher = pattern.matcher(escaped);
            if (matcher.find()) {
                escaped = matcher.replaceAll("<em>$0</em>");
            }
        }
        return escaped;
    }

    private List<String> queryTerms(String query) {
        if (StringUtils.isBlank(query)) {
            return Collections.emptyList();
        }
        List<String> terms = new ArrayList<>();
        for (String part : query.trim().split("\\s+")) {
            if (StringUtils.isNotBlank(part) && !terms.contains(part)) {
                terms.add(part);
            }
        }
        terms.sort(Comparator.comparingInt(String::length).reversed());
        return terms;
    }

    private String escapeHtml(String value) {
        return value.replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\"", "&quot;");
    }

    private Map<String, Object> parseMap(String json) {
        if (StringUtils.isBlank(json)) {
            return new HashMap<>();
        }
        Object value = viewFactory.parseJson(json);
        if (value instanceof Map) {
            @SuppressWarnings("unchecked")
            Map<String, Object> map = (Map<String, Object>) value;
            return map;
        }
        return new HashMap<>();
    }

    private static class MergedChunk {

        private IndexChunk chunk;

        private double score;

        public IndexChunk getChunk() {
            return chunk;
        }

        public void setChunk(IndexChunk chunk) {
            this.chunk = chunk;
        }

        public double getScore() {
            return score;
        }

        public void setScore(double score) {
            this.score = score;
        }
    }
}
