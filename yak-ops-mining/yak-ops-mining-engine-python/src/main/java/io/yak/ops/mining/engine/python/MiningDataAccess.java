package io.yak.ops.mining.engine.python;

import io.yak.ops.mining.api.descriptor.MiningAlgorithmCatalog;
import io.yak.ops.mining.api.descriptor.MiningAlgorithmDescriptor;
import io.yak.ops.mining.api.descriptor.MiningFieldRole;
import io.yak.ops.mining.api.error.MiningErrorCode;
import io.yak.ops.mining.api.error.MiningException;
import io.yak.ops.mining.api.model.MiningInputSpec;
import io.yak.ops.mining.api.model.MiningOutputSpec;
import io.yak.ops.mining.api.model.MiningOutputTable;
import io.yak.ops.mining.api.model.MiningPlan;
import io.yak.ops.mining.api.spi.MiningExecutionContext;
import io.yak.ops.mining.api.support.MiningSqlUtils;

import org.apache.commons.lang3.StringUtils;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.Date;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.Statement;
import java.sql.Time;
import java.sql.Timestamp;
import java.sql.Types;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/** Java-side input export and output table writing for the PYTHON mining engine. */
public class MiningDataAccess {

    private static final int FETCH_SIZE = 500;
    private static final int BATCH_SIZE = 500;

    private final ObjectMapper objectMapper = new ObjectMapper();

    public ExportSummary exportInput(MiningPlan plan, Connection connection, File workDir,
                                     MiningExecutionContext context) throws Exception {
        MiningInputSpec input = plan.getInput();
        List<String> columns = selectedColumns(plan);
        if (columns.isEmpty()) {
            throw new MiningException(MiningErrorCode.INVALID_PLAN, "没有可导出的输入字段");
        }
        String dbType = input.getDbType();
        StringBuilder sql = new StringBuilder("SELECT ");
        for (int index = 0; index < columns.size(); index++) {
            if (index > 0) {
                sql.append(", ");
            }
            sql.append(MiningSqlUtils.quoteIdentifier(dbType, columns.get(index)));
        }
        sql.append(" FROM ").append(MiningSqlUtils.tableReference(
                dbType, input.getDatabase(), input.getSchema(), input.getTable()));
        if (StringUtils.isNotBlank(input.getWhereClause())) {
            if (!MiningSqlUtils.isSafeWhereClause(input.getWhereClause())) {
                throw new MiningException(MiningErrorCode.INVALID_PLAN, "过滤条件包含不安全字符");
            }
            sql.append(" WHERE (").append(input.getWhereClause().trim()).append(")");
        }
        int maxRows = plan.getLimits() == null || plan.getLimits().getMaxRows() == null
                ? 100000
                : plan.getLimits().getMaxRows();
        long maxBytes = plan.getLimits() == null || plan.getLimits().getMaxInputBytes() == null
                ? 268435456L
                : plan.getLimits().getMaxInputBytes();
        File inputFile = new File(workDir, "input.jsonl");
        File schemaFile = new File(workDir, "schema.json");
        long rows = 0L;
        long bytes = 0L;
        List<Map<String, String>> schema = new ArrayList<>();
        try (
                Statement statement = connection.createStatement(ResultSet.TYPE_FORWARD_ONLY,
                        ResultSet.CONCUR_READ_ONLY)) {
            statement.setFetchSize(FETCH_SIZE);
            context.log("[mining] export input sql: " + sql);
            try (
                    ResultSet resultSet = statement.executeQuery(sql.toString());
                    BufferedWriter writer = new BufferedWriter(new OutputStreamWriter(
                            new FileOutputStream(inputFile), StandardCharsets.UTF_8))) {
                ResultSetMetaData metaData = resultSet.getMetaData();
                List<Integer> sqlTypes = new ArrayList<>();
                for (int index = 0; index < columns.size(); index++) {
                    int columnIndex = index + 1;
                    sqlTypes.add(metaData.getColumnType(columnIndex));
                    Map<String, String> item = new LinkedHashMap<>();
                    item.put("name", columns.get(index));
                    item.put("type", normalizeType(metaData.getColumnType(columnIndex)));
                    schema.add(item);
                }
                while (resultSet.next()) {
                    rows++;
                    if (rows > maxRows) {
                        throw new MiningException(MiningErrorCode.RESOURCE_ROWS_LIMIT,
                                "输入行数超过上限 " + maxRows + "，请缩小数据范围或切换引擎");
                    }
                    ObjectNode row = objectMapper.createObjectNode();
                    for (int index = 0; index < columns.size(); index++) {
                        putValue(row, columns.get(index), resultSet, index + 1, sqlTypes.get(index));
                    }
                    String line = objectMapper.writeValueAsString(row) + "\n";
                    bytes += line.getBytes(StandardCharsets.UTF_8).length;
                    if (bytes > maxBytes) {
                        throw new MiningException(MiningErrorCode.RESOURCE_INPUT_BYTES,
                                "导出输入数据超过字节上限 " + maxBytes + " 字节");
                    }
                    writer.write(line);
                }
            }
        } catch (MiningException exception) {
            throw exception;
        } catch (Exception exception) {
            throw new MiningException(MiningErrorCode.INPUT_EXPORT_FAILED,
                    "导出输入数据失败：" + safeMessage(exception), exception);
        }
        try (
                BufferedWriter writer = new BufferedWriter(new OutputStreamWriter(
                        new FileOutputStream(schemaFile), StandardCharsets.UTF_8))) {
            writer.write(objectMapper.writeValueAsString(schema));
        }
        context.reportProgress("export", 8);
        context.log("[mining] exported " + rows + " rows, " + bytes + " bytes");
        return new ExportSummary(rows, columns);
    }

