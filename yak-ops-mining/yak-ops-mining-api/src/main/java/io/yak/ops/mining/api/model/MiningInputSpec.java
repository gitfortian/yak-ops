package io.yak.ops.mining.api.model;

import java.io.Serializable;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder(toBuilder = true)
@NoArgsConstructor
@AllArgsConstructor
public class MiningInputSpec implements Serializable {

    private static final long serialVersionUID = 1L;

    private Integer datasourceId;
    private String dbType;
    private String database;
    private String schema;
    private String table;
    private String whereClause;
}
