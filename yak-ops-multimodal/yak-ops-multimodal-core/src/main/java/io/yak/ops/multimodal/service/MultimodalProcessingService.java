package io.yak.ops.multimodal.service;

import io.yak.ops.dao.entity.MultimodalJobPO;

import java.util.Map;

public interface MultimodalProcessingService {

    Map<String, Object> processEnrichIndex(MultimodalJobPO job);

    void cleanupAsset(long projectCode, long datasetId, long assetId);
}