    public List<MiningOutputTable> writeOutputs(MiningPlan plan, PythonResult result, Connection connection,
                                                File workDir, MiningExecutionContext context) throws Exception {
        MiningOutputSpec output = plan.getOutput();
        if (result.getOutputs() == null || result.getOutputs().isEmpty()) {
            throw new MiningException(MiningErrorCode.ALGORITHM_FAILED, "算法未返回结果数据集");
        }
        List<MiningOutputTable> tables = new ArrayList<>();
        String dbType = output.getDbType();
        boolean overwrite = output.getWriteMode() == null
                || !"APPEND".equalsIgnoreCase(output.getWriteMode().trim());
        try {
            for (PythonResult.Output dataset : result.getOutputs()) {
                String tableName = output.getTables() == null ? null : output.getTables().get(dataset.getDataset());
                if (StringUtils.isBlank(tableName)) {
                    throw new MiningException(MiningErrorCode.INVALID_PLAN,
                            "缺少输出数据集 " + dataset.getDataset() + " 的目标表配置");
                }
                String tableRef = MiningSqlUtils.tableReference(
                        dbType, output.getDatabase(), output.getSchema(), tableName.trim());
                File dataFile = new File(workDir, dataset.getFileName());
                if (!dataFile.isFile()) {
                    throw new MiningException(MiningErrorCode.OUTPUT_WRITE_FAILED,
                            "结果数据文件不存在：" + dataset.getFileName());
                }
                long written = writeDataset(connection, dbType, tableRef, overwrite, dataset, dataFile, context);
                tables.add(MiningOutputTable.builder()
                        .dataset(dataset.getDataset())
                        .tableName(tableName.trim())
                        .rowCount(written)
                        .build());
            }
        } catch (MiningException exception) {
            throw exception;
        } catch (Exception exception) {
            throw new MiningException(MiningErrorCode.OUTPUT_WRITE_FAILED,
                    "写入输出表失败：" + safeMessage(exception), exception);
        }
        return tables;
    }

