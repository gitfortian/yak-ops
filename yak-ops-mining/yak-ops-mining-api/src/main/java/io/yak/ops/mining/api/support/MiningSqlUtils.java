package io.yak.ops.mining.api.support;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/** Identifier quoting and safety checks shared by Worker data access implementations. */
public final class MiningSqlUtils {

    private static final Pattern SAFE_IDENTIFIER = Pattern.compile("^[\\p{L}_][\\p{L}\\p{N}_$]*$");
    private static final Pattern UNSAFE_WHERE = Pattern.compile("(?is)(;|--|/\\*|\\*/|\\b(INSERT|UPDATE|DELETE|DROP|"
            + "ALTER|TRUNCATE|CREATE|GRANT|REVOKE|MERGE|CALL|EXEC|EXECUTE|REPLACE|UPSERT)\\b)");
    private static final Set<String> BACKTICK_DIALECTS = new HashSet<>(Arrays.asList(
            "MYSQL", "DORIS", "STARROCKS", "OCEANBASE", "CLICKHOUSE", "HIVE", "MARIADB"));
    private static final Set<String> AUTO_CREATE_DIALECTS = new HashSet<>(Arrays.asList(
            "MYSQL", "MARIADB", "DORIS", "STARROCKS", "OCEANBASE", "H2", "POSTGRESQL",
            "ORACLE", "DAMENG", "SQLSERVER", "AZURESQL"));

    private MiningSqlUtils() {
    }

    public static boolean isSafeIdentifier(String identifier) {
        return identifier != null && SAFE_IDENTIFIER.matcher(identifier.trim()).matches();
    }

    public static boolean isSafeWhereClause(String whereClause) {
        if (whereClause == null || whereClause.trim().isEmpty()) {
            return true;
        }
        return !UNSAFE_WHERE.matcher(whereClause).find();
    }

    public static String quoteIdentifier(String dbType, String identifier) {
        String name = identifier == null ? "" : identifier.trim();
        if (!isSafeIdentifier(name)) {
            throw new IllegalArgumentException("非法的标识符：" + identifier);
        }
        char quote = useBackticks(dbType) ? '`' : '"';
        return quote + name.replace(String.valueOf(quote), String.valueOf(quote) + quote) + quote;
    }

    public static String tableReference(String dbType, String database, String schema, String table) {
        if (table == null || table.trim().isEmpty()) {
            throw new IllegalArgumentException("表名不能为空");
        }
        List<String> parts = new ArrayList<>();
        if (database != null && !database.trim().isEmpty()) {
            parts.add(quoteIdentifier(dbType, database.trim()));
        }
        if (schema != null && !schema.trim().isEmpty()) {
            parts.add(quoteIdentifier(dbType, schema.trim()));
        }
        parts.add(quoteIdentifier(dbType, table.trim()));
        return String.join(".", parts);
    }

    public static boolean useBackticks(String dbType) {
        return dbType != null && BACKTICK_DIALECTS.contains(dbType.trim().toUpperCase(Locale.ROOT));
    }

    public static boolean supportsAutoCreate(String dbType) {
        return dbType != null && AUTO_CREATE_DIALECTS.contains(dbType.trim().toUpperCase(Locale.ROOT));
    }

    /** Maps a runner logical type (BOOLEAN/INTEGER/LONG/DOUBLE/STRING) to a DDL type for the dialect. */
    public static String sqlTypeForColumn(String dbType, String logicalType) {
        String dialect = normalize(dbType);
        String type = logicalType == null ? "STRING" : logicalType.trim().toUpperCase(Locale.ROOT);
        boolean postgres = "POSTGRESQL".equals(dialect);
        boolean oracle = "ORACLE".equals(dialect) || "DAMENG".equals(dialect);
        boolean sqlserver = "SQLSERVER".equals(dialect) || "AZURESQL".equals(dialect);
        switch (type) {
            case "BOOLEAN":
                if (oracle) {
                    return "NUMBER(1)";
                }
                if (sqlserver) {
                    return "BIT";
                }
                return "BOOLEAN";
            case "INTEGER":
                if (oracle) {
                    return "NUMBER(10)";
                }
                return "INT";
            case "LONG":
                if (oracle) {
                    return "NUMBER(19)";
                }
                return "BIGINT";
            case "DOUBLE":
                if (postgres) {
                    return "DOUBLE PRECISION";
                }
                if (oracle) {
                    return "BINARY_DOUBLE";
                }
                if (sqlserver) {
                    return "FLOAT";
                }
                return "DOUBLE";
            case "STRING":
            default:
                if (postgres) {
                    return "TEXT";
                }
                if (oracle) {
                    return "VARCHAR2(4000)";
                }
                if (sqlserver) {
                    return "NVARCHAR(4000)";
                }
                return "VARCHAR(4000)";
        }
    }

    private static String normalize(String dbType) {
        return dbType == null ? "" : dbType.trim().toUpperCase(Locale.ROOT);
    }
}
