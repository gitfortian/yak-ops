package io.yak.ops.multimodal.api.dto;

import lombok.Data;

@Data
public class AssetDownloadInfo {

    private String fileName;

    private String mimeType;

    private String storageKey;
}
