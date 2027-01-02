package io.yak.ops.mining.api.descriptor;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Built-in algorithm descriptors shared by API validation, UI rendering and Worker execution. */
public final class MiningAlgorithmCatalog {

    public static final String KMEANS = "KMEANS";
    public static final String APRIORI = "APRIORI";
    public static final String LINEAR_REGRESSION = "LINEAR_REGRESSION";
    public static final String DECISION_TREE = "DECISION_TREE";
    public static final String ISOLATION_FOREST = "ISOLATION_FOREST";

    public static final String ROLE_KEY = "key";
    public static final String ROLE_FEATURES = "features";
    public static final String ROLE_LABEL = "label";
    public static final String ROLE_TRANSACTION_ID = "transactionId";
    public static final String ROLE_ITEM = "item";
    public static final String ROLE_ITEMS = "items";

    public static final String DATASET_RESULT = "RESULT";
    public static final String DATASET_RULES = "RULES";
    public static final String DATASET_ITEMSETS = "ITEMSETS";

    private static final List<MiningAlgorithmDescriptor> DESCRIPTORS;
    private static final Map<String, MiningAlgorithmDescriptor> BY_CODE;

    static {
        List<MiningAlgorithmDescriptor> list = new ArrayList<>();
        list.add(kMeans());
        list.add(apriori());
        list.add(linearRegression());
        list.add(decisionTree());
        list.add(isolationForest());
        DESCRIPTORS = Collections.unmodifiableList(list);
        Map<String, MiningAlgorithmDescriptor> map = new LinkedHashMap<>();
        for (MiningAlgorithmDescriptor descriptor : DESCRIPTORS) {
            map.put(descriptor.getCode(), descriptor);
        }
        BY_CODE = Collections.unmodifiableMap(map);
    }

    private MiningAlgorithmCatalog() {
    }

    public static List<MiningAlgorithmDescriptor> list() {
        return DESCRIPTORS;
    }

    public static MiningAlgorithmDescriptor get(String code) {
        if (code == null) {
            return null;
        }
        return BY_CODE.get(code.trim().toUpperCase(Locale.ROOT));
    }

    public static boolean contains(String code) {
        return get(code) != null;
    }

    public static List<String> codes() {
        return new ArrayList<>(BY_CODE.keySet());
    }

    private static MiningAlgorithmDescriptor kMeans() {
        return MiningAlgorithmDescriptor.builder()
                .code(KMEANS)
                .name("K-Means 聚类")
                .category("CLUSTERING")
                .description("按数值特征将样本划分为 K 个簇，输出每个样本的簇编号与簇中心摘要。")
                .fieldRoles(Arrays.asList(
                        role(ROLE_KEY, "主键列", "用于结果表回写与行对齐的唯一键列", true, true, "ANY"),
                        role(ROLE_FEATURES, "特征列", "参与聚类的数值特征列", true, true, "NUMERIC")))
                .params(Arrays.asList(
                        param("k", "簇数量", MiningParamType.INTEGER, true, 3, 2, 1000, "聚类的簇数量"),
                        param("maxIter", "最大迭代次数", MiningParamType.INTEGER, false, 300, 1, 10000, "算法最大迭代次数"),
                        param("seed", "随机种子", MiningParamType.INTEGER, false, 42, 0, Integer.MAX_VALUE,
                                "随机种子，用于结果可复现"),
                        param("standardize", "标准化特征", MiningParamType.BOOLEAN, false, Boolean.TRUE, null, null,
                                "聚类前是否对特征做 StandardScaler 标准化")))
                .outputs(Collections.singletonList(MiningOutputContract.builder()
                        .dataset(DATASET_RESULT)
                        .label("聚类结果")
                        .defaultTableSuffix("")
                        .columns(Arrays.asList(
                                column("cluster_id", "INTEGER", "样本所属簇编号（从 0 开始）"),
                                column("distance", "DOUBLE", "样本到所属簇中心的距离")))
                        .build()))
                .build();
    }

