package io.yak.ops.multimodal.index;

import io.yak.ops.dao.entity.DataSource;
import io.yak.ops.dao.entity.MultimodalDatasetPO;
import io.yak.ops.plugin.datasource.api.datasource.DataSourceProcessor;
import io.yak.ops.plugin.datasource.api.utils.DataSourceUtils;
import io.yak.ops.spi.datasource.ConnectionParam;

import org.apache.commons.lang3.StringUtils;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.stream.Collectors;

import org.springframework.stereotype.Component;

import lombok.extern.slf4j.Slf4j;

@Slf4j
@Component
public class DorisRetrievalIndex implements RetrievalIndex {

    private static final String COLUMNS = "chunk_id, asset_id, version_id, modality, text, locator_json, metadata_json";

    @Override
    public void ensureTable(MultimodalDatasetPO dataset, DataSource dataSource, Integer dimensions) {
        String table = requireTable(dataset);
        String ddl = "CREATE TABLE IF NOT EXISTS `" + table + "` ("
                + "`project_code` BIGINT NOT NULL, "
                + "`dataset_id` BIGINT NOT NULL, "
                + "`asset_id` BIGINT NOT NULL, "
                + "`version_id` BIGINT NOT NULL, "
                + "`chunk_id` VARCHAR(128) NOT NULL, "
                + "`modality` VARCHAR(16) NOT NULL, "
                + "`text` STRING, "
                + "`embedding` ARRAY<FLOAT>, "
                + "`locator_json` STRING, "
                + "`metadata_json` STRING, "
                + "`create_time` DATETIME"
                + ") ENGINE=OLAP "
                + "DUPLICATE KEY(`project_code`, `dataset_id`, `asset_id`) "
                + "DISTRIBUTED BY HASH(`asset_id`) BUCKETS 4 "
                + "PROPERTIES(\"replication_num\" = \"1\")";
        try (Connection connection = open(dataSource); Statement statement = connection.createStatement()) {
            statement.execute(ddl);
        } catch (Exception exception) {
            throw new IllegalStateException("创建 Doris 检索表失败: " + exception.getMessage(), exception);
        }
    }

    @Override
    public void replaceAssetChunks(MultimodalDatasetPO dataset, DataSource dataSource, long assetId, long versionId,
                                   List<IndexChunk> chunks) {
        String table = requireTable(dataset);
        try (Connection connection = open(dataSource)) {
            connection.setAutoCommit(false);
            try {
                try (
                        PreparedStatement delete = connection.prepareStatement(
                                "DELETE FROM `" + table
                                        + "` WHERE project_code = ? AND dataset_id = ? AND asset_id = ?")) {
                    delete.setLong(1, dataset.getProjectCode());
                    delete.setLong(2, dataset.getId());
                    delete.setLong(3, assetId);
                    delete.executeUpdate();
                }
                if (chunks != null) {
                    String insertPrefix = "INSERT INTO `" + table + "` (`project_code`, `dataset_id`, `asset_id`, "
                            + "`version_id`, `chunk_id`, `modality`, `text`, `embedding`, `locator_json`, "
                            + "`metadata_json`, `create_time`) VALUES (?, ?, ?, ?, ?, ?, ?, ";
                    String insertSuffix = ", ?, ?, NOW())";
                    for (IndexChunk chunk : chunks) {
                        String vector = vectorLiteral(chunk.getEmbedding());
                        String sql = insertPrefix + (vector == null ? "NULL" : vector) + insertSuffix;
                        try (PreparedStatement statement = connection.prepareStatement(sql)) {
                            statement.setLong(1, dataset.getProjectCode());
                            statement.setLong(2, dataset.getId());
                            statement.setLong(3, assetId);
                            statement.setLong(4, versionId);
                            statement.setString(5, chunk.getChunkId());
                            statement.setString(6, chunk.getModality());
                            statement.setString(7, chunk.getText());
                            statement.setString(8, chunk.getLocatorJson());
                            statement.setString(9, chunk.getMetadataJson());
                            statement.executeUpdate();
                        }
                    }
                }
                connection.commit();
            } catch (Exception exception) {
                connection.rollback();
                throw exception;
            }
        } catch (Exception exception) {
            throw new IllegalStateException("写入 Doris 检索表失败: " + exception.getMessage(), exception);
        }
    }