    private long writeDataset(Connection connection, String dbType, String tableRef, boolean overwrite,
                              PythonResult.Output dataset, File dataFile,
                              MiningExecutionContext context) throws Exception {
        List<PythonResult.Column> columns = dataset.getColumns();
        if (columns == null || columns.isEmpty()) {
            throw new MiningException(MiningErrorCode.OUTPUT_WRITE_FAILED,
                    "结果数据集 " + dataset.getDataset() + " 缺少列定义");
        }
        Map<String, Integer> targetColumns;
        try {
            targetColumns = loadTargetColumns(connection, tableRef);
        } catch (MiningException loadError) {
            if (!MiningSqlUtils.supportsAutoCreate(dbType)) {
                throw new MiningException(MiningErrorCode.OUTPUT_WRITE_FAILED,
                        "输出表不存在或无法访问，且数据源类型 " + dbType
                                + " 不支持自动建表，请预先创建输出表并保证列兼容：" + tableRef,
                        loadError);
            }
            createTable(connection, dbType, tableRef, dataset);
            context.log("[mining] auto-created output table " + tableRef);
            targetColumns = loadTargetColumns(connection, tableRef);
        }
        List<String> insertColumns = new ArrayList<>();
        List<Integer> targetTypes = new ArrayList<>();
        Set<String> seenColumns = new LinkedHashSet<>();
        List<String> missingColumns = new ArrayList<>();
        for (PythonResult.Column column : columns) {
            if (!MiningSqlUtils.isSafeIdentifier(column.getName())) {
                throw new MiningException(MiningErrorCode.OUTPUT_WRITE_FAILED, "结果列名非法：" + column.getName());
            }
            if (!seenColumns.add(column.getName().toLowerCase(Locale.ROOT))) {
                throw new MiningException(MiningErrorCode.OUTPUT_WRITE_FAILED,
                        "结果数据集 " + dataset.getDataset() + " 存在重复列：" + column.getName());
            }
            Integer sqlType = targetColumns.get(column.getName().toLowerCase(Locale.ROOT));
            if (sqlType == null) {
                missingColumns.add(column.getName() + "(" + column.getDataType() + ")");
                continue;
            }
            insertColumns.add(column.getName());
            targetTypes.add(sqlType);
        }
        if (!missingColumns.isEmpty()) {
            throw new MiningException(MiningErrorCode.OUTPUT_WRITE_FAILED,
                    "输出表 " + tableRef + " 缺少结果列：" + String.join(", ", missingColumns)
                            + "；结果数据集 " + dataset.getDataset() + " 需要的列："
                            + describeColumns(columns) + "，请调整目标表结构或启用自动建表");
        }
        StringBuilder insertSql = new StringBuilder("INSERT INTO ").append(tableRef).append(" (");
        for (int index = 0; index < insertColumns.size(); index++) {
            if (index > 0) {
                insertSql.append(", ");
            }
            insertSql.append(MiningSqlUtils.quoteIdentifier(dbType, insertColumns.get(index)));
        }
        insertSql.append(") VALUES (");
        for (int index = 0; index < insertColumns.size(); index++) {
            if (index > 0) {
                insertSql.append(", ");
            }
            insertSql.append("?");
        }
        insertSql.append(")");
        boolean previousAutoCommit = connection.getAutoCommit();
        connection.setAutoCommit(false);
        long written = 0L;
        try {
            if (overwrite) {
                try (Statement statement = connection.createStatement()) {
                    statement.executeUpdate("DELETE FROM " + tableRef);
                }
            }
            try (
                    BufferedReader reader = new BufferedReader(new InputStreamReader(
                            new FileInputStream(dataFile), StandardCharsets.UTF_8));
                    PreparedStatement statement = connection.prepareStatement(insertSql.toString())) {
                String line;
                int pending = 0;
                while ((line = reader.readLine()) != null) {
                    if (line.trim().isEmpty()) {
                        continue;
                    }
                    JsonNode node = objectMapper.readTree(line);
                    for (int index = 0; index < insertColumns.size(); index++) {
                        bindValue(statement, index + 1, node.get(insertColumns.get(index)), targetTypes.get(index));
                    }
                    statement.addBatch();
                    pending++;
                    written++;
                    if (pending >= BATCH_SIZE) {
                        statement.executeBatch();
                        pending = 0;
                    }
                }
                if (pending > 0) {
                    statement.executeBatch();
                }
            }
            connection.commit();
            context.log("[mining] wrote " + written + " rows to " + tableRef);
        } catch (Exception exception) {
            try {
                connection.rollback();
            } catch (Exception ignored) {
                // ignore rollback failure
            }
            if (exception instanceof MiningException) {
                throw exception;
            }
            throw new MiningException(MiningErrorCode.OUTPUT_WRITE_FAILED,
                    "写入输出表 " + tableRef + " 失败：" + safeMessage(exception), exception);
        } finally {
            try {
                connection.setAutoCommit(previousAutoCommit);
            } catch (Exception ignored) {
                // ignore restore failure
            }
        }
        return written;
    }

