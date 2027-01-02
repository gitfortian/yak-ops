package io.yak.ops.api.dto.mining;

import java.util.List;
import java.util.Map;

import lombok.Data;

/** Create/update/validate request for a data mining task. */
@Data
public class DataMiningTaskRequest {

    private String name;
    private String algorithmCode;
    private String engineType;
    private Long expectedRevision;
    private String remark;
    private String workerGroup;
    private String tenantCode;
    private Input input;
    private Map<String, Object> params;
    private Output output;

    @Data
    public static class Input {

        private Integer datasourceId;
        private String database;
        private String schema;
        private String table;
        private String whereClause;
        private Map<String, List<String>> fieldRoles;
    }

    @Data
    public static class Output {

        private Integer datasourceId;
        private String database;
        private String schema;
        /** Output dataset name to target table name. */
        private Map<String, String> tables;
        /** Legacy/single-table convenience: derived into tables by output contract suffix. */
        private String table;
        private String writeMode;
    }
}
