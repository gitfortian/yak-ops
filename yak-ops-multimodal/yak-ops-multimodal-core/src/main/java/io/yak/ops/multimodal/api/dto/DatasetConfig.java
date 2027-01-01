package io.yak.ops.multimodal.api.dto;

import lombok.Data;

@Data
public class DatasetConfig {

    private Integer chunkMaxChars;

    private Integer chunkOverlap;

    private Boolean ocrEnabled;

    private Integer videoKeyframeIntervalSeconds;
}
