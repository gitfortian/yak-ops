package io.yak.ops.multimodal.api.vo;

import java.util.ArrayList;
import java.util.Date;
import java.util.List;

import lombok.Data;

@Data
public class AssetVO {

    private Long id;

    private Long projectCode;

    private Long datasetId;

    private String name;

    private String modality;

    private String mimeType;

    private String extension;

    private String sourceType;

    private Long sourceId;

    private String sourcePath;

    private String status;

    private String sensitivity;

    private List<String> tags = new ArrayList<>();

    private String owner;

    private Long currentVersionId;

    private Integer currentVersionNo;

    private Long size;

    private String sha256;

    private String lastError;

    private Date createTime;

    private Date updateTime;
}