    private Map<String, Integer> loadTargetColumns(Connection connection, String tableRef) throws Exception {
        Map<String, Integer> columns = new HashMap<>();
        try (
                Statement statement = connection.createStatement();
                ResultSet resultSet = statement.executeQuery("SELECT * FROM " + tableRef + " WHERE 1 = 0")) {
            ResultSetMetaData metaData = resultSet.getMetaData();
            for (int index = 1; index <= metaData.getColumnCount(); index++) {
                columns.put(metaData.getColumnName(index).toLowerCase(Locale.ROOT), metaData.getColumnType(index));
            }
        } catch (Exception exception) {
            throw new MiningException(MiningErrorCode.OUTPUT_WRITE_FAILED,
                    "输出表不存在或无法访问：" + tableRef + "（" + safeMessage(exception) + "）", exception);
        }
        return columns;
    }

    private void createTable(Connection connection, String dbType, String tableRef,
                             PythonResult.Output dataset) {
        StringBuilder ddl = new StringBuilder("CREATE TABLE ").append(tableRef).append(" (");
        List<PythonResult.Column> columns = dataset.getColumns();
        for (int index = 0; index < columns.size(); index++) {
            if (index > 0) {
                ddl.append(", ");
            }
            PythonResult.Column column = columns.get(index);
            ddl.append(MiningSqlUtils.quoteIdentifier(dbType, column.getName()))
                    .append(' ')
                    .append(MiningSqlUtils.sqlTypeForColumn(dbType, column.getDataType()));
        }
        ddl.append(')');
        try (Statement statement = connection.createStatement()) {
            statement.execute(ddl.toString());
        } catch (Exception exception) {
            throw new MiningException(MiningErrorCode.OUTPUT_WRITE_FAILED,
                    "自动创建输出表 " + tableRef + " 失败：" + safeMessage(exception), exception);
        }
    }

    private static String describeColumns(List<PythonResult.Column> columns) {
        List<String> descriptions = new ArrayList<>();
        for (PythonResult.Column column : columns) {
            descriptions.add(column.getName() + "(" + column.getDataType() + ")");
        }
        return String.join(", ", descriptions);
    }

    private void putValue(ObjectNode row, String name, ResultSet resultSet, int index, int sqlType) throws Exception {
        Object value = resultSet.getObject(index);
        if (value == null) {
            row.putNull(name);
            return;
        }
        switch (sqlType) {
            case Types.BOOLEAN:
            case Types.BIT:
                row.put(name, resultSet.getBoolean(index));
                break;
            case Types.TINYINT:
            case Types.SMALLINT:
            case Types.INTEGER:
                row.put(name, resultSet.getLong(index));
                break;
            case Types.BIGINT:
                row.put(name, resultSet.getLong(index));
                break;
            case Types.FLOAT:
            case Types.REAL:
            case Types.DOUBLE:
                double doubleValue = resultSet.getDouble(index);
                if (Double.isNaN(doubleValue) || Double.isInfinite(doubleValue)) {
                    row.putNull(name);
                } else {
                    row.put(name, doubleValue);
                }
                break;
            case Types.NUMERIC:
            case Types.DECIMAL:
                BigDecimal decimal = resultSet.getBigDecimal(index);
                if (decimal == null) {
                    row.putNull(name);
                } else if (decimal.scale() <= 0) {
                    row.put(name, decimal.toBigInteger());
                } else {
                    row.put(name, decimal);
                }
                break;
            case Types.DATE:
                row.put(name, resultSet.getDate(index).toString());
                break;
            case Types.TIME:
                Time time = resultSet.getTime(index);
                row.put(name, time == null ? null : time.toString());
                break;
            case Types.TIMESTAMP:
                Timestamp timestamp = resultSet.getTimestamp(index);
                row.put(name, timestamp == null ? null : timestamp.toString());
                break;
            default:
                row.put(name, String.valueOf(value));
                break;
        }
    }

