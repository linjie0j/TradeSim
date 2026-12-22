package com.tradesim.market.sync.process;

import static com.tradesim.market.sync.process.MarketDataProcessException.Reason.*;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import jakarta.annotation.PreDestroy;
import org.springframework.stereotype.Component;

@Component
public class PythonCollectorProcessRunner {

    private static final long TERMINATION_GRACE_NANOS = Duration.ofSeconds(2).toNanos();

    private final MarketDataProcessProperties properties;
    private final Set<Process> activeProcesses = new HashSet<>();
    private boolean shuttingDown;

    public PythonCollectorProcessRunner(MarketDataProcessProperties properties) {
        this.properties = properties;
    }

    public ProcessExecutionResult runStockBasic() {
        return runStockBasic(properties.getOutputDirectory());
    }

    public ProcessExecutionResult runStockBasic(Path outputDirectory) {
        return runTask("stock-basic", List.of(), outputDirectory);
    }

    public ProcessExecutionResult runTradeCalendar(LocalDate startDate, LocalDate endDate) {
        return runTradeCalendar(startDate, endDate, properties.getOutputDirectory());
    }

    public ProcessExecutionResult runTradeCalendar(LocalDate startDate, LocalDate endDate, Path outputDirectory) {
        Objects.requireNonNull(startDate, "开始日期不能为空");
        Objects.requireNonNull(endDate, "结束日期不能为空");
        if (startDate.isAfter(endDate)) {
            throw new IllegalArgumentException("交易日历开始日期不能晚于结束日期");
        }
        return runTask("trade-calendar", List.of("--start-date", startDate.toString(), "--end-date", endDate.toString()),
                outputDirectory);
    }

    public ProcessExecutionResult runDaily(LocalDate date) {
        return runDaily(date, properties.getOutputDirectory());
    }

    public ProcessExecutionResult runDaily(LocalDate date, Path outputDirectory) {
        Objects.requireNonNull(date, "日线日期不能为空");
        return runTask("daily", List.of("--date", date.toString()), outputDirectory);
    }

    ProcessExecutionResult runHelp() {
        return execute("help", List.of("--help"), null);
    }

    private ProcessExecutionResult runTask(String task, List<String> taskArguments, Path outputDirectory) {
        Path output = outputDirectory.toAbsolutePath().normalize();
        List<String> arguments = new ArrayList<>();
        arguments.add(task);
        arguments.addAll(taskArguments);
        arguments.add("--output-dir");
        arguments.add(output.toString());
        return execute(task, arguments, output);
    }

    private ProcessExecutionResult execute(String task, List<String> arguments, Path output) {
        Path working = properties.getWorkingDirectory().toAbsolutePath().normalize();
        Path script = working.resolve(properties.getScriptPath()).normalize();
        if (!Files.isDirectory(working)) {
            throw configurationError("Python 采集器工作目录不存在或不是目录：" + working);
        }
        if (!Files.isRegularFile(script)) {
            throw configurationError("Python 采集脚本不存在或不是文件：" + script);
        }
        String executable = properties.getPythonExecutable();
        if (executable == null || executable.isBlank()) {
            throw configurationError("Python 解释器配置不能为空");
        }
        // Resolve configured paths in the JVM working directory. Bare names use PATH.
        if (executable.contains("/") || executable.contains("\\")) {
            executable = Path.of(executable).toAbsolutePath().normalize().toString();
        }
        Duration timeout = properties.getProcessTimeout();
        if (timeout == null || timeout.isZero() || timeout.isNegative()) {
            throw configurationError("Python 采集进程超时必须大于零");
        }
        long timeoutNanos;
        try {
            timeoutNanos = timeout.toNanos();
        } catch (ArithmeticException exception) {
            throw configurationError("Python 采集进程超时时间超出支持范围：" + timeout);
        }

        Path logFile;
        try {
            if (output != null) {
                Files.createDirectories(output);
            }
            Path logs = properties.getLogDirectory().toAbsolutePath().normalize();
            Files.createDirectories(logs);
            logFile = Files.createTempFile(logs, "market-data-" + task + "-", ".log");
        } catch (IOException | SecurityException exception) {
            throw new MarketDataProcessException(PREPARATION_FAILED, "无法创建采集输出或日志文件", null, exception);
        }

        List<String> command = new ArrayList<>(List.of(executable, script.toString()));
        command.addAll(arguments);
        ProcessBuilder builder = new ProcessBuilder(command)
                .directory(working.toFile())
                .redirectErrorStream(true)
                .redirectOutput(logFile.toFile());
        builder.environment().put("PYTHONIOENCODING", "utf-8");
        builder.environment().put("PYTHONUNBUFFERED", "1");

        long started = System.nanoTime();
        Process process;
        try {
            synchronized (activeProcesses) {
                if (shuttingDown) {
                    throw configurationError("采集器正在关闭");
                }
                process = builder.start();
                activeProcesses.add(process);
            }
        } catch (IOException | SecurityException exception) {
            throw new MarketDataProcessException(START_FAILED,
                    "无法启动 Python 采集进程。解释器：" + executable + "，日志：" + logFile, logFile, exception);
        }

        try {
            return awaitProcess(process, timeout, timeoutNanos, started, logFile);
        } finally {
            synchronized (activeProcesses) {
                activeProcesses.remove(process);
            }
        }
    }