    @Override
    public void deleteAsset(MultimodalDatasetPO dataset, DataSource dataSource, long assetId) {
        String table = requireTable(dataset);
        try (
                Connection connection = open(dataSource);
                PreparedStatement statement = connection.prepareStatement(
                        "DELETE FROM `" + table + "` WHERE project_code = ? AND dataset_id = ? AND asset_id = ?")) {
            statement.setLong(1, dataset.getProjectCode());
            statement.setLong(2, dataset.getId());
            statement.setLong(3, assetId);
            statement.executeUpdate();
        } catch (Exception exception) {
            throw new IllegalStateException("删除 Doris 检索数据失败: " + exception.getMessage(), exception);
        }
    }

    @Override
    public void deleteVersion(MultimodalDatasetPO dataset, DataSource dataSource, long assetId, long versionId) {
        String table = requireTable(dataset);
        try (
                Connection connection = open(dataSource);
                PreparedStatement statement = connection.prepareStatement(
                        "DELETE FROM `" + table + "` WHERE project_code = ? AND dataset_id = ? "
                                + "AND asset_id = ? AND version_id = ?")) {
            statement.setLong(1, dataset.getProjectCode());
            statement.setLong(2, dataset.getId());
            statement.setLong(3, assetId);
            statement.setLong(4, versionId);
            statement.executeUpdate();
        } catch (Exception exception) {
            throw new IllegalStateException("删除 Doris 检索数据失败: " + exception.getMessage(), exception);
        }
    }

    @Override
    public List<IndexChunk> searchKeyword(MultimodalDatasetPO dataset, DataSource dataSource, String query,
                                          List<Long> assetIds, String modality, int limit) {
        List<String> terms = terms(query);
        if (terms.isEmpty()) {
            return new ArrayList<>();
        }
        String table = requireTable(dataset);
        StringBuilder sql = new StringBuilder("SELECT " + COLUMNS + " FROM `").append(table)
                .append("` WHERE project_code = ? AND dataset_id = ?");
        List<Object> params = new ArrayList<>();
        params.add(dataset.getProjectCode());
        params.add(dataset.getId());
        appendFilters(sql, params, assetIds, modality);
        sql.append(" AND (");
        for (int i = 0; i < terms.size(); i++) {
            if (i > 0) {
                sql.append(" OR ");
            }
            sql.append("LOWER(text) LIKE ? ESCAPE '!'");
            params.add("%" + likeTerm(terms.get(i).toLowerCase(Locale.ROOT)) + "%");
        }
        sql.append(") LIMIT ?");
        params.add(Math.max(limit * 5, 50));
        List<IndexChunk> results = new ArrayList<>();
        try (
                Connection connection = open(dataSource);
                PreparedStatement statement = connection.prepareStatement(sql.toString())) {
            bind(statement, params);
            try (ResultSet resultSet = statement.executeQuery()) {
                while (resultSet.next()) {
                    IndexChunk chunk = readChunk(resultSet);
                    chunk.setScore(keywordScore(chunk.getText(), terms));
                    results.add(chunk);
                }
            }
        } catch (Exception exception) {
            throw new IllegalStateException("Doris 关键词检索失败: " + exception.getMessage(), exception);
        }
        results.sort(Comparator.comparing(IndexChunk::getScore,
                Comparator.nullsLast(Comparator.reverseOrder())));
        return results.size() > limit ? new ArrayList<>(results.subList(0, limit)) : results;
    }

    @Override
    public List<IndexChunk> searchVector(MultimodalDatasetPO dataset, DataSource dataSource, List<Float> vector,
                                         List<Long> assetIds, String modality, int limit) {
        if (vector == null || vector.isEmpty()) {
            return new ArrayList<>();
        }
        String table = requireTable(dataset);
        String literal = vectorLiteral(vector);
        StringBuilder sql = new StringBuilder("SELECT " + COLUMNS + ", cosine_distance(embedding, ")
                .append(literal).append(") AS distance FROM `").append(table)
                .append("` WHERE project_code = ? AND dataset_id = ?");
        List<Object> params = new ArrayList<>();
        params.add(dataset.getProjectCode());
        params.add(dataset.getId());
        appendFilters(sql, params, assetIds, modality);
        sql.append(" ORDER BY distance ASC LIMIT ?");
        params.add(Math.max(limit, 1));
        List<IndexChunk> results = new ArrayList<>();
        try (
                Connection connection = open(dataSource);
                PreparedStatement statement = connection.prepareStatement(sql.toString())) {
            bind(statement, params);
            try (ResultSet resultSet = statement.executeQuery()) {
                while (resultSet.next()) {
                    IndexChunk chunk = readChunk(resultSet);
                    double distance = resultSet.getDouble("distance");
                    if (!resultSet.wasNull()) {
                        chunk.setScore(1D / (1D + Math.max(0D, distance)));
                    }
                    results.add(chunk);
                }
            }
        } catch (Exception exception) {
            throw new IllegalStateException("Doris 向量检索失败: " + exception.getMessage(), exception);
        }
        return results;
    }

