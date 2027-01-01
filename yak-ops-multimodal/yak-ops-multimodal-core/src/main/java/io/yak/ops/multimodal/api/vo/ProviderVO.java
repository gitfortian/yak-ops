package io.yak.ops.multimodal.api.vo;

import java.util.Date;

import lombok.Data;

@Data
public class ProviderVO {

    private Long id;

    private Long projectCode;

    private String name;

    private String type;

    private String protocol;

    private String baseUrl;

    private String model;

    private String apiKeyMasked;

    private Integer dimensions;

    private String description;

    private String owner;

    private Date createTime;

    private Date updateTime;
}
