package com.tradesim.market.service;

import com.tradesim.market.mapper.SecurityMapper;
import com.tradesim.market.sync.process.MarketDataProcessProperties;
import com.tradesim.market.sync.process.PythonCollectorProcessRunner;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.LocalDate;
import java.util.List;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;

import static com.tradesim.market.service.ImportUnitResult.FailureStage.*;
import static com.tradesim.market.service.MarketDataSyncTransactionTest.assertStats;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class MarketDataSyncCollectionTest {

    private static final LocalDate DATE = LocalDate.of(2026, 12, 8);
    private static final String STOCK = "stock_basic.jsonl";
    private static final String ROW = """
            {"code":"sh.600000","code_name":"浦发银行","ipoDate":"1999-11-10","outDate":null,"type":"1","status":"1"}
            """;
    private static final String SCRIPT_HEADER = """
            import sys, time
            from pathlib import Path
            output = Path(sys.argv[sys.argv.index('--output-dir') + 1])
            stock = output / 'stock_basic.jsonl'
            """;

    @TempDir Path temp;
    private MarketDataProcessProperties properties;
    private MarketDataImportService importer;
    private MarketDataSyncService service;

    @BeforeEach
    void setup() {
        properties = new MarketDataProcessProperties();
        properties.setPythonExecutable(System.getenv().getOrDefault("TRADESIM_PYTHON_EXECUTABLE", "python"));
        properties.setWorkingDirectory(temp);
        properties.setScriptPath(Path.of("collector.py"));
        properties.setOutputDirectory(temp.resolve("output with spaces"));
        properties.setLogDirectory(temp.resolve("logs"));
        properties.setProcessTimeout(Duration.ofSeconds(10));
        importer = mock(MarketDataImportService.class);
        service = new MarketDataSyncService(new PythonCollectorProcessRunner(properties), properties, importer,
                mock(SecurityMapper.class));
    }

    @Test
    void startFailureAndTimeoutHaveNoDatabaseWrites() throws IOException {
        script("print('started', flush=True)\ntime.sleep(60)");
        String executable = properties.getPythonExecutable();
        properties.setPythonExecutable(temp.resolve("missing executable.exe").toString());
        var start = service.syncStockBasic();
        assertStats(start, false, 0, 0, 0, 0, COLLECTION);
        assertTrue(start.errorSummary().contains("无法启动"));
        assertTrue(Files.isRegularFile(start.processLogFile()));
        assertNull(start.pythonExitCode());

        properties.setPythonExecutable(executable);
        properties.setProcessTimeout(Duration.ofSeconds(3));
        var timeout = service.syncStockBasic();
        assertStats(timeout, false, 0, 0, 0, 0, COLLECTION);
        assertTrue(timeout.errorSummary().contains("进程已终止"));
        assertEquals("started", Files.readString(timeout.processLogFile()).strip());
        assertNull(timeout.pythonExitCode());
        verifyNoInteractions(importer);
    }

    @Test
    void nonzeroExitAndMissingFileNeverReuseHistoricalOutput() throws IOException {
        Files.createDirectories(properties.getOutputDirectory());
        Path old = Files.writeString(properties.getOutputDirectory().resolve(STOCK), ROW);
        script("stock.write_text('new, but failed', encoding='utf-8')\nsys.exit(7)");
        var failed = service.syncStockBasic();
        assertStats(failed, false, 0, 0, 0, 0, COLLECTION);
        assertEquals(7, failed.pythonExitCode());
        script("pass");
        var missing = service.syncStockBasic();
        assertStats(missing, false, 0, 0, 0, 0, FILE);
        assertEquals(0, missing.pythonExitCode());
        assertEquals(ROW, Files.readString(old));
        assertEquals(2, outputDirectories().size());
        verifyNoInteractions(importer);
    }

    @Test
    void currentOutputIsIsolatedAndMalformedJsonDoesNotDiscardGoodRows() throws IOException {
        Files.createDirectories(properties.getOutputDirectory());
        Files.writeString(properties.getOutputDirectory().resolve(STOCK), "OLD");
        script("stock.write_bytes(('INVALID\\n' + " + repr(ROW) + ").encode('utf-8'))");
        assertStats(service.syncStockBasic(), true, 2, 1, 1, 0, null);
        assertStats(service.syncStockBasic(), true, 2, 1, 1, 0, null);
        verify(importer, times(2)).importStockBasic(argThat(rows ->
                rows.size() == 1 && rows.get(0).source().name().equals("浦发银行")));
        List<Path> outputs = outputDirectories();
        assertEquals(2, outputs.size());
        for (Path directory : outputs) {
            assertEquals("INVALID\n" + ROW, Files.readString(directory.resolve(STOCK)));
        }
    }

    @Test
    void unreadableAndEmptyFilesNeverCommit() throws IOException {
        script("stock.mkdir()");
        assertStats(service.syncStockBasic(), false, 0, 0, 0, 0, FILE);
        script("stock.write_bytes(bytes([255]))");
        assertStats(service.syncStockBasic(), false, 0, 0, 0, 0, FILE);
        script("stock.write_text(" + repr(ROW.repeat(500)) + ", encoding='utf-8')\n"
                + "with stock.open('ab') as handle:\n    handle.write(bytes([255]))");
        var partial = service.syncStockBasic();
        assertStats(partial, false, partial.sourceRecordCount(), 0, 0, 0, FILE);
        assertTrue(partial.sourceRecordCount() > 0 && partial.sourceRecordCount() <= 500,
                "parser must reach valid rows before the I/O error");
        script("""
                stock.touch()
                date = '2026-12-08'
                (output / f'trade_calendar_{date}_{date}.jsonl').touch()
                (output / 'daily').mkdir()
                (output / 'daily' / f'daily_bar_{date}.jsonl').touch()
                """);
        assertStats(service.syncStockBasic(), false, 0, 0, 0, 0, FILE);
        assertStats(service.syncTradeCalendar(DATE, DATE), false, 0, 0, 0, 0, FILE);
        assertStats(service.syncDaily(DATE), false, 0, 0, 0, 0, FILE);
        verifyNoInteractions(importer);
    }

    @Test
    void interruptionIsPreservedAndBatchDoesNotStartNextDate() throws Exception {
        script("print('started', flush=True)\ntime.sleep(60)");
        FutureTask<MarketDataSyncService.DailySyncResult> task = new FutureTask<>(() -> {
            var result = service.syncDailyDates(List.of(DATE, DATE.plusDays(1)));
            assertTrue(Thread.currentThread().isInterrupted());
            return result;
        });
        Thread thread = new Thread(task);
        thread.start();
        try {
            long deadline = System.nanoTime() + Duration.ofSeconds(8).toNanos();
            while (!collectorStarted() && System.nanoTime() < deadline) {
                Thread.sleep(25);
            }
            assertTrue(collectorStarted());
            thread.interrupt();
            var batch = task.get(8, TimeUnit.SECONDS);
            assertEquals(1, batch.units().size());
            assertStats(batch.units().get(0), false, 0, 0, 0, 0, INTERRUPTED);
            assertEquals(1, outputDirectories().size());
            verifyNoInteractions(importer);
        } finally {
            thread.interrupt();
            thread.join(8_000);
        }
    }

    private List<Path> outputDirectories() throws IOException {
        try (var paths = Files.list(properties.getOutputDirectory())) {
            return paths.filter(Files::isDirectory).toList();
        }
    }

    private boolean collectorStarted() throws IOException {
        Path logs = properties.getLogDirectory();
        if (!Files.isDirectory(logs)) {
            return false;
        }
        try (var paths = Files.list(logs)) {
            var log = paths.findFirst();
            return log.isPresent() && Files.readString(log.get()).strip().equals("started");
        }
    }

    private void script(String body) throws IOException {
        Files.writeString(temp.resolve(properties.getScriptPath()), SCRIPT_HEADER + body + "\n");
    }

    private static String repr(String text) {
        return "'" + text.replace("\\", "\\\\").replace("'", "\\'").replace("\n", "\\n") + "'";
    }
}
