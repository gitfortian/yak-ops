package io.yak.ops.api.dto.datasync;

import java.util.List;

import lombok.Data;

@Data
public class DataSyncPublishRequest {

    private Integer version;
    private Integer expectedRevision;
    private List<String> acknowledgedWarningCodes;
}
