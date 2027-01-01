package io.yak.ops.multimodal.service;

import io.yak.ops.multimodal.api.dto.SearchRequest;
import io.yak.ops.multimodal.api.vo.SearchResponse;

public interface MultimodalRetrievalService {

    SearchResponse search(long projectCode, long datasetId, SearchRequest request, String viewer,
                          boolean includePrivate);
}
