package io.yak.ops.multimodal.api.dto;

import java.util.List;

import lombok.Data;

@Data
public class BatchAssetRequest {

    private List<Long> assetIds;
}
