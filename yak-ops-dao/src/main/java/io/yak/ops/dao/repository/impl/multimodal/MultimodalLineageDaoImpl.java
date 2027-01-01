package io.yak.ops.dao.repository.impl.multimodal;

import io.yak.ops.dao.entity.MultimodalLineagePO;
import io.yak.ops.dao.mapper.MultimodalLineageMapper;
import io.yak.ops.dao.repository.multimodal.MultimodalLineageDao;

import java.util.List;

import org.springframework.stereotype.Repository;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;

import lombok.NonNull;

@Repository
public class MultimodalLineageDaoImpl implements MultimodalLineageDao {

    private final MultimodalLineageMapper mapper;

    public MultimodalLineageDaoImpl(@NonNull MultimodalLineageMapper mapper) {
        this.mapper = mapper;
    }

    @Override
    public int insert(MultimodalLineagePO edge) {
        return mapper.insert(edge);
    }

    @Override
    public List<MultimodalLineagePO> listForAsset(long projectCode, long assetId, List<Long> versionIds,
                                                  List<Long> artifactIds) {
        QueryWrapper<MultimodalLineagePO> wrapper = new QueryWrapper<MultimodalLineagePO>()
                .eq("project_code", projectCode);
        wrapper.and(w -> {
            w.and(a -> a.eq("from_type", "ASSET").eq("from_id", assetId));
            if (versionIds != null && !versionIds.isEmpty()) {
                w.or(a -> a.eq("from_type", "ASSET_VERSION").in("from_id", versionIds));
            }
            if (artifactIds != null && !artifactIds.isEmpty()) {
                w.or(a -> a.eq("from_type", "ARTIFACT").in("from_id", artifactIds));
            }
            w.or(a -> a.eq("to_type", "ASSET").eq("to_id", assetId));
            if (versionIds != null && !versionIds.isEmpty()) {
                w.or(a -> a.eq("to_type", "ASSET_VERSION").in("to_id", versionIds));
            }
        });
        return mapper.selectList(wrapper.orderByAsc("id"));
    }

    @Override
    public int deleteByAsset(long projectCode, long assetId, List<Long> versionIds, List<Long> artifactIds) {
        QueryWrapper<MultimodalLineagePO> wrapper = new QueryWrapper<MultimodalLineagePO>()
                .eq("project_code", projectCode);
        wrapper.and(w -> {
            w.and(a -> a.eq("from_type", "ASSET").eq("from_id", assetId));
            if (versionIds != null && !versionIds.isEmpty()) {
                w.or(a -> a.eq("from_type", "ASSET_VERSION").in("from_id", versionIds));
            }
            if (artifactIds != null && !artifactIds.isEmpty()) {
                w.or(a -> a.eq("from_type", "ARTIFACT").in("from_id", artifactIds));
            }
        });
        return mapper.delete(wrapper);
    }

    @Override
    public int deleteChunkEdgesByVersion(long projectCode, long versionId) {
        return mapper.delete(new QueryWrapper<MultimodalLineagePO>()
                .eq("project_code", projectCode)
                .eq("from_type", "ASSET_VERSION")
                .eq("from_id", versionId)
                .eq("to_type", "CHUNK"));
    }
}
