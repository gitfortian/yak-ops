package io.yak.ops.multimodal.api.vo;

import java.util.Date;

import lombok.Data;

@Data
public class ArtifactVO {

    private Long id;

    private Long versionId;

    private String type;

    private String format;

    private String sha256;

    private Long size;

    private String processor;

    private String processorVersion;

    private Date createTime;
}
