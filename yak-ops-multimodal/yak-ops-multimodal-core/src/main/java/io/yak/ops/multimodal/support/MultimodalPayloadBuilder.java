package io.yak.ops.multimodal.support;

import io.yak.ops.dao.entity.MultimodalAssetPO;
import io.yak.ops.dao.entity.MultimodalAssetVersionPO;
import io.yak.ops.dao.entity.MultimodalDatasetPO;
import io.yak.ops.multimodal.api.dto.DatasetConfig;

import java.util.HashMap;
import java.util.Map;

import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;

@Component
@RequiredArgsConstructor
public class MultimodalPayloadBuilder {

    private final MultimodalViewFactory viewFactory;

    public Map<String, Object> extractPayload(MultimodalDatasetPO dataset, MultimodalAssetPO asset,
                                              MultimodalAssetVersionPO version, String filename) {
        DatasetConfig config = viewFactory.parseConfig(dataset.getConfigJson());
        Map<String, Object> parser = new HashMap<>();
        parser.put("ocrEnabled", config.getOcrEnabled());
        parser.put("videoKeyframeIntervalSeconds", config.getVideoKeyframeIntervalSeconds());
        Map<String, Object> payload = new HashMap<>();
        payload.put("assetId", asset.getId());
        payload.put("versionId", version.getId());
        payload.put("filename", filename);
        payload.put("extension", asset.getExtension());
        payload.put("mimeType", asset.getMimeType());
        payload.put("modality", asset.getModality());
        payload.put("rawBlobKey", version.getStorageKey());
        payload.put("artifactPrefix", "multimodal/" + dataset.getProjectCode() + "/artifacts/"
                + asset.getId() + "/v" + version.getVersionNo() + "/");
        payload.put("parser", parser);
        return payload;
    }
}
