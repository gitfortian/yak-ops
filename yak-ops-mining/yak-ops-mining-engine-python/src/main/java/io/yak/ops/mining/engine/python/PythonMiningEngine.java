package io.yak.ops.mining.engine.python;

import io.yak.ops.mining.api.descriptor.MiningAlgorithmCatalog;
import io.yak.ops.mining.api.error.MiningErrorCode;
import io.yak.ops.mining.api.error.MiningException;
import io.yak.ops.mining.api.model.MiningOutputTable;
import io.yak.ops.mining.api.model.MiningPlan;
import io.yak.ops.mining.api.model.MiningResult;
import io.yak.ops.mining.api.spi.EngineCapabilities;
import io.yak.ops.mining.api.spi.MiningEngine;
import io.yak.ops.mining.api.spi.MiningExecutionContext;
import io.yak.ops.mining.api.support.MiningPlanValidator;

import org.apache.commons.lang3.StringUtils;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.sql.Connection;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.google.auto.service.AutoService;

/** Preinstalled PYTHON mining engine: Java handles datasource I/O, Python computes on temp files. */
@AutoService(MiningEngine.class)
public class PythonMiningEngine implements MiningEngine {

    public static final String ENGINE_TYPE = "PYTHON";
    public static final String ENGINE_VERSION = "1.0.0";
    private static final int DEFAULT_MAX_ROWS = 100000;
    private static final long DEFAULT_MAX_INPUT_BYTES = 268435456L;
    private static final int DEFAULT_MEMORY_BUDGET_MB = 512;
    private static final int DEFAULT_TIMEOUT_SECONDS = 600;
    private static final List<String> SCRIPT_FILES = Arrays.asList(
            "runner.py",
            "mining_common.py",
            "algorithm_dispatch.py",
            "algorithm_kmeans.py",
            "algorithm_apriori.py",
            "algorithm_linear_regression.py",
            "algorithm_decision_tree.py",
            "algorithm_isolation_forest.py");

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final MiningDataAccess dataAccess = new MiningDataAccess();

    @Override
    public String type() {
        return ENGINE_TYPE;
    }

    @Override
    public String version() {
        return ENGINE_VERSION;
    }

    @Override
    public boolean supports(String algorithmCode) {
        return MiningAlgorithmCatalog.contains(algorithmCode);
    }

    @Override
    public EngineCapabilities capabilities() {
        return EngineCapabilities.builder()
                .engineType(ENGINE_TYPE)
                .version(ENGINE_VERSION)
                .supportedAlgorithms(MiningAlgorithmCatalog.codes())
                .maxRows(DEFAULT_MAX_ROWS)
                .maxInputBytes(DEFAULT_MAX_INPUT_BYTES)
                .memoryBudgetMb(DEFAULT_MEMORY_BUDGET_MB)
                .timeoutSeconds(DEFAULT_TIMEOUT_SECONDS)
                .constraints(Arrays.asList(
                        "单机单进程内存计算",
                        "不直连数据库：数据由 Worker 导出为 JSONL 临时文件",
                        "超过 maxRows / 内存预算 / 超时后明确失败，不自动降级或静默采样"))
                .build();
    }

    @Override
    public void validate(MiningPlan plan) {
        MiningPlanValidator.requireValid(plan);
        if (plan != null && !supports(plan.getAlgorithmCode())) {
            throw new IllegalArgumentException("不支持的算法：" + plan.getAlgorithmCode());
        }
    }

