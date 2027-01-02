package io.yak.ops.mining.api.support;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.yak.ops.mining.api.descriptor.MiningAlgorithmCatalog;
import io.yak.ops.mining.api.model.MiningInputSpec;
import io.yak.ops.mining.api.model.MiningOutputSpec;
import io.yak.ops.mining.api.model.MiningPlan;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

class MiningPlanValidatorTest {

    @Test
    void catalogContainsFiveAlgorithms() {
        assertEquals(5, MiningAlgorithmCatalog.list().size());
        assertTrue(MiningAlgorithmCatalog.contains("KMEANS"));
        assertTrue(MiningAlgorithmCatalog.contains("APRIORI"));
        assertTrue(MiningAlgorithmCatalog.contains("LINEAR_REGRESSION"));
        assertTrue(MiningAlgorithmCatalog.contains("DECISION_TREE"));
        assertTrue(MiningAlgorithmCatalog.contains("ISOLATION_FOREST"));
    }

    @Test
    void validKMeansPlanPasses() {
        List<String> errors = MiningPlanValidator.validate(kmeansPlan());
        assertTrue(errors.isEmpty(), String.join(";", errors));
    }

    @Test
    void kMeansRequiresFeaturesAndValidK() {
        MiningPlan plan = kmeansPlan();
        plan.setParams(Collections.<String, Object>singletonMap("k", 1));
        plan.getFieldRoles().put("features", Collections.<String>emptyList());
        List<String> errors = MiningPlanValidator.validate(plan);
        assertFalse(errors.isEmpty());
        assertTrue(errors.stream().anyMatch(error -> error.contains("k")), String.join(";", errors));
        assertTrue(errors.stream().anyMatch(error -> error.contains("特征列")), String.join(";", errors));
    }

    @Test
    void unknownParamRejected() {
        MiningPlan plan = kmeansPlan();
        plan.getParams().put("unknown", 1);
        List<String> errors = MiningPlanValidator.validate(plan);
        assertTrue(errors.stream().anyMatch(error -> error.contains("不支持的参数")), String.join(";", errors));
    }

    @Test
    void aprioriRequiresExactlyOneInputModeAndBothOutputs() {
        MiningPlan plan = kmeansPlan();
        plan.setAlgorithmCode("APRIORI");
        Map<String, Object> params = new HashMap<>();
        params.put("minSupport", 0.1);
        params.put("minConfidence", 0.5);
        plan.setParams(params);
        Map<String, List<String>> roles = new LinkedHashMap<>();
        roles.put("transactionId", Collections.singletonList("tid"));
        roles.put("item", Collections.singletonList("item"));
        roles.put("items", Collections.singletonList("items"));
        plan.setFieldRoles(roles);
        plan.setOutput(MiningOutputSpec.builder()
                .datasourceId(2)
                .dbType("MYSQL")
                .database("db")
                .tables(Collections.singletonMap("RULES", "rules_out"))
                .writeMode("OVERWRITE")
                .build());
        List<String> errors = MiningPlanValidator.validate(plan);
        assertTrue(errors.stream().anyMatch(error -> error.contains("只能选择一种输入模式")), String.join(";", errors));
        assertTrue(errors.stream().anyMatch(error -> error.contains("ITEMSETS")), String.join(";", errors));
    }

    @Test
    void unsafeWhereClauseRejected() {
        MiningPlan plan = kmeansPlan();
        plan.getInput().setWhereClause("1=1; DROP TABLE users");
        List<String> errors = MiningPlanValidator.validate(plan);
        assertTrue(errors.stream().anyMatch(error -> error.contains("过滤条件")), String.join(";", errors));
    }

    @Test
    void sqlUtilsQuotesByDialect() {
        assertEquals("`db`.`tbl`", MiningSqlUtils.tableReference("MYSQL", "db", null, "tbl"));
        assertEquals("\"db\".\"tbl\"", MiningSqlUtils.tableReference("POSTGRESQL", "db", null, "tbl"));
        assertTrue(MiningSqlUtils.isSafeIdentifier("col_name$1"));
        assertFalse(MiningSqlUtils.isSafeIdentifier("col;drop"));
    }

    private MiningPlan kmeansPlan() {
        Map<String, Object> params = new HashMap<>();
        params.put("k", 3);
        Map<String, List<String>> roles = new LinkedHashMap<>();
        roles.put("key", Collections.singletonList("id"));
        roles.put("features", Arrays.asList("f1", "f2"));
        Map<String, String> tables = new LinkedHashMap<>();
        tables.put("RESULT", "kmeans_result");
        return MiningPlan.builder()
                .planVersion(MiningPlan.CURRENT_PLAN_VERSION)
                .executionNo("mn1")
                .projectCode(1L)
                .algorithmCode("KMEANS")
                .engineType("PYTHON")
                .params(params)
                .fieldRoles(roles)
                .input(MiningInputSpec.builder()
                        .datasourceId(1)
                        .dbType("H2")
                        .database("test")
                        .table("source_table")
                        .build())
                .output(MiningOutputSpec.builder()
                        .datasourceId(2)
                        .dbType("H2")
                        .database("test")
                        .tables(tables)
                        .writeMode("OVERWRITE")
                        .build())
                .build();
    }
}