    private void bindValue(PreparedStatement statement, int index, JsonNode node, int sqlType) throws Exception {
        if (node == null || node.isNull()) {
            statement.setNull(index, sqlType);
            return;
        }
        switch (sqlType) {
            case Types.BOOLEAN:
            case Types.BIT:
                statement.setBoolean(index, node.isBoolean() ? node.asBoolean()
                        : "true".equalsIgnoreCase(node.asText()) || "1".equals(node.asText()));
                break;
            case Types.TINYINT:
            case Types.SMALLINT:
            case Types.INTEGER:
                statement.setInt(index, new BigDecimal(node.asText()).intValue());
                break;
            case Types.BIGINT:
                statement.setLong(index, new BigDecimal(node.asText()).longValue());
                break;
            case Types.FLOAT:
            case Types.REAL:
            case Types.DOUBLE:
                statement.setDouble(index, node.asDouble());
                break;
            case Types.NUMERIC:
            case Types.DECIMAL:
                statement.setBigDecimal(index, new BigDecimal(node.asText()));
                break;
            case Types.DATE:
                statement.setDate(index, parseDate(node.asText()));
                break;
            case Types.TIME:
                statement.setTime(index, Time.valueOf(normalizeTime(node.asText())));
                break;
            case Types.TIMESTAMP:
                statement.setTimestamp(index, parseTimestamp(node.asText()));
                break;
            default:
                statement.setString(index, node.isTextual() ? node.asText() : node.toString());
                break;
        }
    }

    private Date parseDate(String text) {
        String value = text.trim();
        if (value.length() > 10) {
            value = value.substring(0, 10);
        }
        return Date.valueOf(value);
    }

    private String normalizeTime(String text) {
        String value = text.trim().replace('T', ' ');
        int space = value.indexOf(' ');
        return space > 0 ? value.substring(space + 1).substring(0, Math.min(8, value.length() - space - 1)) : value;
    }

    private Timestamp parseTimestamp(String text) {
        String value = text.trim().replace('T', ' ');
        if (value.endsWith("Z")) {
            value = value.substring(0, value.length() - 1);
        }
        int dot = value.indexOf('.');
        try {
            if (dot > 0) {
                String fraction = value.substring(dot + 1);
                if (fraction.length() > 9) {
                    value = value.substring(0, dot + 10);
                }
            }
            return Timestamp.valueOf(value);
        } catch (Exception exception) {
            return new Timestamp(parseDate(value).getTime());
        }
    }

    private List<String> selectedColumns(MiningPlan plan) {
        Map<String, List<String>> roles = plan.getFieldRoles();
        Set<String> columns = new LinkedHashSet<>();
        if (roles == null) {
            return new ArrayList<>();
        }
        MiningAlgorithmDescriptor descriptor = MiningAlgorithmCatalog.get(plan.getAlgorithmCode());
        if (descriptor != null && descriptor.getFieldRoles() != null) {
            for (MiningFieldRole role : descriptor.getFieldRoles()) {
                List<String> roleColumns = roles.get(role.getName());
                if (roleColumns != null) {
                    for (String column : roleColumns) {
                        if (StringUtils.isNotBlank(column)) {
                            columns.add(column.trim());
                        }
                    }
                }
            }
        }
        for (List<String> roleColumns : roles.values()) {
            if (roleColumns != null) {
                for (String column : roleColumns) {
                    if (StringUtils.isNotBlank(column)) {
                        columns.add(column.trim());
                    }
                }
            }
        }
        return new ArrayList<>(columns);
    }

    private static String normalizeType(int sqlType) {
        switch (sqlType) {
            case Types.BOOLEAN:
            case Types.BIT:
                return "BOOLEAN";
            case Types.TINYINT:
            case Types.SMALLINT:
            case Types.INTEGER:
                return "INTEGER";
            case Types.BIGINT:
                return "LONG";
            case Types.FLOAT:
            case Types.REAL:
            case Types.DOUBLE:
            case Types.NUMERIC:
            case Types.DECIMAL:
                return "DOUBLE";
            case Types.DATE:
                return "DATE";
            case Types.TIME:
            case Types.TIMESTAMP:
                return "TIMESTAMP";
            default:
                return "STRING";
        }
    }

    private static String safeMessage(Throwable throwable) {
        String message = throwable == null ? null : throwable.getMessage();
        if (StringUtils.isBlank(message)) {
            return throwable == null ? "unknown error" : throwable.getClass().getSimpleName();
        }
        return message.trim().length() <= 500 ? message.trim() : message.trim().substring(0, 500);
    }

    public static class ExportSummary {

        private final long rowCount;
        private final List<String> columns;

        public ExportSummary(long rowCount, List<String> columns) {
            this.rowCount = rowCount;
            this.columns = columns;
        }

        public long getRowCount() {
            return rowCount;
        }

        public List<String> getColumns() {
            return columns;
        }
    }
}
