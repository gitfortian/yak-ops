package io.yak.ops.mining.api.model;

import java.io.Serializable;
import java.util.Map;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder(toBuilder = true)
@NoArgsConstructor
@AllArgsConstructor
public class MiningOutputSpec implements Serializable {

    private static final long serialVersionUID = 1L;

    private Integer datasourceId;
    private String dbType;
    private String database;
    private String schema;
    /** Output dataset name (RESULT/RULES/ITEMSETS) to target table name. */
    private Map<String, String> tables;
    private String writeMode;
}
