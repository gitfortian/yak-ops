package io.yak.ops.multimodal.config;

import org.apache.commons.lang3.StringUtils;

import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.ResultSet;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import javax.sql.DataSource;

import org.springframework.beans.factory.InitializingBean;
import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Slf4j
@Component
@RequiredArgsConstructor
public class MultimodalSchemaGuard implements InitializingBean {

    private static final String[] REQUIRED_TABLES = {
            "t_yak_ops_mm_source",
            "t_yak_ops_mm_scan",
            "t_yak_ops_mm_provider",
            "t_yak_ops_mm_dataset",
            "t_yak_ops_mm_asset",
            "t_yak_ops_mm_asset_version",
            "t_yak_ops_mm_artifact",
            "t_yak_ops_mm_chunk",
            "t_yak_ops_mm_run",
            "t_yak_ops_mm_job",
            "t_yak_ops_mm_lineage_edge"
    };

    private final DataSource dataSource;

    @Override
    public void afterPropertiesSet() {
        try (Connection connection = dataSource.getConnection()) {
            String product = connection.getMetaData().getDatabaseProductName();
            Set<String> tables = existingTables(connection);
            List<String> missing = new ArrayList<>();
            for (String table : REQUIRED_TABLES) {
                if (!tables.contains(table.toLowerCase(Locale.ROOT))) {
                    missing.add(table);
                }
            }
            if (!missing.isEmpty()) {
                log.error("\n====================================================================\n"
                        + "[Multimodal] 数据库缺少多模态表：{}\n"
                        + "请按 docs/multimodal/migration.md 或 sql/yak-ops_{}.sql 的 Multimodal 段落补齐建表语句。\n"
                        + "缺失表会导致多模态数据管理与处理任务报错。\n"
                        + "====================================================================",
                        missing, product);
            }
        } catch (Exception exception) {
            log.warn("Multimodal schema guard skipped: {}", exception.getMessage());
        }
    }

    private Set<String> existingTables(Connection connection) throws Exception {
        Set<String> tables = new HashSet<>();
        DatabaseMetaData metaData = connection.getMetaData();
        try (ResultSet resultSet = metaData.getTables(connection.getCatalog(), null, "%", new String[]{"TABLE"})) {
            while (resultSet.next()) {
                String table = resultSet.getString("TABLE_NAME");
                if (StringUtils.isNotBlank(table)) {
                    tables.add(table.toLowerCase(Locale.ROOT));
                }
            }
        }
        return tables;
    }
}
