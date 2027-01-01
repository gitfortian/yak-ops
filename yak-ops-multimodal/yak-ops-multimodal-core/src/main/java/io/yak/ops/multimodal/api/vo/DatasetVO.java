package io.yak.ops.multimodal.api.vo;

import java.util.Date;

import lombok.Data;

@Data
public class DatasetVO {

    private Long id;

    private Long projectCode;

    private String name;

    private String description;

    private String visibility;

    private String owner;

    private Long embeddingProviderId;

    private Long asrProviderId;

    private Long indexDataSourceId;

    private Integer chunkMaxChars;

    private Integer chunkOverlap;

    private Boolean ocrEnabled;

    private Integer videoKeyframeIntervalSeconds;

    private Integer indexGeneration;

    private String indexTable;

    private String status;

    private String retrievalMode;

    private Date createTime;

    private Date updateTime;
}
