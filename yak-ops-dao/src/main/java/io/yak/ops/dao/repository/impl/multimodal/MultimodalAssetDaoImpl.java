package io.yak.ops.dao.repository.impl.multimodal;

import io.yak.ops.dao.entity.MultimodalArtifactPO;
import io.yak.ops.dao.entity.MultimodalAssetPO;
import io.yak.ops.dao.entity.MultimodalAssetVersionPO;
import io.yak.ops.dao.entity.MultimodalChunkPO;
import io.yak.ops.dao.mapper.MultimodalArtifactMapper;
import io.yak.ops.dao.mapper.MultimodalAssetMapper;
import io.yak.ops.dao.mapper.MultimodalAssetVersionMapper;
import io.yak.ops.dao.mapper.MultimodalChunkMapper;
import io.yak.ops.dao.repository.BaseDao;
import io.yak.ops.dao.repository.multimodal.MultimodalAssetDao;

import org.apache.commons.lang3.StringUtils;

import java.util.Date;
import java.util.List;

import org.springframework.stereotype.Repository;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;

import lombok.NonNull;

@Repository
public class MultimodalAssetDaoImpl extends BaseDao<MultimodalAssetPO, MultimodalAssetMapper>
        implements
            MultimodalAssetDao {

    private final MultimodalAssetVersionMapper versionMapper;
    private final MultimodalArtifactMapper artifactMapper;
    private final MultimodalChunkMapper chunkMapper;

    public MultimodalAssetDaoImpl(@NonNull MultimodalAssetMapper mapper,
                                  @NonNull MultimodalAssetVersionMapper versionMapper,
                                  @NonNull MultimodalArtifactMapper artifactMapper,
                                  @NonNull MultimodalChunkMapper chunkMapper) {
        super(mapper);
        this.versionMapper = versionMapper;
        this.artifactMapper = artifactMapper;
        this.chunkMapper = chunkMapper;
    }

    @Override
    public MultimodalAssetPO queryAssetByIdAndProject(long id, long projectCode) {
        return mybatisMapper.selectOne(new QueryWrapper<MultimodalAssetPO>()
                .eq("id", id).eq("project_code", projectCode));
    }

    @Override
    public MultimodalAssetPO queryAssetByIdAndProjectForUpdate(long id, long projectCode) {
        return mybatisMapper.selectOne(new QueryWrapper<MultimodalAssetPO>()
                .eq("id", id).eq("project_code", projectCode).last("FOR UPDATE"));
    }

    @Override
    public IPage<MultimodalAssetPO> queryAssetPage(Page<MultimodalAssetPO> page, long projectCode, Long datasetId,
                                                   java.util.Collection<Long> datasetIds, String keyword,
                                                   String status, String modality) {
        QueryWrapper<MultimodalAssetPO> wrapper = new QueryWrapper<MultimodalAssetPO>()
                .eq("project_code", projectCode);
        if (datasetId != null) {
            wrapper.eq("dataset_id", datasetId);
        } else if (datasetIds != null) {
            if (datasetIds.isEmpty()) {
                return new Page<>(page.getCurrent(), page.getSize(), 0);
            }
            wrapper.in("dataset_id", datasetIds);
        }
        if (StringUtils.isNotBlank(keyword)) {
            wrapper.and(w -> w.like("name", keyword).or().like("source_path", keyword));
        }
        if (StringUtils.isNotBlank(status)) {
            wrapper.eq("status", status);
        }
        if (StringUtils.isNotBlank(modality)) {
            wrapper.eq("modality", modality);
        }
        return mybatisMapper.selectPage(page, wrapper.orderByDesc("id"));
    }

    @Override
    public List<MultimodalAssetPO> listAssetsByDataset(long projectCode, long datasetId) {
        return mybatisMapper.selectList(new QueryWrapper<MultimodalAssetPO>()
                .eq("project_code", projectCode).eq("dataset_id", datasetId).orderByDesc("id"));
    }

    @Override
    public List<MultimodalAssetPO> listReadyAssetsByDataset(long projectCode, long datasetId) {
        return mybatisMapper.selectList(new QueryWrapper<MultimodalAssetPO>()
                .eq("project_code", projectCode).eq("dataset_id", datasetId)
                .eq("status", "READY").isNotNull("current_version_id"));
    }

    @Override
    public MultimodalAssetPO findAssetBySource(long projectCode, long datasetId, long sourceId, String sourcePath) {
        return mybatisMapper.selectOne(new QueryWrapper<MultimodalAssetPO>()
                .eq("project_code", projectCode).eq("dataset_id", datasetId)
                .eq("source_id", sourceId).eq("source_path", sourcePath)
                .notIn("status", "DELETING", "DELETED").last("LIMIT 1"));
    }

    @Override
    public int markSourceAssetSeen(long projectCode, long datasetId, long sourceId, String sourcePath,
                                   long scanId) {
        UpdateWrapper<MultimodalAssetPO> wrapper = new UpdateWrapper<MultimodalAssetPO>()
                .eq("project_code", projectCode)
                .eq("dataset_id", datasetId)
                .eq("source_id", sourceId)
                .eq("source_path", sourcePath)
                .set("last_seen_scan_id", scanId);
        return mybatisMapper.update(null, wrapper);
    }

    @Override
    public long countAssetsByDataset(long projectCode, long datasetId) {
        return mybatisMapper.selectCount(new QueryWrapper<MultimodalAssetPO>()
                .eq("project_code", projectCode).eq("dataset_id", datasetId));
    }

    @Override
    public MultimodalAssetVersionPO queryVersionById(long id) {
        return versionMapper.selectById(id);
    }

    @Override
    public MultimodalAssetVersionPO queryVersionByAssetAndNo(long assetId, int versionNo) {
        return versionMapper.selectOne(new QueryWrapper<MultimodalAssetVersionPO>()
                .eq("asset_id", assetId).eq("version_no", versionNo));
    }

    @Override
    public MultimodalAssetVersionPO findVersionByDatasetAndSha(long datasetId, String sha256) {
        List<MultimodalAssetVersionPO> rows = versionMapper.selectList(new QueryWrapper<MultimodalAssetVersionPO>()
                .eq("dataset_id", datasetId).eq("sha256", sha256).orderByDesc("id").last("LIMIT 1"));
        return rows.isEmpty() ? null : rows.get(0);
    }

    @Override
    public List<MultimodalAssetVersionPO> listVersionsByAsset(long assetId) {
        return versionMapper.selectList(new QueryWrapper<MultimodalAssetVersionPO>()
                .eq("asset_id", assetId).orderByDesc("version_no"));
    }

    @Override
    public int insertVersion(MultimodalAssetVersionPO version) {
        return versionMapper.insert(version);
    }

    @Override
    public boolean updateVersion(MultimodalAssetVersionPO version) {
        return versionMapper.updateById(version) > 0;
    }

    @Override
    public int deleteVersionsByAsset(long assetId) {
        return versionMapper.delete(new QueryWrapper<MultimodalAssetVersionPO>().eq("asset_id", assetId));
    }

    @Override
    public List<MultimodalArtifactPO> listArtifactsByVersion(long versionId) {
        return artifactMapper.selectList(new QueryWrapper<MultimodalArtifactPO>()
                .eq("version_id", versionId).orderByAsc("id"));
    }

    @Override
    public List<MultimodalArtifactPO> listArtifactsByAsset(long assetId) {
        return artifactMapper.selectList(new QueryWrapper<MultimodalArtifactPO>()
                .eq("asset_id", assetId).orderByAsc("id"));
    }

    @Override
    public int insertArtifact(MultimodalArtifactPO artifact) {
        return artifactMapper.insert(artifact);
    }

    @Override
    public int deleteArtifactsByVersion(long versionId) {
        return artifactMapper.delete(new QueryWrapper<MultimodalArtifactPO>().eq("version_id", versionId));
    }

    @Override
    public int deleteArtifactsByAsset(long assetId) {
        return artifactMapper.delete(new QueryWrapper<MultimodalArtifactPO>().eq("asset_id", assetId));
    }

    @Override
    public List<MultimodalChunkPO> listChunksByVersion(long versionId) {
        return chunkMapper.selectList(new QueryWrapper<MultimodalChunkPO>()
                .eq("version_id", versionId).orderByAsc("chunk_no"));
    }

    @Override
    public int insertChunk(MultimodalChunkPO chunk) {
        return chunkMapper.insert(chunk);
    }

    @Override
    public int deleteChunksByVersion(long versionId) {
        return chunkMapper.delete(new QueryWrapper<MultimodalChunkPO>().eq("version_id", versionId));
    }

    @Override
    public int deleteChunksByAsset(long assetId) {
        return chunkMapper.delete(new QueryWrapper<MultimodalChunkPO>().eq("asset_id", assetId));
    }

    @Override
    public long countChunksByDataset(long projectCode, long datasetId) {
        return chunkMapper.selectCount(new QueryWrapper<MultimodalChunkPO>()
                .eq("project_code", projectCode).eq("dataset_id", datasetId));
    }
}
