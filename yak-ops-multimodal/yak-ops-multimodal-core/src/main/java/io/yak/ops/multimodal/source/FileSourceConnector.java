package io.yak.ops.multimodal.source;

import io.yak.ops.dao.entity.MultimodalSourcePO;

import java.io.File;

public interface FileSourceConnector {

    String type();

    void test(MultimodalSourcePO source);

    SourceObjectPage listPage(MultimodalSourcePO source, String prefix, String continuationToken, int limit);

    void download(MultimodalSourcePO source, String key, File target);
}
