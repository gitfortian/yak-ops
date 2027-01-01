package io.yak.ops.multimodal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import io.yak.ops.dao.entity.DataSource;
import io.yak.ops.dao.entity.MultimodalDatasetPO;
import io.yak.ops.multimodal.index.DorisRetrievalIndex;
import io.yak.ops.multimodal.index.IndexChunk;
import io.yak.ops.spi.enums.DbType;

import org.apache.commons.lang3.StringUtils;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import org.junit.jupiter.api.Test;

class LocalDorisRetrievalIndexTest {

    @Test
    void indexesSearchesAndCleansUpAgainstConfiguredDoris() {
        String connectionJson = System.getenv("MULTIMODAL_LOCAL_DORIS_CONNECTION_JSON");
        assumeTrue(StringUtils.isNotBlank(connectionJson),
                "MULTIMODAL_LOCAL_DORIS_CONNECTION_JSON not set");
        DataSource dataSource = new DataSource();
        dataSource.setName("configured-doris-it");
        dataSource.setType(DbType.DORIS);
        dataSource.setConnectionParams(connectionJson);

        long projectCode = envLong("MULTIMODAL_LOCAL_DORIS_PROJECT_CODE", 190617828672864L);
        String table = "yak_ops_mm_it_" + System.currentTimeMillis();
        MultimodalDatasetPO dataset = new MultimodalDatasetPO();
        dataset.setId(990001L);
        dataset.setProjectCode(projectCode);
        dataset.setIndexTable(table);
        dataset.setIndexGeneration(1);

        DorisRetrievalIndex index = new DorisRetrievalIndex();
        try {
            index.testConnection(dataSource);
            index.ensureTable(dataset, dataSource, 2);

            IndexChunk invoice = chunk("it-invoice", 101L, 201L, "DOCUMENT",
                    "Invoice No 2026-001 多模态检索测试 发票号码", Arrays.asList(1f, 0f));
            IndexChunk audio = chunk("it-audio", 102L, 202L, "AUDIO",
                    "语音识别 whisper 测试记录", Arrays.asList(0f, 1f));
            index.replaceAssetChunks(dataset, dataSource, 101L, 201L, Collections.singletonList(invoice));
            index.replaceAssetChunks(dataset, dataSource, 102L, 202L, Collections.singletonList(audio));

            List<IndexChunk> keyword = index.searchKeyword(dataset, dataSource, "发票", null, null, 10);
            assertEquals(1, keyword.size());
            assertEquals("it-invoice", keyword.get(0).getChunkId());
            assertEquals(0, index.searchKeyword(dataset, dataSource, "%", null, null, 10).size());

            List<IndexChunk> filtered = index.searchKeyword(dataset, dataSource, "测试", null, "AUDIO", 10);
            assertEquals(1, filtered.size());
            assertEquals("it-audio", filtered.get(0).getChunkId());

            List<IndexChunk> vector = index.searchVector(dataset, dataSource, Arrays.asList(1f, 0f),
                    null, null, 10);
            assertEquals(2, vector.size());
            assertEquals("it-invoice", vector.get(0).getChunkId());
            assertTrue(vector.get(0).getScore() > vector.get(1).getScore());

            index.deleteAsset(dataset, dataSource, 101L);
            assertFalse(index.searchKeyword(dataset, dataSource, "发票", null, null, 10).iterator().hasNext());
        } finally {
            try {
                index.dropTable(table, dataSource);
            } catch (Exception ignored) {
                // best-effort cleanup for the temporary test table
            }
        }
    }

    private IndexChunk chunk(String id, long assetId, long versionId, String modality, String text,
                             List<Float> embedding) {
        IndexChunk chunk = new IndexChunk();
        chunk.setChunkId(id);
        chunk.setAssetId(assetId);
        chunk.setVersionId(versionId);
        chunk.setModality(modality);
        chunk.setText(text);
        chunk.setLocatorJson("{}");
        chunk.setMetadataJson("{\"test\":true}");
        chunk.setEmbedding(embedding);
        return chunk;
    }

    private long envLong(String name, long fallback) {
        String value = System.getenv(name);
        if (StringUtils.isBlank(value)) {
            return fallback;
        }
        return Long.parseLong(value);
    }
}
