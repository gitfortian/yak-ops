package io.yak.ops.multimodal.index;

import java.util.List;

import lombok.Data;

@Data
public class IndexChunk {

    private String chunkId;

    private Long assetId;

    private Long versionId;

    private String modality;

    private String text;

    private List<Float> embedding;

    private String locatorJson;

    private String metadataJson;

    private Double score;
}