    @Override
    public void dropTable(String tableName, DataSource dataSource) {
        if (StringUtils.isBlank(tableName) || !tableName.matches("[A-Za-z0-9_]+")) {
            return;
        }
        try (Connection connection = open(dataSource); Statement statement = connection.createStatement()) {
            statement.execute("DROP TABLE IF EXISTS `" + tableName + "`");
        } catch (Exception exception) {
            throw new IllegalStateException("删除 Doris 检索表失败: " + exception.getMessage(), exception);
        }
    }

    @Override
    public void testConnection(DataSource dataSource) {
        try (
                Connection connection = open(dataSource);
                Statement statement = connection.createStatement();
                ResultSet resultSet = statement.executeQuery("SELECT 1")) {
            resultSet.next();
        } catch (Exception exception) {
            throw new IllegalStateException("Doris 连接测试失败: " + exception.getMessage(), exception);
        }
    }

    private void appendFilters(StringBuilder sql, List<Object> params, List<Long> assetIds, String modality) {
        if (assetIds != null && !assetIds.isEmpty()) {
            sql.append(" AND asset_id IN (");
            for (int i = 0; i < assetIds.size(); i++) {
                if (i > 0) {
                    sql.append(",");
                }
                sql.append("?");
                params.add(assetIds.get(i));
            }
            sql.append(")");
        }
        if (StringUtils.isNotBlank(modality)) {
            sql.append(" AND modality = ?");
            params.add(modality);
        }
    }

    private void bind(PreparedStatement statement, List<Object> params) throws Exception {
        for (int i = 0; i < params.size(); i++) {
            statement.setObject(i + 1, params.get(i));
        }
    }

    private IndexChunk readChunk(ResultSet resultSet) throws Exception {
        IndexChunk chunk = new IndexChunk();
        chunk.setChunkId(resultSet.getString("chunk_id"));
        chunk.setAssetId(resultSet.getLong("asset_id"));
        chunk.setVersionId(resultSet.getLong("version_id"));
        chunk.setModality(resultSet.getString("modality"));
        chunk.setText(resultSet.getString("text"));
        chunk.setLocatorJson(resultSet.getString("locator_json"));
        chunk.setMetadataJson(resultSet.getString("metadata_json"));
        return chunk;
    }

    private double keywordScore(String text, List<String> terms) {
        if (StringUtils.isBlank(text)) {
            return 0D;
        }
        String lower = text.toLowerCase(Locale.ROOT);
        double score = 0D;
        for (String term : terms) {
            int index = lower.indexOf(term);
            while (index >= 0) {
                score += 1D;
                index = lower.indexOf(term, index + term.length());
            }
        }
        return score;
    }

    private String likeTerm(String value) {
        return value.replace("!", "!!").replace("%", "!%").replace("_", "!_");
    }

    private List<String> terms(String query) {
        if (StringUtils.isBlank(query)) {
            return Collections.emptyList();
        }
        return Arrays.stream(query.trim().split("\\s+"))
                .filter(StringUtils::isNotBlank)
                .distinct()
                .collect(Collectors.toList());
    }

    private String vectorLiteral(List<Float> vector) {
        if (vector == null || vector.isEmpty()) {
            return null;
        }
        StringBuilder builder = new StringBuilder("[");
        for (int i = 0; i < vector.size(); i++) {
            Float value = vector.get(i);
            if (value == null || value.isNaN() || value.isInfinite()) {
                throw new IllegalArgumentException("向量包含非法数值");
            }
            if (i > 0) {
                builder.append(",");
            }
            builder.append(value);
        }
        return builder.append("]").toString();
    }

    private Connection open(DataSource dataSource) throws Exception {
        DataSourceProcessor processor = DataSourceUtils.getDatasourceProcessor(dataSource.getType());
        if (processor == null) {
            throw new IllegalStateException("数据源插件未加载: " + dataSource.getType());
        }
        ConnectionParam param = processor.createConnectionParams(dataSource.getConnectionParams());
        return processor.getConnection(param);
    }

    private String requireTable(MultimodalDatasetPO dataset) {
        String table = dataset.getIndexTable();
        if (StringUtils.isBlank(table) || !table.matches("[A-Za-z0-9_]+")) {
            throw new IllegalStateException("Dataset 尚未配置有效的检索表");
        }
        return table;
    }
}
