package io.yak.ops.api.vo;

import java.util.List;

import lombok.Builder;
import lombok.Data;

/** Live metadata checks for data synchronization target tables. */
@Data
@Builder
public class DataSyncPreflightVO {

    private List<Issue> errors;
    private List<Issue> warnings;
    private List<Target> targets;

    public enum Level {
        ERROR,
        WARNING
    }

    public enum TargetStatus {
        EXISTING,
        MISSING,
        UNKNOWN,
        SKIPPED
    }

    @Data
    @Builder
    public static class Issue {
        private String code;
        private Level level;
        private String message;
        private Integer datasourceId;
        private String database;
        private String schema;
        private String table;
    }

    @Data
    @Builder
    public static class Target {
        private Integer datasourceId;
        private String database;
        private String schema;
        private String table;
        private Boolean exists;
        private boolean overwriteRisk;
        private boolean autoCreateSupported;
        private TargetStatus status;
        private String message;
    }
}
