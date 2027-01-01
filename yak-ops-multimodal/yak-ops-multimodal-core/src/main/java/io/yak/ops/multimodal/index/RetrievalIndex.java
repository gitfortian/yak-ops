package io.yak.ops.multimodal.index;

import io.yak.ops.dao.entity.DataSource;
import io.yak.ops.dao.entity.MultimodalDatasetPO;

import java.util.List;

public interface RetrievalIndex {

    void ensureTable(MultimodalDatasetPO dataset, DataSource dataSource, Integer dimensions);

    void replaceAssetChunks(MultimodalDatasetPO dataset, DataSource dataSource, long assetId, long versionId,
                            List<IndexChunk> chunks);

    void deleteAsset(MultimodalDatasetPO dataset, DataSource dataSource, long assetId);

    void deleteVersion(MultimodalDatasetPO dataset, DataSource dataSource, long assetId, long versionId);

    List<IndexChunk> searchKeyword(MultimodalDatasetPO dataset, DataSource dataSource, String query,
                                   List<Long> assetIds, String modality, int limit);

    List<IndexChunk> searchVector(MultimodalDatasetPO dataset, DataSource dataSource, List<Float> vector,
                                  List<Long> assetIds, String modality, int limit);

    void dropTable(MultimodalDatasetPO dataset, DataSource dataSource);

    void testConnection(DataSource dataSource);
}
