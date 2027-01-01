package io.yak.ops.multimodal.api.dto;

import lombok.Data;

@Data
public class SourceRequest {

    private String name;

    private String type;

    private String endpoint;

    private String region;

    private String bucket;

    private String basePrefix;

    private String accessKey;

    private String secretKey;

    private String description;
}
