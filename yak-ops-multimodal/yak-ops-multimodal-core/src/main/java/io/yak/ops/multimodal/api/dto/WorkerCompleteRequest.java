package io.yak.ops.multimodal.api.dto;

import java.util.Map;

import lombok.Data;

@Data
public class WorkerCompleteRequest {

    private String workerId;

    private Map<String, Object> result;
}
