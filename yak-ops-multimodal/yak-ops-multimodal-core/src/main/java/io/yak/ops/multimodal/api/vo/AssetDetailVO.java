package io.yak.ops.multimodal.api.vo;

import java.util.ArrayList;
import java.util.List;

import lombok.Data;

@Data
public class AssetDetailVO {

    private AssetVO asset;

    private List<AssetVersionVO> versions = new ArrayList<>();

    private List<ArtifactVO> artifacts = new ArrayList<>();

    private List<ChunkVO> chunks = new ArrayList<>();

    private List<LineageVO> lineage = new ArrayList<>();
}
