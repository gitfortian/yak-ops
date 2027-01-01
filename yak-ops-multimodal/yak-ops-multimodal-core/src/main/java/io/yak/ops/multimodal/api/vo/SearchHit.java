package io.yak.ops.multimodal.api.vo;

import java.util.Map;

import lombok.Data;

@Data
public class SearchHit {

    private String chunkId;

    private Long assetId;

    private String assetName;

    private Long versionId;

    private String modality;

    private String text;

    private String highlight;

    private Double score;

    private Map<String, Object> locator;

    private Map<String, Object> metadata;
}
