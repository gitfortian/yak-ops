package io.yak.ops.mining.api.model;

import java.io.Serializable;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class MiningOutputTable implements Serializable {

    private static final long serialVersionUID = 1L;

    private String dataset;
    private String tableName;
    private Long rowCount;
}
