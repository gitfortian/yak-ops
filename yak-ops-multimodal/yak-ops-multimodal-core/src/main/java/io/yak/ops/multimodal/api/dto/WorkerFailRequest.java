package io.yak.ops.multimodal.api.dto;

import lombok.Data;

@Data
public class WorkerFailRequest {

    private String workerId;

    private String error;
}
