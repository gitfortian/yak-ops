package io.yak.ops.mining.engine.python;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.yak.ops.mining.api.model.MiningInputSpec;
import io.yak.ops.mining.api.model.MiningLimits;
import io.yak.ops.mining.api.model.MiningOutputSpec;
import io.yak.ops.mining.api.model.MiningPlan;
import io.yak.ops.mining.api.model.MiningResult;
import io.yak.ops.mining.api.spi.MiningExecutionContext;

import java.io.File;
import java.nio.file.Files;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Local end-to-end test: H2 export -> Python algorithm -> Java output write. */
class PythonMiningEngineIntegrationTest {

    private static final String URL = "jdbc:h2:mem:mining_e2e;MODE=MySQL;DB_CLOSE_DELAY=-1;DATABASE_TO_LOWER=true";

    @BeforeAll
    static void configurePython() {
        String executable = System.getProperty("os.name", "").toLowerCase().contains("win") ? "python" : "python3";
        System.setProperty("yak-ops.mining.python.executable", executable);
        try (Connection connection = DriverManager.getConnection(URL, "sa", "");
                Statement statement = connection.createStatement()) {
            statement.execute("DROP ALL OBJECTS");
            statement.execute("CREATE TABLE source_num (id INT PRIMARY KEY, x1 DOUBLE, x2 DOUBLE, y DOUBLE, label VARCHAR(20))");
            statement.execute("CREATE TABLE out_kmeans (id INT, cluster_id INT, distance DOUBLE)");
            statement.execute("CREATE TABLE out_regression (id INT, prediction DOUBLE)");
            statement.execute("CREATE TABLE out_tree (id INT, prediction VARCHAR(20), probability DOUBLE)");
            statement.execute("CREATE TABLE out_forest (id INT, anomaly_score DOUBLE, is_anomaly BOOLEAN)");
            statement.execute("CREATE TABLE source_tx (tid INT, item VARCHAR(50))");
            statement.execute("CREATE TABLE out_rules (antecedent VARCHAR(200), consequent VARCHAR(200), "
                    + "support DOUBLE, confidence DOUBLE, lift DOUBLE)");
            statement.execute("CREATE TABLE out_itemsets (itemset VARCHAR(200), support DOUBLE)");
            for (int i = 1; i <= 20; i++) {
                statement.execute(String.format(
                        "INSERT INTO source_num VALUES (%d, %.1f, %.1f, %.1f, '%s')",
                        i, (double) i, i * 2.0, i * 3.0, i < 11 ? "A" : "B"));
            }
            String[][] transactions = {{"1", "bread"}, {"1", "milk"}, {"2", "bread"}, {"2", "milk"},
                    {"3", "bread"}, {"3", "eggs"}, {"4", "bread"}, {"4", "milk"}};
            for (String[] transaction : transactions) {
                statement.execute(String.format("INSERT INTO source_tx VALUES (%s, '%s')",
                        transaction[0], transaction[1]));
            }
        } catch (Exception exception) {
            throw new IllegalStateException(exception);
        }
    }

    @Test
    void runsAllFiveAlgorithmsEndToEnd(@TempDir File tempDir) throws Exception {
        PythonMiningEngine engine = new PythonMiningEngine();

        MiningResult kmeans = engine.execute(plan("KMEANS", Collections.<String, Object>singletonMap("k", 2),
                roles("key", "id", "features", "x1,x2"), "source_num", "out_kmeans", "out_kmeans", false),
                context(tempDir));
        assertEquals("PYTHON", kmeans.getSummary().get("engineType"));
        assertNotNull(kmeans.getSummary().get("clusterCounts"));
        assertEquals(20L, queryLong("SELECT COUNT(*) FROM out_kmeans"));

        MiningResult regression = engine.execute(plan("LINEAR_REGRESSION",
                Collections.<String, Object>singletonMap("fitIntercept", true),
                roles("key", "id", "features", "x1,x2", "label", "y"), "source_num",
                "out_regression", "out_regression", false), context(tempDir));
        assertNotNull(regression.getSummary().get("r2"));
        assertEquals(20L, queryLong("SELECT COUNT(*) FROM out_regression"));

        MiningResult tree = engine.execute(plan("DECISION_TREE", Collections.<String, Object>singletonMap("maxDepth", 3),
                roles("key", "id", "features", "x1,x2", "label", "label"), "source_num",
                "out_tree", "out_tree", false), context(tempDir));
        assertNotNull(tree.getSummary().get("accuracy"));
        assertEquals(20L, queryLong("SELECT COUNT(*) FROM out_tree"));

        MiningResult forest = engine.execute(plan("ISOLATION_FOREST",
                Collections.<String, Object>singletonMap("contamination", 0.2),
                roles("key", "id", "features", "x1,x2"), "source_num",
                "out_forest", "out_forest", false), context(tempDir));
        assertNotNull(forest.getSummary().get("anomalyCount"));
        assertEquals(20L, queryLong("SELECT COUNT(*) FROM out_forest"));

        Map<String, Object> aprioriParams = new LinkedHashMap<>();
        aprioriParams.put("minSupport", 0.5);
        aprioriParams.put("minConfidence", 0.5);
        aprioriParams.put("maxItemsetLength", 2);
        Map<String, String> aprioriTables = new LinkedHashMap<>();
        aprioriTables.put("RULES", "out_rules");
        aprioriTables.put("ITEMSETS", "out_itemsets");
        MiningPlan aprioriPlan = plan("APRIORI", aprioriParams,
                roles("transactionId", "tid", "item", "item"), "source_tx", null, null, false)
                .toBuilder().output(MiningOutputSpec.builder().datasourceId(1).dbType("H2")
                        .tables(aprioriTables).writeMode("OVERWRITE").build()).build();
        MiningResult apriori = engine.execute(aprioriPlan, context(tempDir));
        assertTrue(((Number) apriori.getSummary().get("ruleCount")).intValue() > 0);
        assertTrue(queryLong("SELECT COUNT(*) FROM out_rules") > 0);
        assertTrue(queryLong("SELECT COUNT(*) FROM out_itemsets") > 0);
    }

