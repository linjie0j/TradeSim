package com.tradesim.market.service;

import com.tradesim.market.mapper.SecurityMapper;
import com.tradesim.market.sync.jsonl.DailyBarRecord;
import com.tradesim.market.sync.jsonl.JsonlRecordParser;
import com.tradesim.market.sync.jsonl.RecordValidationResult;
import com.tradesim.market.sync.jsonl.SecurityCodeClassifier;
import com.tradesim.market.sync.jsonl.SecurityCodeClassifier.ClassifiedSecurity;
import com.tradesim.market.sync.jsonl.SecurityCodeClassifier.IdentifiedDailyBar;
import com.tradesim.market.sync.jsonl.SecurityCodeClassifier.StoredSecurity;
import com.tradesim.market.sync.jsonl.TradeCalendarValidator;
import com.tradesim.market.sync.jsonl.TradeCalendarValidator.MarketCalendarDay;
import com.tradesim.market.sync.process.MarketDataProcessException;
import com.tradesim.market.sync.process.MarketDataProcessProperties;
import com.tradesim.market.sync.process.ProcessExecutionResult;
import com.tradesim.market.sync.process.PythonCollectorProcessRunner;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.IOException;
import java.io.InterruptedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.Function;

import static com.tradesim.market.service.ImportUnitResult.FailureStage;
import static com.tradesim.market.service.ImportUnitResult.TaskType;
import static com.tradesim.market.sync.jsonl.ValidationStatus.VALID;
import static org.springframework.transaction.annotation.Propagation.NOT_SUPPORTED;

@Service
@Transactional(propagation = NOT_SUPPORTED)
public class MarketDataSyncService {

    private final PythonCollectorProcessRunner collector;
    private final Path outputRoot;
    private final MarketDataImportService importer;
    private final SecurityMapper securities;
    private final SecurityCodeClassifier classifier = new SecurityCodeClassifier();
    private final JsonlRecordParser parser = new JsonlRecordParser();

    public MarketDataSyncService(PythonCollectorProcessRunner collector, MarketDataProcessProperties properties,
                                 MarketDataImportService importer, SecurityMapper securities) {
        this.collector = collector;
        this.outputRoot = properties.getOutputDirectory().toAbsolutePath().normalize();
        this.importer = importer;
        this.securities = securities;
    }

    public ImportUnitResult syncStockBasic() {
        return execute(TaskType.STOCK_BASIC, null, null, "stock_basic.jsonl",
                collector::runStockBasic, this::readStockBasic, importer::importStockBasic);
    }

    public ImportUnitResult syncTradeCalendar(LocalDate start, LocalDate end) {
        var validator = new TradeCalendarValidator(TradeCalendarValidator.MARKET_CODE, start, end);
        String filename = "trade_calendar_" + start + "_" + end + ".jsonl";
        return execute(TaskType.TRADE_CALENDAR, start, end, filename,
                output -> collector.runTradeCalendar(start, end, output),
                (path, batch) -> readCalendar(path, batch, validator, start, end),
                importer::importTradeCalendar);
    }

    public ImportUnitResult syncDaily(LocalDate date) {
        Objects.requireNonNull(date, "日线日期不能为空");
        return runDay(date);
    }

    public DailySyncResult syncDailyDates(List<LocalDate> dates) {
        List<ImportUnitResult> units = new ArrayList<>();
        for (var date : List.copyOf(dates)) {
            var unit = runDay(date);
            units.add(unit);
            if (unit.failureStage() == FailureStage.INTERRUPTED || unit.failureStage() == FailureStage.DATABASE_UNAVAILABLE) {
                break;
            }
        }
        return new DailySyncResult(units);
    }

    public record DailySyncResult(List<ImportUnitResult> units) {
        public DailySyncResult {
            units = List.copyOf(units);
        }

        public long importedCount() {
            return units.stream().mapToLong(ImportUnitResult::importedCount).sum();
        }

        public long sourceRecordCount() {
            return units.stream().mapToLong(ImportUnitResult::sourceRecordCount).sum();
        }

        public long rejectedCount() {
            return units.stream().mapToLong(ImportUnitResult::rejectedCount).sum();
        }

        public long filteredCount() {
            return units.stream().mapToLong(ImportUnitResult::filteredCount).sum();
        }
    }

    private ImportUnitResult runDay(LocalDate date) {
        return execute(TaskType.DAILY, date, date, "daily/daily_bar_" + date + ".jsonl",
                output -> collector.runDaily(date, output),
                (path, batch) -> readDaily(path, batch, date), importer::importDaily);
    }

    private void readStockBasic(Path path, Batch<ClassifiedSecurity> batch) throws IOException {
        var index = classifier.indexStockBasic(path, batch::accept);
        // Keep identical repetitions. Remove otherwise valid rows whose shared identity is ambiguous.
        int before = batch.valid.size();
        batch.valid.removeIf(stock -> index.get(stock.key()).status() != VALID);
        batch.rejected += before - batch.valid.size();
    }

    private void readCalendar(Path path, Batch<MarketCalendarDay> batch, TradeCalendarValidator validator,
                              LocalDate start, LocalDate end) throws IOException {
        parser.readTradeCalendar(path, line -> batch.accept(validator.validate(line)));
        if (batch.source == 0) {
            return;
        }
        var coverage = new HashMap<LocalDate, Boolean>();
        var conflicts = new HashSet<LocalDate>();
        for (var day : batch.valid) {
            Boolean previous = coverage.putIfAbsent(day.calendarDate(), day.tradingDay());
            if (previous != null && previous != day.tradingDay()) {
                conflicts.add(day.calendarDate());
            }
        }
        int before = batch.valid.size();
        batch.valid.removeIf(day -> conflicts.contains(day.calendarDate()));
        batch.rejected += before - batch.valid.size();
        long actual = coverage.size() - conflicts.size();
        long expected = ChronoUnit.DAYS.between(start, end) + 1;
        if (actual != expected) {
            throw new IncompleteCalendar("交易日历自然日覆盖不完整，有效日期 " + actual + "/" + expected);
        }
    }

