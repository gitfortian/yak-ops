package io.yak.ops.api.service.impl;

import io.yak.ops.api.service.DataSourceCatalogService;
import io.yak.ops.api.service.DataSyncPreflightService;
import io.yak.ops.api.vo.DataSyncPreflightVO;
import io.yak.ops.api.vo.DataSyncPreflightVO.Issue;
import io.yak.ops.api.vo.DataSyncPreflightVO.Level;
import io.yak.ops.api.vo.DataSyncPreflightVO.Target;
import io.yak.ops.api.vo.DataSyncPreflightVO.TargetStatus;
import io.yak.ops.dao.entity.User;
import io.yak.ops.plugin.datasource.api.catalog.CatalogObject;
import io.yak.ops.plugin.datasource.api.catalog.CatalogObjectType;
import io.yak.ops.plugin.datasource.api.catalog.CatalogPath;
import io.yak.ops.plugin.task.datasync.mapping.TableMapping;
import io.yak.ops.plugin.task.datasync.mapping.TableMappingResolver;
import io.yak.ops.plugin.task.datasync.pipeline.PipelineValidator;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import org.springframework.stereotype.Service;

import com.fasterxml.jackson.databind.JsonNode;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Slf4j
@Service
@RequiredArgsConstructor
public class DataSyncPreflightServiceImpl implements DataSyncPreflightService {

    private final DataSourceCatalogService dataSourceCatalogService;

    @Override
    public DataSyncPreflightVO check(User user, long projectCode, JsonNode parameters) {
        JsonNode definition = parameters.path("definition");
        int datasourceId = PipelineValidator.datasourceId(definition.path("sink"));
        String connectorType = definition.path("sink").path("type").asText();
        boolean autoCreateSupported = supportsAutoCreate(connectorType);
        List<Issue> errors = new ArrayList<>();
        List<Issue> warnings = new ArrayList<>();
        List<Target> targets = new ArrayList<>();
        Set<String> checked = new LinkedHashSet<>();

        for (TableMapping mapping : new TableMappingResolver().resolve(definition)) {
            if (mapping.isDatabaseScope() || mapping.isSchemaScope()) {
                String key = "SKIPPED|" + mapping.getSinkTable();
                if (checked.add(key)) {
                    targets.add(Target.builder()
                            .datasourceId(datasourceId)
                            .table(mapping.getSinkTable())
                            .autoCreateSupported(autoCreateSupported)
                            .status(TargetStatus.SKIPPED)
                            .message("整库同步目标表在运行时动态确定，未做表存在性预检")
                            .build());
                }
                continue;
            }
            TargetPath path = TargetPath.parse(mapping.getSinkTable());
            String key = datasourceId + "|" + path.database + "|" + path.schema + "|" + path.table;
            if (!checked.add(key)) {
                continue;
            }
            Target target = checkTarget(user, projectCode, datasourceId, path, autoCreateSupported,
                    errors, warnings);
            targets.add(target);
        }
        return DataSyncPreflightVO.builder().errors(errors).warnings(warnings).targets(targets).build();
    }

    private Target checkTarget(User user, long projectCode, int datasourceId, TargetPath path,
                               boolean autoCreateSupported, List<Issue> errors, List<Issue> warnings) {
        Target.TargetBuilder builder = Target.builder()
                .datasourceId(datasourceId)
                .database(path.database)
                .schema(path.schema)
                .table(path.table)
                .autoCreateSupported(autoCreateSupported);
        try {
            CatalogObject object = dataSourceCatalogService.getObject(user, projectCode, datasourceId,
                    new CatalogPath(null, path.database, path.schema, path.table, CatalogObjectType.TABLE));
            if (object != null) {
                warnings.add(issue("TARGET_TABLE_EXISTS", Level.WARNING,
                        "目标表已存在，同步会写入或覆盖该表，请确认", datasourceId, path));
                return builder.exists(true)
                        .overwriteRisk(true)
                        .status(TargetStatus.EXISTING)
                        .message("目标表已存在")
                        .build();
            }
            if (autoCreateSupported) {
                warnings.add(issue("TARGET_TABLE_MISSING", Level.WARNING,
                        "目标表不存在，运行将由目标端自动建表，请确认字段与主键兼容",
                        datasourceId, path));
                return builder.exists(false)
                        .status(TargetStatus.MISSING)
                        .message("目标表不存在，将依赖目标端自动建表")
                        .build();
            }
            errors.add(issue("TARGET_TABLE_MISSING", Level.ERROR,
                    "目标表不存在且当前去向连接器不支持自动建表", datasourceId, path));
            return builder.exists(false)
                    .status(TargetStatus.MISSING)
                    .message("目标表不存在且不支持自动建表")
                    .build();
        } catch (RuntimeException failure) {
            log.warn("Data sync target preflight failed for {}.{}.{} on datasource {}",
                    path.database, path.schema, path.table, datasourceId, failure);
            String reason = failure.getMessage() == null ? failure.getClass().getSimpleName() : failure.getMessage();
            warnings.add(issue("TARGET_TABLE_UNKNOWN", Level.WARNING,
                    "无法确认目标表是否存在: " + reason, datasourceId, path));
            return builder.status(TargetStatus.UNKNOWN)
                    .message("无法确认目标表是否存在: " + reason)
                    .build();
        }
    }

    private static Issue issue(String code, Level level, String message, int datasourceId, TargetPath path) {
        return Issue.builder()
                .code(code)
                .level(level)
                .message(message)
                .datasourceId(datasourceId)
                .database(path.database)
                .schema(path.schema)
                .table(path.table)
                .build();
    }

    private static boolean supportsAutoCreate(String connectorType) {
        String normalized = connectorType == null ? "" : connectorType.trim().toLowerCase(Locale.ROOT);
        return "jdbc".equals(normalized) || "doris".equals(normalized);
    }

    private static final class TargetPath {
        private final String database;
        private final String schema;
        private final String table;

        private TargetPath(String database, String schema, String table) {
            this.database = database;
            this.schema = schema;
            this.table = table;
        }

        private static TargetPath parse(String sinkTable) {
            String[] parts = sinkTable.split("\\.", -1);
            if (parts.length == 2) {
                return new TargetPath(parts[0], null, parts[1]);
            }
            if (parts.length == 3) {
                return new TargetPath(parts[0], parts[1], parts[2]);
            }
            throw new IllegalArgumentException("route sink-table: expected database.table or database.schema.table");
        }
    }
}
