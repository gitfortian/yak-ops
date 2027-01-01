package io.yak.ops.multimodal.api.dto;

import java.util.List;

import lombok.Data;

@Data
public class SourceScheduleRequest {

    private Boolean enabled;

    private String cron;

    private Long datasetId;

    private String prefix;

    private List<String> includeExtensions;

    private List<String> excludeExtensions;

    private Integer maxObjects;

    private Boolean deleteMissing;
}
