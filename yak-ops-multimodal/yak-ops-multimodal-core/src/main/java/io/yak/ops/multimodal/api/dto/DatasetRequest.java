package io.yak.ops.multimodal.api.dto;

import lombok.Data;

@Data
public class DatasetRequest {

    private String name;

    private String description;

    private String visibility;

    private Long embeddingProviderId;

    private Long asrProviderId;

    private Long indexDataSourceId;

    private Integer chunkMaxChars;

    private Integer chunkOverlap;

    private Boolean ocrEnabled;

    private Integer videoKeyframeIntervalSeconds;
}