    @Override
    public MiningResult execute(MiningPlan plan, MiningExecutionContext context) throws Exception {
        if (plan == null) {
            throw new MiningException(MiningErrorCode.INVALID_PLAN, "执行计划不能为空");
        }
        MiningPlanValidator.requireValid(plan);
        if (!supports(plan.getAlgorithmCode())) {
            throw new MiningException(MiningErrorCode.INVALID_PLAN, "不支持的算法：" + plan.getAlgorithmCode());
        }
        PythonEnvironment environment = PythonEnvironment.resolve();
        context.log("[mining] engine=" + ENGINE_TYPE + " version=" + ENGINE_VERSION
                + " executable=" + environment.getExecutable());
        environment.checkAvailable();
        context.checkCanceled();
        String executionNo = StringUtils.defaultIfBlank(plan.getExecutionNo(), "analysis");
        File workDir = new File(context.getWorkingDirectory(), "mining-" + safeName(executionNo));
        deleteRecursively(workDir);
        if (!workDir.mkdirs()) {
            throw new MiningException(MiningErrorCode.INTERNAL_ERROR, "无法创建任务工作目录：" + workDir);
        }
        try {
            File scriptsDir = new File(workDir, "scripts");
            if (!scriptsDir.mkdirs()) {
                throw new MiningException(MiningErrorCode.INTERNAL_ERROR, "无法创建 Python 脚本目录");
            }
            extractScripts(scriptsDir);
            long exportedRows;
            try {
                try (Connection inputConnection = context.openConnection(plan.getInput().getDatasourceId())) {
                    MiningDataAccess.ExportSummary export =
                            dataAccess.exportInput(plan, inputConnection, workDir, context);
                    exportedRows = export.getRowCount();
                }
            } catch (MiningException exception) {
                throw exception;
            } catch (Exception exception) {
                throw new MiningException(MiningErrorCode.INPUT_EXPORT_FAILED,
                        "打开输入数据源连接失败：" + safeMessage(exception), exception);
            }
            File planFile = new File(workDir, "plan.json");
            writePlanFile(plan, workDir, planFile);
            int timeoutSeconds = plan.getLimits() == null || plan.getLimits().getTimeoutSeconds() == null
                    ? DEFAULT_TIMEOUT_SECONDS
                    : plan.getLimits().getTimeoutSeconds();
            int memoryBudgetMb = plan.getLimits() == null || plan.getLimits().getMemoryBudgetMb() == null
                    ? DEFAULT_MEMORY_BUDGET_MB
                    : plan.getLimits().getMemoryBudgetMb();
            List<String> command = new ArrayList<>();
            command.add(environment.getExecutable());
            command.add("-u");
            command.add(new File(scriptsDir, "runner.py").getAbsolutePath());
            command.add("--plan");
            command.add(planFile.getAbsolutePath());
            context.reportProgress("execute", 20);
            PythonProcessRunner.ProcessOutcome outcome;
            try {
                outcome = new PythonProcessRunner().run(command, workDir, timeoutSeconds, memoryBudgetMb, context);
            } catch (Exception exception) {
                if (context.isCanceled()) {
                    throw new MiningException(MiningErrorCode.CANCELED, "任务已取消");
                }
                throw new MiningException(MiningErrorCode.PYTHON_ENV_ERROR,
                        "启动 Python runner 失败：" + safeMessage(exception), exception);
            }
            if (outcome.isCanceled() || context.isCanceled()) {
                throw new MiningException(MiningErrorCode.CANCELED, "任务已取消");
            }
            if (outcome.isTimedOut()) {
                throw new MiningException(MiningErrorCode.TIMEOUT,
                        "任务执行超过超时时间 " + timeoutSeconds + " 秒");
            }
            if (outcome.isMemoryExceeded()) {
                throw new MiningException(MiningErrorCode.RESOURCE_MEMORY,
                        "Python 进程内存超过预算 " + memoryBudgetMb + "MB（峰值约 " + outcome.getPeakMemoryMb() + "MB）");
            }
            PythonResult result = readResult(workDir, outcome);
            validateResultStatus(result, outcome);
            List<MiningOutputTable> outputTables;
            try {
                try (Connection outputConnection = context.openConnection(plan.getOutput().getDatasourceId())) {
                    outputTables = dataAccess.writeOutputs(plan, result, outputConnection, workDir, context);
                }
            } catch (MiningException exception) {
                throw exception;
            } catch (Exception exception) {
                throw new MiningException(MiningErrorCode.OUTPUT_WRITE_FAILED,
                        "打开输出数据源连接失败：" + safeMessage(exception), exception);
            }
            long outputRows = 0L;
            for (MiningOutputTable table : outputTables) {
                if (table.getRowCount() != null) {
                    outputRows += table.getRowCount();
                }
            }
            Map<String, Object> summary = new LinkedHashMap<>();
            if (result.getSummary() != null) {
                summary.putAll(result.getSummary());
            }
            summary.put("engineType", ENGINE_TYPE);
            summary.put("engineVersion", ENGINE_VERSION);
            summary.put("pythonVersion", environment.describeVersion());
            context.reportProgress("done", 100);
            return MiningResult.builder()
                    .summary(summary)
                    .outputs(outputTables)
                    .samplePreview(result.getSamplePreview())
                    .inputRows(result.getInputRows() == null ? exportedRows : result.getInputRows())
                    .outputRows(outputRows)
                    .featureCount(result.getFeatureCount())
                    .peakMemoryMb(outcome.getPeakMemoryMb())
                    .build();
        } finally {
            deleteRecursively(workDir);
        }
    }

