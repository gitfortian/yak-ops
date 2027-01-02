package io.yak.ops.mining.engine.python;

import io.yak.ops.mining.api.error.MiningErrorCode;
import io.yak.ops.mining.api.error.MiningException;

import org.apache.commons.lang3.StringUtils;

import java.io.BufferedReader;
import java.io.File;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

/** Resolves and verifies the configured Python runtime used by the PYTHON mining engine. */
public class PythonEnvironment {

    public static final String EXECUTABLE_PROPERTY = "yak-ops.mining.python.executable";
    public static final String DEFAULT_VENV_PYTHON = "/opt/yak-ops/mining-venv/bin/python";

    private final String executable;

    public PythonEnvironment(String executable) {
        this.executable = executable;
    }

    public static PythonEnvironment resolve() {
        String configured = System.getProperty(EXECUTABLE_PROPERTY);
        if (StringUtils.isBlank(configured)) {
            configured = System.getenv("YAK_OPS_MINING_PYTHON_EXECUTABLE");
        }
        if (StringUtils.isBlank(configured)) {
            File defaultVenv = new File(DEFAULT_VENV_PYTHON);
            if (defaultVenv.isFile()) {
                configured = DEFAULT_VENV_PYTHON;
            }
        }
        if (StringUtils.isBlank(configured)) {
            configured = System.getenv("PYTHON_LAUNCHER");
        }
        if (StringUtils.isBlank(configured)) {
            configured = isWindows() ? "python" : "python3";
        }
        return new PythonEnvironment(configured.trim());
    }

    public String getExecutable() {
        return executable;
    }

    public String describeVersion() {
        List<String> output = new ArrayList<>();
        try {
            ProcessOutcome outcome = runProbe(output,
                    executable, "-c", "import sys; print(sys.version.split()[0])");
            if (outcome.exitCode == 0 && !output.isEmpty()) {
                return output.get(0).trim();
            }
        } catch (Exception exception) {
            return "unknown";
        }
        return "unknown";
    }

    public void checkAvailable() {
        List<String> output = new ArrayList<>();
        ProcessOutcome outcome;
        try {
            outcome = runProbe(output,
                    executable, "-c", "import sklearn, pandas, mlxtend; print('OK')");
        } catch (Exception exception) {
            throw new MiningException(MiningErrorCode.PYTHON_ENV_ERROR,
                    "无法启动 Python 解释器（" + executable + "）：" + safeMessage(exception), exception);
        }
        if (outcome.exitCode != 0) {
            String tail = output.isEmpty() ? "exit=" + outcome.exitCode : String.join("\n", output);
            throw new MiningException(MiningErrorCode.PYTHON_ENV_ERROR,
                    "Python 环境缺少依赖或不可用（" + executable + "）：" + truncate(tail, 800));
        }
    }

    private ProcessOutcome runProbe(List<String> outputLines, String... command) throws Exception {
        ProcessBuilder builder = new ProcessBuilder(command);
        builder.redirectErrorStream(true);
        Process process = builder.start();
        StringBuilder output = new StringBuilder();
        try (
                BufferedReader reader = new BufferedReader(
                        new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                if (output.length() < 4000) {
                    output.append(line).append('\n');
                }
            }
        }
        boolean finished = process.waitFor(30, TimeUnit.SECONDS);
        if (!finished) {
            process.destroyForcibly();
        }
        outputLines.clear();
        for (String line : output.toString().split("\\r?\\n")) {
            if (!line.trim().isEmpty()) {
                outputLines.add(line);
            }
        }
        return new ProcessOutcome(finished ? process.exitValue() : -1, outputLines);
    }

    private static String safeMessage(Throwable throwable) {
        String message = throwable == null ? null : throwable.getMessage();
        return StringUtils.isBlank(message) ? (throwable == null ? "unknown" : throwable.getClass().getSimpleName())
                : message.trim();
    }

    private static String truncate(String value, int maxLength) {
        if (value == null) {
            return "";
        }
        return value.length() <= maxLength ? value : value.substring(value.length() - maxLength);
    }

    private static boolean isWindows() {
        return System.getProperty("os.name", "").toLowerCase().contains("win");
    }

    public static class ProcessOutcome {

        private final int exitCode;
        private final List<String> output;

        public ProcessOutcome(int exitCode, List<String> output) {
            this.exitCode = exitCode;
            this.output = output;
        }

        public int getExitCode() {
            return exitCode;
        }

        public List<String> getOutput() {
            return output;
        }
    }
}
