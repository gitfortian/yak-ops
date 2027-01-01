package io.yak.ops.multimodal.provider;

import io.yak.ops.dao.entity.MultimodalProviderPO;

import java.util.List;

public interface EmbeddingProvider {

    List<List<Float>> embed(MultimodalProviderPO provider, List<String> texts);
}
