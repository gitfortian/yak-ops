package io.yak.ops.dao.repository.multimodal;

import io.yak.ops.dao.entity.MultimodalArtifactPO;
import io.yak.ops.dao.entity.MultimodalAssetPO;
import io.yak.ops.dao.entity.MultimodalAssetVersionPO;
import io.yak.ops.dao.entity.MultimodalChunkPO;
import io.yak.ops.dao.repository.IDao;

import java.util.Date;
import java.util.List;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;

public interface MultimodalAssetDao extends IDao<MultimodalAssetPO> {

    MultimodalAssetPO queryAssetByIdAndProject(long id, long projectCode);

    MultimodalAssetPO queryAssetByIdAndProjectForUpdate(long id, long projectCode);

    IPage<MultimodalAssetPO> queryAssetPage(Page<MultimodalAssetPO> page, long projectCode, Long datasetId,
                                            java.util.Collection<Long> datasetIds, String keyword, String status,
                                            String modality);

    List<MultimodalAssetPO> listAssetsByDataset(long projectCode, long datasetId);

    List<MultimodalAssetPO> listReadyAssetsByDataset(long projectCode, long datasetId);

    MultimodalAssetPO findAssetBySource(long projectCode, long datasetId, long sourceId, String sourcePath);

    int markSourceAssetSeen(long projectCode, long datasetId, long sourceId, String sourcePath, long scanId);

    long countAssetsByDataset(long projectCode, long datasetId);

    MultimodalAssetVersionPO queryVersionById(long id);

    MultimodalAssetVersionPO queryVersionByAssetAndNo(long assetId, int versionNo);

    MultimodalAssetVersionPO findVersionByDatasetAndSha(long datasetId, String sha256);

    List<MultimodalAssetVersionPO> listVersionsByAsset(long assetId);

    int insertVersion(MultimodalAssetVersionPO version);

    boolean updateVersion(MultimodalAssetVersionPO version);

    int deleteVersionsByAsset(long assetId);

    List<MultimodalArtifactPO> listArtifactsByVersion(long versionId);

    List<MultimodalArtifactPO> listArtifactsByAsset(long assetId);

    int insertArtifact(MultimodalArtifactPO artifact);

    int deleteArtifactsByVersion(long versionId);

    int deleteArtifactsByAsset(long assetId);

    List<MultimodalChunkPO> listChunksByVersion(long versionId);

    int insertChunk(MultimodalChunkPO chunk);

    int deleteChunksByVersion(long versionId);

    int deleteChunksByAsset(long assetId);

    long countChunksByDataset(long projectCode, long datasetId);
}