    private void readDaily(Path path, Batch<IdentifiedDailyBar> batch, LocalDate date) throws IOException {
        List<JsonlRecordParser.Line<DailyBarRecord>> candidates = new ArrayList<>();
        parser.readDailyBars(path, line -> {
            batch.source++;
            if (line.rejected() || !date.equals(line.record().date())) {
                batch.rejected++;
            } else {
                candidates.add(line);
            }
        });
        for (var line : candidates) {
            checkInterrupted();
            batch.classify(classifier.classifyDailyWithSecurity(line, key -> {
                var stock = securities.findByExchangeAndCode(key.exchange().name(), key.code());
                return stock == null ? null : new StoredSecurity(stock.getId(), stock.getBoard(), stock.getSecurityType());
            }));
        }
    }

    private <T> ImportUnitResult execute(TaskType task, LocalDate start, LocalDate end, String filename,
                                         Function<Path, ProcessExecutionResult> collect, FileReader<T> reader,
                                         Consumer<List<T>> persist) {
        var batch = new Batch<T>();
        Integer exitCode = null;
        Path log = null;
        FailureStage stage = FailureStage.FILE;
        try {
            checkInterrupted();
            Files.createDirectories(outputRoot);
            Path output = Files.createTempDirectory(outputRoot, task.name().toLowerCase(java.util.Locale.ROOT) + "-");
            stage = FailureStage.COLLECTION;
            var result = collect.apply(output);
            exitCode = result.exitCode();
            log = result.logFile();
            if (exitCode != 0) {
                return batch.result(task, start, end, stage, "Python 退出码 " + exitCode, exitCode, log);
            }
            stage = FailureStage.FILE;
            checkInterrupted();
            Path path = output.resolve(filename);
            if (!Files.isRegularFile(path)) {
                throw new IOException("本次采集未生成可读取的文件：" + path);
            }
            reader.read(path, batch);
            if (batch.source == 0) {
                throw new IOException("本次采集文件没有源记录：" + path);
            }
            checkInterrupted();
            stage = FailureStage.DATABASE;
            persist.accept(batch.valid);
            return batch.result(task, start, end, null, null, exitCode, log);
        } catch (MarketDataProcessException error) {
            FailureStage reason = error.getReason() == MarketDataProcessException.Reason.INTERRUPTED
                    ? FailureStage.INTERRUPTED : FailureStage.COLLECTION;
            return batch.result(task, start, end, reason, summary(error), exitCode, error.getLogFile());
        } catch (InterruptedIOException error) {
            Thread.currentThread().interrupt();
            return batch.result(task, start, end, FailureStage.INTERRUPTED, summary(error), exitCode, log);
        } catch (IncompleteCalendar error) {
            return batch.result(task, start, end, FailureStage.VALIDATION, summary(error), exitCode, log);
        } catch (org.springframework.dao.DataAccessException error) {
            return batch.result(task, start, end, databaseStage(error), summary(error), exitCode, log);
        } catch (IOException | RuntimeException error) {
            FailureStage reason = stage == FailureStage.DATABASE ? databaseStage(error) : stage;
            return batch.result(task, start, end, reason, summary(error), exitCode, log);
        }
    }

    private static FailureStage databaseStage(Exception error) {
        for (Throwable cause = error; cause != null; cause = cause.getCause()) {
            if (cause instanceof DataAccessResourceFailureException
                    || (cause instanceof SQLException sql && sql.getSQLState() != null
                    && sql.getSQLState().startsWith("08"))) {
                return FailureStage.DATABASE_UNAVAILABLE;
            }
        }
        return FailureStage.DATABASE;
    }

    private static void checkInterrupted() throws InterruptedIOException {
        if (Thread.currentThread().isInterrupted()) {
            throw new InterruptedIOException("市场数据同步线程被中断");
        }
    }

    private static String summary(Exception error) {
        String message = error.getClass().getSimpleName() + " " + error.getMessage();
        return message.substring(0, Math.min(message.length(), 400));
    }

    @FunctionalInterface
    private interface FileReader<T> {
        void read(Path path, Batch<T> batch) throws IOException;
    }

    private static class IncompleteCalendar extends RuntimeException {
        IncompleteCalendar(String message) {
            super(message);
        }
    }

    private static class Batch<T> {
        private final List<T> valid = new ArrayList<>();
        private long source;
        private long rejected;
        private long filtered;

        void accept(RecordValidationResult<T> result) {
            source++;
            classify(result);
        }

        void classify(RecordValidationResult<T> result) {
            switch (result.status()) {
                case VALID -> valid.add(result.record());
                case REJECTED -> rejected++;
                case FILTERED -> filtered++;
            }
        }

        ImportUnitResult result(TaskType task, LocalDate start, LocalDate end, FailureStage stage,
                                String error, Integer exitCode, Path log) {
            boolean committed = stage == null;
            return new ImportUnitResult(task, start, end, committed, source, committed ? valid.size() : 0,
                    rejected, filtered, stage, error, exitCode, log);
        }
    }
}
