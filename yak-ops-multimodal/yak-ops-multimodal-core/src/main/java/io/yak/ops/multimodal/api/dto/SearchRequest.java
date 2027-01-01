package io.yak.ops.multimodal.api.dto;

import java.util.List;

import lombok.Data;

@Data
public class SearchRequest {

    private String query;

    private String mode;

    private Integer topK;

    private List<Long> assetIds;

    private String modality;

    private Double scoreThreshold;

    private List<String> tags;

    private Long timeFromMs;

    private Long timeToMs;
}
