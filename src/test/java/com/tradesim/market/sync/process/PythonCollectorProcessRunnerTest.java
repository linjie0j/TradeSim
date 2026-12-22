package com.tradesim.market.sync.process;

import static org.junit.jupiter.api.Assertions.*;
import static com.tradesim.market.sync.process.MarketDataProcessException.Reason.*;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.LocalDate;
import java.util.List;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class PythonCollectorProcessRunnerTest {

    @TempDir
    Path temp;

    private MarketDataProcessProperties properties;
    private PythonCollectorProcessRunner runner;
    private Path working;
    private Path output;
    private Path logs;

    @BeforeEach
    void setUp() throws IOException {
        working = Files.createDirectory(temp.resolve("working directory"));
        output = temp.resolve("output directory");
        logs = temp.resolve("log directory");
        properties = new MarketDataProcessProperties();
        properties.setPythonExecutable(System.getenv().getOrDefault("TRADESIM_PYTHON_EXECUTABLE", "python"));
        properties.setWorkingDirectory(working);
        properties.setScriptPath(Path.of("collector fixture.py"));
        properties.setOutputDirectory(output);
        properties.setLogDirectory(logs);
        properties.setProcessTimeout(Duration.ofSeconds(10));
        runner = new PythonCollectorProcessRunner(properties);
    }

    @Test
    void launchesPythonAndCapturesBothStreamsInUtf8() throws IOException {
        script("""
                import sys
                from pathlib import Path
                print('标准输出', flush=True)
                print('错误输出', file=sys.stderr, flush=True)
                print(Path.cwd().name)
                print(*sys.argv[1:], sep='\\n')
                """);
        ProcessExecutionResult result = runner.runStockBasic();
        assertTrue(result.succeeded());
        assertEquals(0, result.exitCode());
        assertFalse(result.duration().isNegative());
        assertTrue(Files.isDirectory(output));
        assertEquals(logs, result.logFile().getParent());
        assertEquals(List.of("标准输出", "错误输出", "working directory", "stock-basic", "--output-dir", output.toString()),
                Files.readAllLines(result.logFile()));
        assertNotEquals(result.logFile(), runner.runStockBasic().logFile());
    }

    @Test
    void suppliesCalendarAndDailyCliArguments() throws IOException {
        script("import sys; print(*sys.argv[1:], sep='\\n')");
        LocalDate start = LocalDate.of(2026, 1, 1);
        LocalDate end = LocalDate.of(2026, 12, 8);
        assertEquals(List.of("trade-calendar", "--start-date", "2026-01-01", "--end-date", "2026-12-08",
                "--output-dir", output.toString()), Files.readAllLines(runner.runTradeCalendar(start, end).logFile()));
        assertEquals(List.of("daily", "--date", "2026-12-08", "--output-dir", output.toString()),
                Files.readAllLines(runner.runDaily(end).logFile()));
    }

    @Test
    void returnsNonzeroExitCodeWithLog() throws IOException {
        script("import sys; print('模拟失败', file=sys.stderr); sys.exit(7)");
        ProcessExecutionResult result = runner.runStockBasic();
        assertFalse(result.succeeded());
        assertEquals(7, result.exitCode());
        assertEquals("模拟失败", Files.readString(result.logFile()).strip());
    }

    @Test
    void rejectsMissingWorkingDirectoryBeforeCreatingFiles() {
        properties.setWorkingDirectory(temp.resolve("absent working directory"));
        assertConfigurationError("工作目录");
    }

    @Test
    void rejectsMissingScriptBeforeCreatingFiles() {
        assertConfigurationError("采集脚本");
    }

    @Test
    void missingInterpreterReturnsStartFailureWithLogPath() throws IOException {
        script("raise AssertionError('should not start')");
        properties.setPythonExecutable(temp.resolve("missing python.exe").toString());
        MarketDataProcessException error = assertThrows(MarketDataProcessException.class, runner::runStockBasic);
        assertEquals(START_FAILED, error.getReason());
        assertTrue(Files.exists(error.getLogFile()));
        assertInstanceOf(IOException.class, error.getCause());
    }

    @Test
    void timesOutAndTerminatesThePythonProcess() throws IOException {
        script("import os, time; print(os.getpid()); time.sleep(60)");
        properties.setProcessTimeout(Duration.ofSeconds(3));
        MarketDataProcessException error = assertThrows(MarketDataProcessException.class, runner::runStockBasic);
        assertEquals(TIMEOUT, error.getReason());
        assertStopped(error.getLogFile());
    }

    @Test
    void interruptionStopsPythonAndRestoresInterruptFlag() throws Exception {
        script("import os, time; print(os.getpid()); time.sleep(60)");
        FutureTask<MarketDataProcessException> task = new FutureTask<>(() -> {
            MarketDataProcessException error = assertThrows(MarketDataProcessException.class, runner::runStockBasic);
            assertTrue(Thread.currentThread().isInterrupted());
            return error;
        });
        Thread thread = new Thread(task);
        thread.start();
        try {
            Path log = waitForPidLog();
            thread.interrupt();
            MarketDataProcessException error = task.get(8, TimeUnit.SECONDS);
            assertEquals(INTERRUPTED, error.getReason());
            assertEquals(log, error.getLogFile());
            assertStopped(log);
        } finally {
            thread.interrupt();
            thread.join(8_000);
        }
    }

    private void script(String source) throws IOException {
        Files.writeString(working.resolve(properties.getScriptPath()), source);
    }

    @Test
    void shutdownStopsActiveCollectorAndRejectsNewWork() throws Exception {
        script("import os, time; print(os.getpid()); time.sleep(60)");
        FutureTask<ProcessExecutionResult> task = new FutureTask<>(runner::runStockBasic);
        Thread thread = new Thread(task);
        thread.start();
        try {
            Path log = waitForPidLog();
            runner.shutdown();
            task.get(8, TimeUnit.SECONDS);
            assertStopped(log);
            var error = assertThrows(MarketDataProcessException.class, runner::runStockBasic);
            assertEquals(INVALID_CONFIGURATION, error.getReason());
        } finally {
            runner.shutdown();
            thread.interrupt();
            thread.join(8_000);
        }
    }

    private void assertConfigurationError(String expectedMessage) {
        MarketDataProcessException error = assertThrows(MarketDataProcessException.class, runner::runStockBasic);
        assertEquals(INVALID_CONFIGURATION, error.getReason());
        assertTrue(error.getMessage().contains(expectedMessage));
        assertNull(error.getLogFile());
        assertFalse(Files.exists(output));
        assertFalse(Files.exists(logs));
    }

    private static void assertStopped(Path log) throws IOException {
        long pid = Long.parseLong(Files.readString(log).strip());
        assertFalse(ProcessHandle.of(pid).map(ProcessHandle::isAlive).orElse(false), "Python PID still alive: " + pid);
    }

    private Path waitForPidLog() throws Exception {
        Pattern pid = Pattern.compile("[0-9]+\\s+");
        long started = System.nanoTime();
        while (System.nanoTime() - started < Duration.ofSeconds(5).toNanos()) {
            if (Files.isDirectory(logs)) {
                try (var files = Files.list(logs)) {
                    Path log = files.findFirst().orElse(null);
                    if (log != null && pid.matcher(Files.readString(log)).matches()) {
                        return log;
                    }
                }
            }
            Thread.sleep(25);
        }
        throw new AssertionError("Python did not write its PID to the process log");
    }
}
