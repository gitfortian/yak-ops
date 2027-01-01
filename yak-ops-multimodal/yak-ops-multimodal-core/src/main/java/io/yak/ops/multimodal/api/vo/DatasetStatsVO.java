package io.yak.ops.multimodal.api.vo;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import lombok.Data;

@Data
public class DatasetStatsVO {

    private Long datasetId;

    private String status;

    private String retrievalMode;

    private Integer indexGeneration;

    private String indexTable;

    private Long totalAssets;

    private Long readyAssets;

    private Long processingAssets;

    private Long failedAssets;

    private Long deletingAssets;

    private Long totalSize;

    private Long totalChunks;

    private Map<String, Long> modalityCounts = new HashMap<>();

    private Map<String, Long> statusCounts = new HashMap<>();

    private List<Map<String, Object>> topErrors = new ArrayList<>();

    private String lastRunStatus;
}
