package io.yak.ops.multimodal.source;

import java.util.Date;

import lombok.Data;

@Data
public class RemoteObject {

    private String key;

    private long size;

    private String etag;

    private Date lastModified;
}
