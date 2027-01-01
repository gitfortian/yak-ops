package io.yak.ops.multimodal.api.vo;

import java.util.Date;

import lombok.Data;

@Data
public class AssetVersionVO {

    private Long id;

    private Integer versionNo;

    private String sha256;

    private Long size;

    private String status;

    private String error;

    private String sourceEtag;

    private Date sourceMtime;

    private Date createTime;

    private Date updateTime;
}