    private static MiningAlgorithmDescriptor apriori() {
        return MiningAlgorithmDescriptor.builder()
                .code(APRIORI)
                .name("Apriori 关联规则挖掘")
                .category("ASSOCIATION")
                .description(
                        "从事务数据中挖掘频繁项集与关联规则（support/confidence/lift）。支持长表（transactionId + item 列）或宽表（每行一个事务，items 列按分隔符拆分）。")
                .fieldRoles(Arrays.asList(
                        role(ROLE_TRANSACTION_ID, "事务标识列", "标识一次事务/一个购物篮的列", true, false, "ANY"),
                        role(ROLE_ITEM, "项列（长表）", "每行一个事务项的长表模式", false, false, "ANY"),
                        role(ROLE_ITEMS, "项集列（宽表）", "每行一个事务、项以分隔符拼接的宽表模式", false, false, "STRING")))
                .params(Arrays.asList(
                        param("minSupport", "最小支持度", MiningParamType.NUMBER, true, 0.1, 0.001, 1,
                                "项集出现频率下限，取值 (0,1]"),
                        param("minConfidence", "最小置信度", MiningParamType.NUMBER, true, 0.5, 0.001, 1,
                                "规则置信度下限，取值 (0,1]"),
                        param("maxItemsetLength", "最大项集长度", MiningParamType.INTEGER, false, 3, 1, 10,
                                "频繁项集最大项数"),
                        param("itemDelimiter", "项分隔符", MiningParamType.STRING, false, ",", null, null,
                                "宽表模式下 items 列的分隔符")))
                .outputs(Arrays.asList(
                        MiningOutputContract.builder()
                                .dataset(DATASET_RULES)
                                .label("关联规则")
                                .defaultTableSuffix("_rules")
                                .columns(Arrays.asList(
                                        column("antecedent", "STRING", "规则前项，项之间用逗号连接"),
                                        column("consequent", "STRING", "规则后项"),
                                        column("support", "DOUBLE", "规则支持度"),
                                        column("confidence", "DOUBLE", "规则置信度"),
                                        column("lift", "DOUBLE", "规则提升度")))
                                .build(),
                        MiningOutputContract.builder()
                                .dataset(DATASET_ITEMSETS)
                                .label("频繁项集")
                                .defaultTableSuffix("_itemsets")
                                .columns(Arrays.asList(
                                        column("itemset", "STRING", "项集，项之间用逗号连接"),
                                        column("support", "DOUBLE", "项集支持度")))
                                .build()))
                .build();
    }

    private static MiningAlgorithmDescriptor linearRegression() {
        return MiningAlgorithmDescriptor.builder()
                .code(LINEAR_REGRESSION)
                .name("线性回归")
                .category("REGRESSION")
                .description("基于数值/类别特征拟合线性回归模型，输出预测值与回归评估指标（R²/RMSE/MAE）。")
                .fieldRoles(Arrays.asList(
                        role(ROLE_KEY, "主键列", "用于结果表回写与行对齐的唯一键列", true, true, "ANY"),
                        role(ROLE_FEATURES, "特征列", "参与回归的特征列（数值或类别）", true, true, "ANY"),
                        role(ROLE_LABEL, "目标列", "数值型回归目标列", true, false, "NUMERIC")))
                .params(Arrays.asList(
                        param("fitIntercept", "包含截距", MiningParamType.BOOLEAN, false, Boolean.TRUE, null, null,
                                "模型是否包含截距项"),
                        param("ridgeAlpha", "Ridge 正则系数", MiningParamType.NUMBER, false, 0, 0,
                                Double.MAX_VALUE, "大于 0 时使用 Ridge 回归，否则使用普通最小二乘"),
                        param("testRatio", "测试集比例", MiningParamType.NUMBER, false, 0, 0, 0.9,
                                "大于 0 时按比例切分训练/测试集并输出测试集指标"),
                        param("standardize", "标准化数值特征", MiningParamType.BOOLEAN, false, Boolean.FALSE, null,
                                null, "是否对数值特征做标准化")))
                .outputs(Collections.singletonList(MiningOutputContract.builder()
                        .dataset(DATASET_RESULT)
                        .label("回归预测结果")
                        .defaultTableSuffix("")
                        .columns(Collections.singletonList(
                                column("prediction", "DOUBLE", "模型预测值")))
                        .build()))
                .build();
    }

