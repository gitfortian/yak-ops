package io.yak.ops.mining.engine.python;

import io.yak.ops.mining.api.spi.MiningExecutionContext;

import org.apache.commons.lang3.StringUtils;

import java.io.BufferedReader;
import java.io.File;
import java.io.InputStreamReader;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Runs the controlled Python runner with timeout, cancellation and memory monitoring. */
public class PythonProcessRunner {

    private static final Pattern PROGRESS_PATTERN = Pattern.compile(
            "\"stage\"\\s*:\\s*\"([^\"]+)\".*?\"percent\"\\s*:\\s*(\\d+)");
    private static final int TAIL_LIMIT = 8000;

    public ProcessOutcome run(List<String> command, File workingDirectory, int timeoutSeconds,
                              int memoryBudgetMb, MiningExecutionContext context) throws Exception {
        ProcessBuilder builder = new ProcessBuilder(command);
        builder.directory(workingDirectory);
        builder.redirectErrorStream(true);
        builder.environment().put("PYTHONUNBUFFERED", "1");
        builder.environment().put("PYTHONIOENCODING", "utf-8");
        Process process = builder.start();
        int processId = resolveProcessId(process);
        if (processId > 0) {
            context.registerProcessId(processId);
        }
        final StringBuilder tail = new StringBuilder();
        Thread reader = new Thread(new Runnable() {

            @Override
            public void run() {
                try (
                        BufferedReader in = new BufferedReader(
                                new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
                    String line;
                    while ((line = in.readLine()) != null) {
                        context.log("[python] " + line);
                        appendTail(tail, line);
                        parseProgress(line, context);
                    }
                } catch (Exception ignored) {
                    // process stream closed after kill
                }
            }
        }, "mining-python-output-" + context.hashCode());
        reader.setDaemon(true);
        reader.start();

        long startedAt = System.currentTimeMillis();
        long timeoutMillis = Math.max(1, timeoutSeconds) * 1000L;
        long memoryLimitBytes = Math.max(1, memoryBudgetMb) * 1024L * 1024L;
        long peakMemoryBytes = 0L;
        boolean canceled = false;
        boolean timedOut = false;
        boolean memoryExceeded = false;
        while (!process.waitFor(200, TimeUnit.MILLISECONDS)) {
            if (context.isCanceled()) {
                canceled = true;
                kill(process);
                break;
            }
            long elapsed = System.currentTimeMillis() - startedAt;
            if (elapsed > timeoutMillis) {
                timedOut = true;
                kill(process);
                break;
            }
            long rss = readRssBytes(processId);
            if (rss > peakMemoryBytes) {
                peakMemoryBytes = rss;
            }
            if (peakMemoryBytes > memoryLimitBytes) {
                memoryExceeded = true;
                kill(process);
                break;
            }
        }
        if (canceled || timedOut || memoryExceeded) {
            process.waitFor(5, TimeUnit.SECONDS);
        }
        reader.join(2000L);
        int exitCode = process.isAlive() ? -1 : process.exitValue();
        long durationMs = System.currentTimeMillis() - startedAt;
        return new ProcessOutcome(exitCode, canceled, timedOut, memoryExceeded, peakMemoryBytes / (1024L * 1024L),
                durationMs, tail.toString());
    }

    private static void appendTail(StringBuilder tail, String line) {
        if (tail.length() > TAIL_LIMIT) {
            tail.delete(0, tail.length() - TAIL_LIMIT);
        }
        tail.append(line).append('\n');
    }

    private static void parseProgress(String line, MiningExecutionContext context) {
        if (line == null || !line.contains("[MINING_PROGRESS]")) {
            return;
        }
        Matcher matcher = PROGRESS_PATTERN.matcher(line);
        if (matcher.find()) {
            try {
                context.reportProgress(matcher.group(1), Integer.parseInt(matcher.group(2)));
            } catch (NumberFormatException ignored) {
                // ignore malformed progress line
            }
        }
    }

    public static void kill(Process process) {
        if (process == null) {
            return;
        }
        try {
            process.destroy();
            if (!process.waitFor(2, TimeUnit.SECONDS)) {
                process.destroyForcibly();
            }
        } catch (Exception exception) {
            process.destroyForcibly();
        }
    }

    private static long readRssBytes(int processId) {
        if (processId <= 0) {
            return 0L;
        }
        File status = new File("/proc/" + processId + "/status");
        if (!status.isFile()) {
            return 0L;
        }
        try (
                BufferedReader reader = new BufferedReader(
                        new InputStreamReader(new java.io.FileInputStream(status), StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                if (line.startsWith("VmRSS:")) {
                    String digits = line.replaceAll("[^0-9]", "");
                    if (StringUtils.isNotBlank(digits)) {
                        return Long.parseLong(digits) * 1024L;
                    }
                }
            }
        } catch (Exception ignored) {
            return 0L;
        }
        return 0L;
    }

    private static int resolveProcessId(Process process) {
        if (process == null) {
            return 0;
        }
        try {
            Method pidMethod = process.getClass().getMethod("pid");
            Object value = pidMethod.invoke(process);
            if (value instanceof Number) {
                return ((Number) value).intValue();
            }
        } catch (Exception ignored) {
            // Java 8 fallback below
        }
        try {
            Field field = process.getClass().getDeclaredField("pid");
            field.setAccessible(true);
            return field.getInt(process);
        } catch (Exception ignored) {
            return 0;
        }
    }

    public static class ProcessOutcome {

        private final int exitCode;
        private final boolean canceled;
        private final boolean timedOut;
        private final boolean memoryExceeded;
        private final long peakMemoryMb;
        private final long durationMs;
        private final String outputTail;

        public ProcessOutcome(int exitCode, boolean canceled, boolean timedOut, boolean memoryExceeded,
                              long peakMemoryMb, long durationMs, String outputTail) {
            this.exitCode = exitCode;
            this.canceled = canceled;
            this.timedOut = timedOut;
            this.memoryExceeded = memoryExceeded;
            this.peakMemoryMb = peakMemoryMb;
            this.durationMs = durationMs;
            this.outputTail = outputTail;
        }

        public int getExitCode() {
            return exitCode;
        }

        public boolean isCanceled() {
            return canceled;
        }

        public boolean isTimedOut() {
            return timedOut;
        }

        public boolean isMemoryExceeded() {
            return memoryExceeded;
        }

        public long getPeakMemoryMb() {
            return peakMemoryMb;
        }

        public long getDurationMs() {
            return durationMs;
        }

        public String getOutputTail() {
            return outputTail;
        }
    }
}