    @Test
    void autoCreatesMissingOutputTablesFromResultSchema(@TempDir File tempDir) throws Exception {
        PythonMiningEngine engine = new PythonMiningEngine();

        MiningResult kmeans = engine.execute(plan("KMEANS", Collections.<String, Object>singletonMap("k", 2),
                roles("key", "id", "features", "x1,x2"), "source_num", "out_kmeans_auto", null, false),
                context(tempDir));
        assertEquals(20L, kmeans.getOutputRows());
        assertEquals(20L, queryLong("SELECT COUNT(*) FROM out_kmeans_auto"));
        assertTrue(columnExists("out_kmeans_auto", "id"));
        assertTrue(columnExists("out_kmeans_auto", "cluster_id"));
        assertTrue(columnExists("out_kmeans_auto", "distance"));

        Map<String, Object> aprioriParams = new LinkedHashMap<>();
        aprioriParams.put("minSupport", 0.5);
        aprioriParams.put("minConfidence", 0.5);
        aprioriParams.put("maxItemsetLength", 2);
        Map<String, String> aprioriTables = new LinkedHashMap<>();
        aprioriTables.put("RULES", "out_rules_auto");
        aprioriTables.put("ITEMSETS", "out_itemsets_auto");
        MiningPlan aprioriPlan = plan("APRIORI", aprioriParams,
                roles("transactionId", "tid", "item", "item"), "source_tx", null, null, false)
                .toBuilder().output(MiningOutputSpec.builder().datasourceId(2).dbType("H2")
                        .tables(aprioriTables).writeMode("OVERWRITE").build()).build();
        MiningResult apriori = engine.execute(aprioriPlan, context(tempDir));
        assertTrue(((Number) apriori.getSummary().get("ruleCount")).intValue() > 0);
        assertTrue(queryLong("SELECT COUNT(*) FROM out_rules_auto") > 0);
        assertTrue(queryLong("SELECT COUNT(*) FROM out_itemsets_auto") > 0);
        assertTrue(columnExists("out_rules_auto", "antecedent"));
        assertTrue(columnExists("out_itemsets_auto", "itemset"));
    }

    private boolean columnExists(String table, String column) {
        try (Connection connection = DriverManager.getConnection(URL, "sa", "");
                Statement statement = connection.createStatement();
                ResultSet ignored = statement.executeQuery(
                        "SELECT " + column + " FROM " + table + " WHERE 1 = 0")) {
            return true;
        } catch (Exception exception) {
            return false;
        }
    }

    private long queryLong(String sql) throws Exception {
        try (Connection connection = DriverManager.getConnection(URL, "sa", "");
                Statement statement = connection.createStatement();
                ResultSet resultSet = statement.executeQuery(sql)) {
            resultSet.next();
            return resultSet.getLong(1);
        }
    }

    private MiningPlan plan(String algorithm, Map<String, Object> params, Map<String, List<String>> roles,
                            String sourceTable, String resultTable, String ignored, boolean unused) {
        Map<String, String> tables = new LinkedHashMap<>();
        if (resultTable != null) {
            tables.put("RESULT", resultTable);
        }
        return MiningPlan.builder()
                .planVersion(1)
                .executionNo("e2e-" + algorithm)
                .projectCode(1L)
                .algorithmCode(algorithm)
                .engineType("PYTHON")
                .params(params)
                .fieldRoles(roles)
                .input(MiningInputSpec.builder().datasourceId(1).dbType("H2")
                        .table(sourceTable).build())
                .output(MiningOutputSpec.builder().datasourceId(2).dbType("H2")
                        .tables(tables).writeMode("OVERWRITE").build())
                .limits(MiningLimits.builder().maxRows(1000).maxInputBytes(1000000L)
                        .memoryBudgetMb(256).timeoutSeconds(120).build())
                .build();
    }

    private Map<String, List<String>> roles(String... pairs) {
        Map<String, List<String>> roles = new LinkedHashMap<>();
        for (int index = 0; index < pairs.length; index += 2) {
            String role = pairs[index];
            String[] columns = pairs[index + 1].split(",");
            roles.put(role, new ArrayList<>(Arrays.asList(columns)));
        }
        return roles;
    }

    private MiningExecutionContext context(File tempDir) {
        return new MiningExecutionContext() {

            @Override
            public Connection openConnection(int datasourceId) throws Exception {
                return DriverManager.getConnection(URL, "sa", "");
            }

            @Override
            public File getWorkingDirectory() {
                File dir = new File(tempDir, "work");
                dir.mkdirs();
                return dir;
            }

            @Override
            public boolean isCanceled() {
                return false;
            }

            @Override
            public void checkCanceled() {
            }

            @Override
            public void log(String message) {
            }

            @Override
            public void reportProgress(String stage, int percent) {
            }

            @Override
            public void registerProcessId(int processId) {
            }
        };
    }
}