    private static MiningAlgorithmDescriptor decisionTree() {
        return MiningAlgorithmDescriptor.builder()
                .code(DECISION_TREE)
                .name("决策树分类")
                .category("CLASSIFICATION")
                .description("基于 CART 决策树对类别目标进行分类，输出预测类别、概率和评估指标。")
                .fieldRoles(Arrays.asList(
                        role(ROLE_KEY, "主键列", "用于结果表回写与行对齐的唯一键列", true, true, "ANY"),
                        role(ROLE_FEATURES, "特征列", "参与分类的特征列（数值或类别）", true, true, "ANY"),
                        role(ROLE_LABEL, "目标列", "类别型分类目标列", true, false, "ANY")))
                .params(Arrays.asList(
                        param("maxDepth", "最大树深", MiningParamType.INTEGER, false, 5, 1, 100, "决策树最大深度"),
                        param("minSamplesLeaf", "叶子最小样本数", MiningParamType.INTEGER, false, 1, 1, 1000000,
                                "叶子节点最少样本数"),
                        param("criterion", "分裂准则", MiningParamType.ENUM, false, "gini", null, null,
                                "不纯度计算方式", Arrays.asList(
                                        MiningParamOption.builder().value("gini").label("gini").build(),
                                        MiningParamOption.builder().value("entropy").label("entropy").build())),
                        param("testRatio", "测试集比例", MiningParamType.NUMBER, false, 0, 0, 0.9,
                                "大于 0 时按比例切分训练/测试集并输出测试集指标")))
                .outputs(Collections.singletonList(MiningOutputContract.builder()
                        .dataset(DATASET_RESULT)
                        .label("分类预测结果")
                        .defaultTableSuffix("")
                        .columns(Arrays.asList(
                                column("prediction", "STRING", "预测类别"),
                                column("probability", "DOUBLE", "预测类别的最大概率")))
                        .build()))
                .build();
    }

    private static MiningAlgorithmDescriptor isolationForest() {
        return MiningAlgorithmDescriptor.builder()
                .code(ISOLATION_FOREST)
                .name("孤立森林异常检测")
                .category("ANOMALY")
                .description("使用孤立森林识别数值特征上的异常样本，输出异常分数与异常标记。")
                .fieldRoles(Arrays.asList(
                        role(ROLE_KEY, "主键列", "用于结果表回写与行对齐的唯一键列", true, true, "ANY"),
                        role(ROLE_FEATURES, "特征列", "参与异常检测的数值特征列", true, true, "NUMERIC")))
                .params(Arrays.asList(
                        param("contamination", "异常比例", MiningParamType.NUMBER, false, 0.1, 0.001, 0.5,
                                "预期异常样本占比，取值 (0, 0.5]"),
                        param("numTrees", "树数量", MiningParamType.INTEGER, false, 100, 10, 1000,
                                "孤立森林树的数量"),
                        param("sampleSize", "采样数", MiningParamType.INTEGER, false, 256, 16, 1000000,
                                "每棵树使用的样本数"),
                        param("seed", "随机种子", MiningParamType.INTEGER, false, 42, 0, Integer.MAX_VALUE,
                                "随机种子，用于结果可复现"),
                        param("standardize", "标准化特征", MiningParamType.BOOLEAN, false, Boolean.FALSE, null, null,
                                "检测前是否对特征做标准化")))
                .outputs(Collections.singletonList(MiningOutputContract.builder()
                        .dataset(DATASET_RESULT)
                        .label("异常检测结果")
                        .defaultTableSuffix("")
                        .columns(Arrays.asList(
                                column("anomaly_score", "DOUBLE", "异常分数，越大越异常"),
                                column("is_anomaly", "BOOLEAN", "是否为异常样本")))
                        .build()))
                .build();
    }

    private static MiningFieldRole role(String name, String label, String description, boolean required,
                                        boolean multiple, String acceptedType) {
        return MiningFieldRole.builder()
                .name(name)
                .label(label)
                .description(description)
                .required(required)
                .multiple(multiple)
                .acceptedTypes(Collections.singletonList(acceptedType))
                .build();
    }

    private static MiningParamDefinition param(String name, String label, MiningParamType type, boolean required,
                                               Object defaultValue, Number min, Number max, String description) {
        return param(name, label, type, required, defaultValue, min, max, description, null);
    }

    private static MiningParamDefinition param(String name, String label, MiningParamType type, boolean required,
                                               Object defaultValue, Number min, Number max, String description,
                                               List<MiningParamOption> options) {
        return MiningParamDefinition.builder()
                .name(name)
                .label(label)
                .description(description)
                .type(type)
                .required(required)
                .defaultValue(defaultValue)
                .min(min)
                .max(max)
                .options(options)
                .build();
    }

    private static MiningColumnDefinition column(String name, String dataType, String description) {
        return MiningColumnDefinition.builder()
                .name(name)
                .dataType(dataType)
                .description(description)
                .build();
    }
}
