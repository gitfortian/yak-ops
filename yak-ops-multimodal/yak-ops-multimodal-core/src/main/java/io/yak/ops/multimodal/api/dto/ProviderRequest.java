package io.yak.ops.multimodal.api.dto;

import lombok.Data;

@Data
public class ProviderRequest {

    private String name;

    private String type;

    private String baseUrl;

    private String model;

    private String apiKey;

    private Integer dimensions;

    private String description;
}
