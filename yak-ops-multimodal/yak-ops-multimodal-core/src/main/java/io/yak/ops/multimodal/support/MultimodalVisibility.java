package io.yak.ops.multimodal.support;

import io.yak.ops.dao.entity.MultimodalDatasetPO;

import org.apache.commons.lang3.StringUtils;

public final class MultimodalVisibility {

    private MultimodalVisibility() {
    }

    public static boolean isVisible(MultimodalDatasetPO dataset, String viewer, boolean includePrivate) {
        if (dataset == null) {
            return false;
        }
        if (!"PRIVATE".equalsIgnoreCase(dataset.getVisibility())) {
            return true;
        }
        return includePrivate || (StringUtils.isNotBlank(viewer) && viewer.equalsIgnoreCase(dataset.getOwner()));
    }
}
