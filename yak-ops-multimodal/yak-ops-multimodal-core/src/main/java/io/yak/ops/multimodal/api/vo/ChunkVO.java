package io.yak.ops.multimodal.api.vo;

import java.util.Map;

import lombok.Data;

@Data
public class ChunkVO {

    private Long id;

    private Long versionId;

    private Integer chunkNo;

    private String modality;

    private Integer charCount;

    private String indexState;

    private Object locator;

    private Map<String, Object> metadata;
}