    private PythonResult readResult(File workDir, PythonProcessRunner.ProcessOutcome outcome) {
        File resultFile = new File(workDir, "result.json");
        if (resultFile.isFile()) {
            try {
                return objectMapper.readValue(resultFile, PythonResult.class);
            } catch (Exception exception) {
                throw new MiningException(MiningErrorCode.ALGORITHM_FAILED,
                        "解析 Python 执行结果失败：" + safeMessage(exception), exception);
            }
        }
        throw missingResultException(outcome);
    }

    private MiningException missingResultException(PythonProcessRunner.ProcessOutcome outcome) {
        int exitCode = outcome.getExitCode();
        if (exitCode == 137 || exitCode == -9 || exitCode == 9) {
            return new MiningException(MiningErrorCode.RESOURCE_MEMORY,
                    "Python 进程被终止（exit=" + exitCode + "），可能内存超限：" + truncate(outcome.getOutputTail(), 500));
        }
        return new MiningException(MiningErrorCode.ALGORITHM_FAILED,
                "Python 进程未生成结果（exit=" + exitCode + "）：" + truncate(outcome.getOutputTail(), 800));
    }

    private void validateResultStatus(PythonResult result, PythonProcessRunner.ProcessOutcome outcome) {
        if (result == null) {
            throw missingResultException(outcome);
        }
        boolean success = "SUCCESS".equalsIgnoreCase(StringUtils.defaultString(result.getStatus()));
        if (success && StringUtils.isBlank(result.getErrorCode()) && outcome.getExitCode() == 0) {
            return;
        }
        MiningErrorCode code = parseErrorCode(result.getErrorCode());
        String message = StringUtils.defaultIfBlank(result.getErrorMessage(),
                "Python 执行失败（exit=" + outcome.getExitCode() + "）：" + truncate(outcome.getOutputTail(), 800));
        if (code == null) {
            if (outcome.getExitCode() == 137 || outcome.getExitCode() == -9 || outcome.getExitCode() == 9) {
                code = MiningErrorCode.RESOURCE_MEMORY;
            } else {
                code = MiningErrorCode.ALGORITHM_FAILED;
            }
        }
        throw new MiningException(code, message);
    }

    private MiningErrorCode parseErrorCode(String value) {
        if (StringUtils.isBlank(value)) {
            return null;
        }
        try {
            return MiningErrorCode.valueOf(value.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException exception) {
            return MiningErrorCode.ALGORITHM_FAILED;
        }
    }

    private void writePlanFile(MiningPlan plan, File workDir, File planFile) throws Exception {
        ObjectNode node = objectMapper.valueToTree(plan);
        node.put("inputFile", "input.jsonl");
        node.put("schemaFile", "schema.json");
        objectMapper.writeValue(planFile, node);
    }

    private void extractScripts(File scriptsDir) throws Exception {
        ClassLoader classLoader = PythonMiningEngine.class.getClassLoader();
        for (String name : SCRIPT_FILES) {
            InputStream input = classLoader.getResourceAsStream("mining-python/" + name);
            if (input == null) {
                throw new MiningException(MiningErrorCode.INTERNAL_ERROR, "缺少内置 Python 脚本资源：" + name);
            }
            try (
                    InputStream in = input;
                    OutputStream out = new FileOutputStream(new File(scriptsDir, name))) {
                byte[] buffer = new byte[4096];
                int length;
                while ((length = in.read(buffer)) > 0) {
                    out.write(buffer, 0, length);
                }
            }
        }
    }

    private static void deleteRecursively(File file) {
        if (file == null || !file.exists()) {
            return;
        }
        File[] children = file.listFiles();
        if (children != null) {
            for (File child : children) {
                deleteRecursively(child);
            }
        }
        try {
            Files.deleteIfExists(file.toPath());
        } catch (Exception ignored) {
            // best effort cleanup
        }
    }

    private static String safeName(String value) {
        return value.replaceAll("[^A-Za-z0-9._-]", "_");
    }

    private static String truncate(String value, int maxLength) {
        if (value == null) {
            return "";
        }
        return value.length() <= maxLength ? value : value.substring(value.length() - maxLength);
    }

    private static String safeMessage(Throwable throwable) {
        String message = throwable == null ? null : throwable.getMessage();
        if (StringUtils.isBlank(message)) {
            return throwable == null ? "unknown error" : throwable.getClass().getSimpleName();
        }
        return message.trim();
    }
}
