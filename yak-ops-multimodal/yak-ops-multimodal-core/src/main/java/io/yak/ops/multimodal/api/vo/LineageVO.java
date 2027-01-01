package io.yak.ops.multimodal.api.vo;

import java.util.Date;

import lombok.Data;

@Data
public class LineageVO {

    private Long id;

    private String fromType;

    private Long fromId;

    private String toType;

    private Long toId;

    private String relation;

    private String transform;

    private Date createTime;
}