    @PreDestroy
    public void shutdown() {
        List<Process> processes;
        synchronized (activeProcesses) {
            shuttingDown = true;
            processes = List.copyOf(activeProcesses);
        }
        processes.forEach(PythonCollectorProcessRunner::terminate);
    }

    private ProcessExecutionResult awaitProcess(Process process, Duration timeout,
                                                long timeoutNanos, long started, Path logFile) {
        try {
            if (process.waitFor(timeoutNanos, TimeUnit.NANOSECONDS)) {
                return new ProcessExecutionResult(process.exitValue(), logFile, Duration.ofNanos(System.nanoTime() - started));
            }
        } catch (InterruptedException exception) {
            boolean stopped;
            try {
                stopped = terminate(process);
            } finally {
                Thread.currentThread().interrupt();
            }
            throw new MarketDataProcessException(INTERRUPTED,
                    "等待 Python 采集进程时线程被中断。" + terminationMessage(stopped) + "日志：" + logFile,
                    logFile, exception);
        }
        boolean stopped = terminate(process);
        throw new MarketDataProcessException(TIMEOUT,
                "Python 采集进程超过 " + timeout + "。" + terminationMessage(stopped) + "日志：" + logFile,
                logFile, null);
    }

    private static MarketDataProcessException configurationError(String message) {
        return new MarketDataProcessException(INVALID_CONFIGURATION, message, null, null);
    }

    private static String terminationMessage(boolean stopped) {
        return stopped ? "进程已终止。" : "在清理期限内未确认进程终止。";
    }

    private static boolean terminate(Process process) {
        // A Windows virtual environment launcher can have its own Python child.
        List<ProcessHandle> processes = new ArrayList<>(process.descendants().toList());
        processes.add(process.toHandle());
        processes.stream().filter(ProcessHandle::isAlive).forEach(ProcessHandle::destroy);
        if (awaitTermination(processes)) {
            return true;
        }
        processes.stream().filter(ProcessHandle::isAlive).forEach(ProcessHandle::destroyForcibly);
        return awaitTermination(processes);
    }

    private static boolean awaitTermination(List<ProcessHandle> processes) {
        long started = System.nanoTime();
        boolean interrupted = false;
        try {
            while (processes.stream().anyMatch(ProcessHandle::isAlive)) {
                if (System.nanoTime() - started >= TERMINATION_GRACE_NANOS) {
                    return false;
                }
                try {
                    Thread.sleep(20);
                } catch (InterruptedException exception) {
                    interrupted = true;
                }
            }
            return true;
        } finally {
            if (interrupted) {
                Thread.currentThread().interrupt();
            }
        }
    }
}
