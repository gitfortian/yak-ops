package io.yak.ops.dao.repository.multimodal;

import io.yak.ops.dao.entity.MultimodalLineagePO;

import java.util.List;

public interface MultimodalLineageDao {

    int insert(MultimodalLineagePO edge);

    List<MultimodalLineagePO> listForAsset(long projectCode, long assetId, List<Long> versionIds,
                                           List<Long> artifactIds);

    int deleteByAsset(long projectCode, long assetId, List<Long> versionIds, List<Long> artifactIds);

    int deleteChunkEdgesByVersion(long projectCode, long versionId);
}
