package io.yak.ops.multimodal.api.vo;

import java.util.Date;

import lombok.Data;

@Data
public class SourceVO {

    private Long id;

    private Long projectCode;

    private String name;

    private String type;

    private String endpoint;

    private String region;

    private String bucket;

    private String basePrefix;

    private String accessKeyMasked;

    private String secretKeyMasked;

    private String description;

    private String owner;

    private Date createTime;

    private Date updateTime;
}
