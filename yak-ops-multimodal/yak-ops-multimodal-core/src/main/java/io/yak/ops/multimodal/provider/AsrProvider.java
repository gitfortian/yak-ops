package io.yak.ops.multimodal.provider;

import io.yak.ops.dao.entity.MultimodalProviderPO;

public interface AsrProvider {

    AsrResult transcribe(MultimodalProviderPO provider, byte[] audio, String filename);
}
