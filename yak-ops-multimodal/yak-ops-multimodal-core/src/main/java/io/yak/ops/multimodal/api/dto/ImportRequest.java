package io.yak.ops.multimodal.api.dto;

import java.util.List;

import lombok.Data;

@Data
public class ImportRequest {

    private Long datasetId;

    private String prefix;

    private List<String> includeExtensions;

    private Integer maxObjects;
}
