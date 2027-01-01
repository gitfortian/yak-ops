package io.yak.ops.multimodal.source;

import io.yak.ops.dao.entity.MultimodalSourcePO;

import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import org.springframework.stereotype.Component;

@Component
public class SourceConnectorRegistry {

    private final Map<String, FileSourceConnector> connectors = new HashMap<>();

    public SourceConnectorRegistry(List<FileSourceConnector> connectorList) {
        for (FileSourceConnector connector : connectorList) {
            connectors.put(connector.type().toUpperCase(Locale.ROOT), connector);
        }
    }

    public FileSourceConnector require(MultimodalSourcePO source) {
        String type = source.getType() == null ? "" : source.getType().toUpperCase(Locale.ROOT);
        FileSourceConnector connector = connectors.get(type);
        if (connector == null) {
            throw new IllegalArgumentException("不支持的文件源类型: " + source.getType());
        }
        return connector;
    }
}
