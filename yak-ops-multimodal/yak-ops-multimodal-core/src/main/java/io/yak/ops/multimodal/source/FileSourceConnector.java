package io.yak.ops.multimodal.source;

import io.yak.ops.dao.entity.MultimodalSourcePO;

import java.io.File;
import java.util.List;

public interface FileSourceConnector {

    String type();

    void test(MultimodalSourcePO source);

    List<RemoteObject> list(MultimodalSourcePO source, String prefix, int maxObjects);

    void download(MultimodalSourcePO source, String key, File target);
}
