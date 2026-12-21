package com.tradesim.market.service;

import com.tradesim.market.sync.process.MarketDataProcessProperties;
import com.tradesim.market.sync.process.ProcessExecutionResult;
import com.tradesim.market.sync.process.PythonCollectorProcessRunner;
import com.tradesim.testing.IsolatedDatabaseTest;
import org.apache.ibatis.executor.Executor;
import org.apache.ibatis.mapping.MappedStatement;
import org.apache.ibatis.plugin.Interceptor;
import org.apache.ibatis.plugin.Intercepts;
import org.apache.ibatis.plugin.Invocation;
import org.apache.ibatis.plugin.Signature;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.zaxxer.hikari.HikariDataSource;
import javax.sql.DataSource;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

import com.tradesim.market.sync.jsonl.JsonlRecordParser;
import com.tradesim.market.sync.jsonl.SecurityCodeClassifier;

import static com.tradesim.market.service.ImportUnitResult.FailureStage.*;
import static com.tradesim.market.sync.jsonl.ValidationStatus.VALID;
import static org.junit.jupiter.api.Assertions.*;

@IsolatedDatabaseTest
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE,
        properties = "tradesim.market-data.output-directory=${java.io.tmpdir}/TradeSimBatch4/transaction-fixtures")
class MarketDataSyncTransactionTest {

    private static final LocalDate A = LocalDate.of(2087, 4, 7);
    private static final LocalDate B = A.plusDays(1);
    private static final LocalDate C = B.plusDays(1);
    private static final String ONE = "605991";
    private static final String TWO = "605992";
    private static final LocalDate SNAPSHOT_START = LocalDate.of(2026, 1, 1);
    private static final LocalDate SNAPSHOT_END = LocalDate.of(2026, 12, 8);
    private static final String STOCK = "stock_basic.jsonl";
    private static final Set<String> SUSPENDED = Set.of("sh.603213", "sh.603778", "sh.688496", "sz.002717");

    @Autowired MarketDataSyncService sync;
    @Autowired FixtureCollector collector;
    @Autowired FaultProbe fault;
    @Autowired DataSource dataSource;
    @Autowired JdbcTemplate jdbc;
    @Autowired TransactionTemplate transactions;

    private final Set<StockKey> stockKeys = new HashSet<>();
    private final Set<LocalDate> dates = new HashSet<>();
    @TempDir Path temp;

    @BeforeEach
    void verifyDatabase() {
        assertFalse(TransactionSynchronizationManager.isActualTransactionActive());
        assertEquals("trade_sim_test", jdbc.queryForObject("SELECT DATABASE()", String.class));
        assertEquals(1, jdbc.queryForObject("SELECT @@foreign_key_checks", Integer.class));
        assertEquals(0, count(jdbc, "SELECT COUNT(*) FROM security WHERE id=0"));
        assertEquals(0, count(jdbc, """
                SELECT COUNT(*) FROM information_schema.KEY_COLUMN_USAGE
                WHERE (TABLE_SCHEMA = DATABASE() AND REFERENCED_TABLE_SCHEMA <> DATABASE())
                   OR (TABLE_SCHEMA <> DATABASE() AND REFERENCED_TABLE_SCHEMA = DATABASE())
                """));
    }

    @AfterEach
    void cleanOnlyOwnedKeys() throws IOException {
        fault.clear();
        try {
            cleanDatabase();
        } finally {
            collector.reset();
        }
    }

    private void cleanDatabase() {
        if (stockKeys.isEmpty() && dates.isEmpty()) {
            return;
        }
        transactions.executeWithoutResult(status -> {
            Map<StockKey, Long> ownedIds = new HashMap<>();
            for (var key : stockKeys) {
                Long id = findId(jdbc, key);
                if (id != null) {
                    ownedIds.put(key, id);
                }
            }
            int deletedBars = 0;
            for (long id : ownedIds.values()) {
                var barDates = jdbc.query("SELECT trade_date FROM security_daily_bar WHERE security_id = ?",
                        (row, index) -> row.getObject(1, LocalDate.class), id);
                for (var date : barDates) {
                    deletedBars += jdbc.update("DELETE FROM security_daily_bar WHERE security_id=? AND trade_date=?", id, date);
                }
            }
            ownedIds.values().forEach(id -> jdbc.update("DELETE FROM security WHERE id=?", id));
            int deletedDays = 0;
            for (var date : dates) {
                deletedDays += jdbc.update(
                        "DELETE FROM market_trade_calendar WHERE market_code='CN_A' AND calendar_date=?", date);
            }
            System.out.printf("BATCH4 cleanup keyed rows: stocks=%d daily=%d calendar=%d%n",
                    ownedIds.size(), deletedBars, deletedDays);
        });
        independently(reader -> {
            stockKeys.forEach(key -> assertNull(findId(reader, key)));
            dates.forEach(date -> assertEquals(0, calendarCount(reader, date)));
            return null;
        });
    }

    @Test
    void commitsMixedRecordsAndCountsLogicalDuplicatesWithStableIdentity() throws IOException {
        reserve(Set.of(sse(ONE)), List.of(A, B));
        give(STOCK, stock(ONE, "测试退市", "0") + stock(ONE, "测试退市", "0")
                + stock("689009", "存托凭证", "1") + "INVALID\n");
        assertStats(sync.syncStockBasic(), true, 4, 2, 1, 1, null);
        give(calendarFile(A, B), calendar(A, 1) + "INVALID\n" + calendar(B, 0));
        assertStats(sync.syncTradeCalendar(A, B), true, 3, 2, 1, 0, null);
        give(dailyFile(A), bar(A, "sh." + ONE, "10.1234", "\"1\"").repeat(2)
                + bar(A, "sh.689009", "10.1234", "null") + "INVALID\n"
                + bar(A, "sh." + TWO, "10.1234", "null") + bar(B, "sh." + ONE, "10.1234", "\"0\""));
        assertStats(sync.syncDaily(A), true, 6, 2, 3, 1, null);
        long id = independently(reader -> {
            long actual = findId(reader, sse(ONE));
            assertEquals("DELISTED", reader.queryForObject("SELECT listing_status FROM security WHERE id=?", String.class, actual));
            assertEquals(LocalDate.parse("2025-01-02"), reader.queryForObject(
                    "SELECT delist_date FROM security WHERE id=?", LocalDate.class, actual));
            assertEquals(1, calendarCount(reader, A));
            assertEquals(0, reader.queryForObject("SELECT is_trading_day FROM market_trade_calendar WHERE calendar_date=?",
                    Integer.class, B));
            assertBar(reader, actual, A, "10.1234", 1);
            assertEquals("3",reader.queryForObject("SELECT adjustment_flag FROM security_daily_bar WHERE security_id=? AND trade_date=?",String.class,actual,A));
            assertSt(reader, actual, "ST", A);
            return actual;
        });

        assertStats(sync.syncStockBasic(), true, 4, 2, 1, 1, null);
        assertStats(sync.syncDaily(A), true, 6, 2, 3, 1, null);
        independently(reader -> {
            assertEquals(id, findId(reader, sse(ONE)));
            assertEquals(1, count(reader, "SELECT COUNT(*) FROM security_daily_bar WHERE security_id=?", id));
            assertSt(reader, id, "ST", A);
            return null;
        });

        give(dailyFile(B), bar(B, "sh." + ONE, "11.1000", "null"));
        assertStats(sync.syncDaily(B), true, 1, 1, 0, 0, null);
        give(dailyFile(A), bar(A, "sh." + ONE, "10.1234", "\"0\""));
        assertStats(sync.syncDaily(A), true, 1, 1, 0, 0, null);
        give(dailyFile(B), bar(B, "sh." + ONE, "11.1000", "\"1\""));
        assertTrue(sync.syncDaily(B).committed());
        give(dailyFile(A), bar(A, "sh." + ONE, "10.1234", "\"0\""));
        assertTrue(sync.syncDaily(A).committed());
        independently(reader -> {
            assertBar(reader, id, A, "10.1234", 0);
            assertBar(reader, id, B, "11.1000", 1);
            assertSt(reader, id, "ST", B);
            return null;
        });
        give(dailyFile(C), bar(C, "sh." + ONE, "11.2500", "null"));
        assertTrue(sync.syncDaily(C).committed());
        independently(reader -> {
            assertBar(reader, id, C, "11.2500", null);
            assertSt(reader, id, "ST", B);
            return null;
        });
    }

    @Test
    void rejectsConflictedIdentityAndMissingCalendarCoverage() throws IOException {
        reserve(Set.of(sse(ONE)), List.of(A, B));
        give(STOCK, stock(ONE, "原证券", "1") + stock(ONE, "冲突名称", "1"));
        assertStats(sync.syncStockBasic(), true, 2, 0, 2, 0, null);
        give(dailyFile(A), bar(A, "sh." + ONE, "10.0000", "null"));
        assertStats(sync.syncDaily(A), true, 1, 0, 1, 0, null);
        give(calendarFile(A, B), calendar(A, 1));
        assertStats(sync.syncTradeCalendar(A, B), false, 1, 0, 0, 0, VALIDATION);
        give(calendarFile(A, B), calendar(A, 1) + calendar(A, 0) + calendar(B, 1));
        assertStats(sync.syncTradeCalendar(A, B), false, 3, 0, 2, 0, VALIDATION);
        assertNull(independently(reader -> findId(reader, sse(ONE))));
        assertEquals(0, independently(reader -> calendarCount(reader, A)).intValue());
    }

    @Test
    void stockAndCalendarRollBackAfterRealSuccessfulWrites() throws IOException {
        reserve(Set.of(sse(ONE), sse(TWO)), List.of(A, B));
        give(STOCK, stock(ONE, "原名称", "1"));
        assertTrue(sync.syncStockBasic().committed());
        long id = findId(jdbc, sse(ONE));
        give(STOCK, stock(ONE, "已修正", "1") + stock(TWO, "新证券", "1")
                + "INVALID\n" + stock("689009", "存托凭证", "1"));
        fault.arm("SecurityMapper.upsert", 2, connection -> {
            assertEquals("已修正", name(connection, ONE));
            assertEquals("新证券", name(connection, TWO));
        });
        assertStats(sync.syncStockBasic(), false, 4, 0, 1, 1, DATABASE);
        fault.assertTriggered();
        independently(reader -> {
            assertEquals(id, findId(reader, sse(ONE)));
            assertEquals("原名称", reader.queryForObject("SELECT name FROM security WHERE id=?", String.class, id));
            assertNull(findId(reader, sse(TWO)));
            return null;
        });

        give(calendarFile(A, B), calendar(A, 1) + calendar(B, 0));
        fault.arm("MarketTradeCalendarMapper.upsert", 2, connection -> {
            try (var sql = connection.prepareStatement(
                    "SELECT COUNT(*) FROM market_trade_calendar WHERE market_code='CN_A' AND calendar_date IN (?,?)")) {
                sql.setObject(1, A);
                sql.setObject(2, B);
                try (var rs = sql.executeQuery()) {
                    assertTrue(rs.next());
                    assertEquals(2, rs.getInt(1));
                }
            }
        });
        assertStats(sync.syncTradeCalendar(A, B), false, 2, 0, 0, 0, DATABASE);
        fault.assertTriggered();
        independently(reader -> {
            assertEquals(0, calendarCount(reader, A));
            assertEquals(0, calendarCount(reader, B));
            return null;
        });
    }

    @Test
    void failedDayRestoresExistingBarAndStAndLaterDayCommits() throws IOException {
        reserve(Set.of(sse(ONE), sse(TWO)), List.of());
        give(STOCK, stock(ONE, "证券一", "1") + stock(TWO, "证券二", "1"));
        assertTrue(sync.syncStockBasic().committed());
        long id1 = findId(jdbc, sse(ONE));
        long id2 = findId(jdbc, sse(TWO));

        give(dailyFile(B), bar(B, "sh." + ONE, "12.0000", "null"));
        assertTrue(sync.syncDaily(B).committed());
        give(dailyFile(A), bar(A, "sh." + ONE, "10.0000", "\"0\""));
        give(dailyFile(B), bar(B, "sh." + ONE, "13.0000", "\"1\"")
                + bar(B, "sh." + TWO, "14.0000", "\"1\"") + "INVALID\n"
                + bar(B, "sh.689009", "14.0000", "null"));
        give(dailyFile(C), bar(C, "sh." + TWO, "15.0000", "\"0\""));
        fault.arm("SecurityMapper.updateStStatus", 3, connection -> {
            assertBar(connection, id1, B, "13.0000", 1);
            assertBar(connection, id2, B, "14.0000", 1);
            assertSt(connection, id1, "ST", B);
            assertSt(connection, id2, "ST", B);
        });

        var batch = sync.syncDailyDates(List.of(A, B, C));
        assertStats(batch.units().get(0), true, 1, 1, 0, 0, null);
        assertStats(batch.units().get(1), false, 4, 0, 1, 1, DATABASE);
        assertStats(batch.units().get(2), true, 1, 1, 0, 0, null);
        assertEquals(6, batch.sourceRecordCount());
        assertEquals(2, batch.importedCount());
        assertEquals(1, batch.rejectedCount());
        assertEquals(1, batch.filteredCount());
        fault.assertTriggered();
        independently(reader -> {
            assertBar(reader, id1, A, "10.0000", 0);
            assertBar(reader, id1, B, "12.0000", null);
            assertEquals(0, count(reader, "SELECT COUNT(*) FROM security_daily_bar WHERE security_id=? AND trade_date=?", id2, B));
            assertBar(reader, id2, C, "15.0000", 0);
            assertSt(reader, id1, "NORMAL", A);
            assertSt(reader, id2, "NORMAL", C);
            return null;
        });
        System.out.println("BATCH4 cross-day: A committed, B rolled back after both bar and ST writes, C committed; imported=2");
    }

    @Test
    void stStatementFailureRollsBackAlreadyWrittenBar() throws IOException {
        reserve(Set.of(sse(ONE)), List.of());
        give(STOCK, stock(ONE, "证券一", "1"));
        assertTrue(sync.syncStockBasic().committed());
        long id = findId(jdbc, sse(ONE));
        give(dailyFile(A), bar(A, "sh." + ONE, "10.0000", "\"1\""));
        fault.failStStatement(id, connection -> {
            assertBar(connection, id, A, "10.0000", 1);
            assertSt(connection, id, "UNKNOWN", null);
        });
        assertStats(sync.syncDaily(A), false, 1, 0, 0, 0, DATABASE);
        fault.assertTriggered();
        independently(reader -> {
            assertEquals(0, count(reader, "SELECT COUNT(*) FROM security_daily_bar WHERE security_id=?", id));
            assertSt(reader, id, "UNKNOWN", null);
            return null;
        });
    }

    @Test
    void countsZeroIfTransactionFailsDuringCommitPhase() throws IOException {
        reserve(Set.of(sse(ONE)), List.of());
        give(STOCK, stock(ONE, "提交阶段", "1"));
        fault.beforeCommit(() -> {
            assertNotNull(findId(jdbc, sse(ONE)), "transaction sees the successful upsert");
            throw new IllegalStateException("commit phase failure");
        });
        assertStats(sync.syncStockBasic(), false, 1, 0, 0, 0, DATABASE);
        assertNull(independently(reader -> findId(reader, sse(ONE))));
    }

    @Test
    @EnabledIfSystemProperty(named = "tradesim.market-data.snapshot", matches = ".+")
    void commitsRealSnapshotTwiceThroughProductionServices() throws IOException {
        Path source = Path.of(System.getProperty("tradesim.market-data.snapshot"));
        var classifier = new SecurityCodeClassifier();
        Set<StockKey> expectedKeys = new HashSet<>();
        var index = classifier.indexStockBasic(source.resolve(STOCK), result -> { });
        index.values().stream().filter(result -> result.status() == VALID).forEach(result -> {
            var key = result.record().key();
            expectedKeys.add(new StockKey(key.exchange().name(), key.code()));
        });
        reserve(expectedKeys, SNAPSHOT_START.datesUntil(SNAPSHOT_END.plusDays(1)).toList());
        String calendar = calendarFile(SNAPSHOT_START, SNAPSHOT_END);
        String daily = dailyFile(SNAPSHOT_END);
        collector.files = Map.of(STOCK, source.resolve(STOCK), calendar, source.resolve(calendar), daily, source.resolve(daily));

        var first = runSnapshot();
        var firstState = independently(reader -> readSnapshotState(reader, expectedKeys));
        assertSnapshotValues(source.resolve(daily), expectedKeys, firstState);

        assertEquals(first.stream().map(ImportUnitResult::importedCount).toList(),
                runSnapshot().stream().map(ImportUnitResult::importedCount).toList());
        var secondState = independently(reader -> readSnapshotState(reader, expectedKeys));
        assertEquals(firstState, secondState, "natural identities, foreign keys and business values");
        assertEquals(6, collector.outputs.stream().distinct().count());
        System.out.printf("BATCH4 snapshot twice: stock=%d calendar=%d daily=%d, each pass imported=11133 filtered=3502 rejected=0%n",
                secondState.stocks().size(), secondState.calendar().size(), secondState.bars().size());
    }

    private List<ImportUnitResult> runSnapshot() {
        var stock = sync.syncStockBasic();
        assertStats(stock, true, 9079, 5567, 0, 3512, null);
        var dates = sync.syncTradeCalendar(SNAPSHOT_START, SNAPSHOT_END);
        assertStats(dates, true, 342, 342, 0, 0, null);
        var bars = sync.syncDaily(SNAPSHOT_END);
        assertStats(bars, true, 5225, 5224, 0, 1, null);
        return List.of(stock, dates, bars);
    }

    private record State(List<Map<String, Object>> stocks, List<Map<String, Object>> calendar,
                         List<Map<String, Object>> bars) { }

    private State readSnapshotState(JdbcTemplate reader, Set<StockKey> keys) {
        var stocks = reader.queryForList("""
                SELECT id, exchange, code, board, name, listing_status, list_date, delist_date,
                       current_st_status, st_status_date, security_type, data_source
                FROM security ORDER BY id
                """).stream().filter(row -> keys.contains(new StockKey((String) row.get("exchange"), (String) row.get("code")))).toList();
        var dates = reader.queryForList("""
                SELECT market_code, calendar_date, is_trading_day, data_source FROM market_trade_calendar
                WHERE market_code='CN_A' AND calendar_date BETWEEN ? AND ? ORDER BY calendar_date
                """, SNAPSHOT_START, SNAPSHOT_END);
        var bars = reader.queryForList("""
                SELECT b.security_id, b.trade_date, b.open_price, b.high_price, b.low_price, b.close_price,
                       b.pre_close_price, b.volume, b.amount, b.change_percent, b.trade_status, b.is_st, b.data_source
                FROM security_daily_bar b ORDER BY b.security_id, b.trade_date
                """);
        var ids = stocks.stream().map(row -> row.get("id")).collect(Collectors.toSet());
        assertEquals(0, count(reader, """
                SELECT COUNT(*) FROM security_daily_bar b LEFT JOIN security s ON b.security_id=s.id WHERE s.id IS NULL
                """));
        return new State(stocks, dates, bars.stream().filter(row -> ids.contains(row.get("security_id"))).toList());
    }

    private static void assertSnapshotValues(Path daily, Set<StockKey> keys, State state) throws IOException {
        assertEquals(5567, state.stocks().size());
        assertEquals(342, state.calendar().size());
        assertEquals(5224, state.bars().size());
        assertEquals(keys, state.stocks().stream().map(row -> new StockKey((String) row.get("exchange"),
                (String) row.get("code"))).collect(Collectors.toSet()));
        assertEquals(225, state.calendar().stream().filter(row -> ((Number) row.get("is_trading_day")).intValue() == 1).count());
        assertEquals(Map.of("SSE MAIN", 1846L, "SSE STAR", 622L, "SZSE MAIN", 1644L, "SZSE CHINEXT", 1455L),
                state.stocks().stream().collect(Collectors.groupingBy(row -> row.get("exchange") + " " + row.get("board"), Collectors.counting())));
        assertEquals(Map.of("LISTED", 5222L, "DELISTED", 345L),
                state.stocks().stream().collect(Collectors.groupingBy(row -> row.get("listing_status"), Collectors.counting())));
        assertEquals(Map.of("NORMAL", 5032L, "ST", 192L, "UNKNOWN", 343L),
                state.stocks().stream().collect(Collectors.groupingBy(row -> row.get("current_st_status"), Collectors.counting())));
        var byCode = state.stocks().stream().collect(Collectors.toMap(row ->
                ("SSE".equals(row.get("exchange")) ? "sh." : "sz.") + row.get("code"), Function.identity()));
        var byId = state.bars().stream().collect(Collectors.toMap(row -> row.get("security_id"), Function.identity()));
        assertNotEquals(byCode.get("sz.300114").get("id"), byCode.get("sz.302132").get("id"));
        Set<String> suspended = new HashSet<>();
        new JsonlRecordParser().readDailyBars(daily, line -> {
            assertFalse(line.rejected());
            var src = line.record();
            if ("sh.689009".equals(src.code())) {
                assertFalse(byCode.containsKey(src.code()));
                return;
            }
            var stock = byCode.get(src.code());
            var row = byId.get(stock.get("id"));
            assertNotNull(row, src.code());
            assertEquals(src.date(), ((java.sql.Date) row.get("trade_date")).toLocalDate());
            assertDecimal(src.open(), row.get("open_price"), 4);
            assertDecimal(src.high(), row.get("high_price"), 4);
            assertDecimal(src.low(), row.get("low_price"), 4);
            assertDecimal(src.close(), row.get("close_price"), 4);
            assertDecimal(src.preclose(), row.get("pre_close_price"), 4);
            assertDecimal(src.pctChg(), row.get("change_percent"), 6);
            int tradeStatus = Integer.parseInt(src.tradestatus());
            assertEquals(tradeStatus, ((Number) row.get("trade_status")).intValue());
            if (tradeStatus == 0) {
                suspended.add(src.code());
                assertNull(src.volume());
                assertNull(src.amount());
                assertEquals(0L, row.get("volume"));
                assertDecimal(BigDecimal.ZERO, row.get("amount"), 4);
            } else {
                assertEquals(src.volume().longValueExact(), row.get("volume"));
                assertDecimal(src.amount(), row.get("amount"), 4);
            }
            assertEquals(src.isST() ? 1 : 0, ((Number) row.get("is_st")).intValue());
            assertEquals(src.isST() ? "ST" : "NORMAL", stock.get("current_st_status"));
            assertEquals(SNAPSHOT_END, ((java.sql.Date) stock.get("st_status_date")).toLocalDate());
        });
        assertEquals(SUSPENDED, suspended);
        assertTrue(state.stocks().stream().filter(row -> "UNKNOWN".equals(row.get("current_st_status")))
                .allMatch(row -> row.get("st_status_date") == null && !byId.containsKey(row.get("id"))));
        System.out.printf("BATCH4 snapshot ST=%s, null/null suspended=%s%n",
                Map.of("NORMAL", 5032, "ST", 192, "UNKNOWN", 343), suspended);
    }

    private static void assertDecimal(BigDecimal expected, Object actual, int scale) {
        assertEquals(expected == null ? null : expected.setScale(scale), actual);
    }

    private void reserve(Set<StockKey> proposed, List<LocalDate> days) {
        // Preflight all requested keys before marking any key as owned by this test.
        var existing = jdbc.query("SELECT exchange, code FROM security",
                (row, index) -> new StockKey(row.getString(1), row.getString(2)));
        assertTrue(existing.stream().noneMatch(proposed::contains), "security natural-key collision");
        days.forEach(date -> assertEquals(0, calendarCount(jdbc, date), "calendar key collision " + date));
        stockKeys.addAll(proposed);
        dates.addAll(days);
    }

    private void give(String filename, String content) throws IOException {
        Path file = Files.createTempFile(temp, "input-", ".jsonl");
        Files.writeString(file, content);
        var files = new HashMap<>(collector.files);
        files.put(filename, file);
        collector.files = files;
    }

    private <T> T independently(Function<JdbcTemplate, T> action) {
        assertFalse(TransactionSynchronizationManager.isActualTransactionActive());
        var hikari = assertInstanceOf(HikariDataSource.class, dataSource);
        assertEquals(com.tradesim.testing.TestDatabaseGuard.expectedTestJdbcUrl(), hikari.getJdbcUrl());
        try (Connection connection = DriverManager.getConnection(hikari.getJdbcUrl(), hikari.getUsername(), hikari.getPassword())) {
            assertTrue(connection.getAutoCommit());
            var reader = new JdbcTemplate(new SingleConnectionDataSource(connection, true));
            assertEquals("trade_sim_test", reader.queryForObject("SELECT DATABASE()", String.class));
            return action.apply(reader);
        } catch (SQLException error) {
            throw new AssertionError(error);
        }
    }

    private static String name(Connection connection, String code) throws SQLException {
        try (var query = connection.prepareStatement("SELECT name FROM security WHERE exchange='SSE' AND code=?")) {
            query.setString(1, code);
            try (var rs = query.executeQuery()) {
                assertTrue(rs.next());
                return rs.getString(1);
            }
        }
    }

    private static void assertBar(Connection connection, long id, LocalDate date, String price, Integer st) {
        assertBar(new JdbcTemplate(new SingleConnectionDataSource(connection, true)), id, date, price, st);
    }

    private static void assertBar(JdbcTemplate reader, long id, LocalDate date, String price, Integer st) {
        var row = reader.queryForMap("SELECT close_price,is_st FROM security_daily_bar WHERE security_id=? AND trade_date=?", id, date);
        assertEquals(new BigDecimal(price), row.get("close_price"));
        assertEquals(st, row.get("is_st") == null ? null : ((Number) row.get("is_st")).intValue());
    }

    private static void assertSt(Connection connection, long id, String status, LocalDate date) {
        assertSt(new JdbcTemplate(new SingleConnectionDataSource(connection, true)), id, status, date);
    }

    private static void assertSt(JdbcTemplate reader, long id, String status, LocalDate date) {
        var row = reader.queryForMap("SELECT current_st_status,st_status_date FROM security WHERE id=?", id);
        assertEquals(status, row.get("current_st_status"));
        assertEquals(date, row.get("st_status_date") == null ? null : ((java.sql.Date) row.get("st_status_date")).toLocalDate());
    }

    private static int calendarCount(JdbcTemplate reader, LocalDate date) {
        return count(reader, "SELECT COUNT(*) FROM market_trade_calendar WHERE market_code='CN_A' AND calendar_date=?", date);
    }

    private static int count(JdbcTemplate reader, String sql, Object... arguments) {
        return reader.queryForObject(sql, Integer.class, arguments);
    }

    private static Long findId(JdbcTemplate reader, StockKey key) {
        return reader.query("SELECT id FROM security WHERE exchange=? AND code=?",
                (row, index) -> row.getLong(1), key.exchange(), key.code()).stream().findFirst().orElse(null);
    }

    private static StockKey sse(String code) {
        return new StockKey("SSE", code);
    }

    private record StockKey(String exchange, String code) { }

    private static String stock(String code, String name, String status) {
        return """
                {"code":"sh.%s","code_name":"%s","ipoDate":"2024-01-02","outDate":%s,"type":"1","status":"%s"}
                """.formatted(code, name, "0".equals(status) ? "\"2025-01-02\"" : "null", status);
    }

    private static String calendar(LocalDate date, int trading) {
        return """
                {"calendar_date":"%s","is_trading_day":"%s"}
                """.formatted(date, trading);
    }

    private static String bar(LocalDate date, String code, String price, String isSt) {
        return """
                {"date":"%s","code":"%s","open":"%s","high":"%s","low":"%s","close":"%s","preclose":"10.0000","volume":"100","amount":"1050.1234","adjustflag":"3","turn":null,"tradestatus":"1","pctChg":"0.123456","peTTM":null,"pbMRQ":null,"psTTM":null,"pcfNcfTTM":null,"isST":%s}
                """.formatted(date, code, price, price, price, price, isSt);
    }

    private static String calendarFile(LocalDate start, LocalDate end) {
        return "trade_calendar_" + start + "_" + end + ".jsonl";
    }

    private static String dailyFile(LocalDate date) {
        return "daily/daily_bar_" + date + ".jsonl";
    }

    static void assertStats(ImportUnitResult unit, boolean committed, long source, long imported,
                            long rejected, long filtered, ImportUnitResult.FailureStage stage) {
        assertEquals(stage, unit.failureStage(), unit::errorSummary);
        assertEquals(committed, unit.committed(), unit::errorSummary);
        assertArrayEquals(new long[]{source, imported, rejected, filtered},
                new long[]{unit.sourceRecordCount(), unit.importedCount(), unit.rejectedCount(), unit.filteredCount()});
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class Fixtures {
        @Bean
        @Primary
        FixtureCollector fixtureCollector(MarketDataProcessProperties properties) {
            return new FixtureCollector(properties);
        }

        @Bean
        FaultProbe faultProbe() {
            return new FaultProbe();
        }
    }

    static class FixtureCollector extends PythonCollectorProcessRunner {
        Map<String, Path> files = Map.of();
        final List<Path> outputs = new ArrayList<>();

        FixtureCollector(MarketDataProcessProperties properties) {
            super(properties);
        }

        @Override
        public ProcessExecutionResult runStockBasic(Path output) {
            return copy(STOCK, output);
        }

        @Override
        public ProcessExecutionResult runTradeCalendar(LocalDate start, LocalDate end, Path output) {
            return copy(calendarFile(start, end), output);
        }

        @Override
        public ProcessExecutionResult runDaily(LocalDate date, Path output) {
            return copy(dailyFile(date), output);
        }

        private ProcessExecutionResult copy(String filename, Path output) {
            assertFalse(TransactionSynchronizationManager.isActualTransactionActive(), "collection runs without a write transaction");
            outputs.add(output);
            assertTrue(files.containsKey(filename), "fixture missing " + filename);
            try {
                Path destination = output.resolve(filename);
                Files.createDirectories(destination.getParent());
                Files.copy(files.get(filename), destination);
                return new ProcessExecutionResult(0, null, Duration.ZERO);
            } catch (IOException error) {
                throw new UncheckedIOException(error);
            }
        }

        void reset() throws IOException {
            for (Path output : outputs) {
                try (var paths = Files.walk(output)) {
                    for (Path path : paths.sorted(java.util.Comparator.reverseOrder()).toList()) {
                        Files.delete(path);
                    }
                }
            }
            outputs.clear();
            files = Map.of();
        }
    }

    @FunctionalInterface
    interface SqlAssertion {
        void verify(Connection connection) throws SQLException;
    }

    @Intercepts(@Signature(type = Executor.class, method = "update", args = {MappedStatement.class, Object.class}))
    static class FaultProbe implements Interceptor {
        private String mapperCall;
        private int remaining;
        private SqlAssertion assertion;
        private Runnable commitAssertion;
        private long stId;
        private SqlAssertion beforeSt;
        private boolean triggered;

        void arm(String call, int nth, SqlAssertion verify) {
            mapperCall = call;
            remaining = nth;
            assertion = verify;
            triggered = false;
        }

        void beforeCommit(Runnable verify) {
            commitAssertion = verify;
        }

        void failStStatement(long id, SqlAssertion verify) {
            stId = id;
            beforeSt = verify;
            triggered = false;
        }

        void clear() {
            beforeSt = null;
            mapperCall = null;
            commitAssertion = null;
        }

        void assertTriggered() {
            assertTrue(triggered, "the real constraint must fail after observed writes");
        }

        @Override
        public Object intercept(Invocation invocation) throws Throwable {
            var statement = (MappedStatement) invocation.getArgs()[0];
            if (beforeSt != null && statement.getId().endsWith("SecurityMapper.updateStStatus")) {
                var connection = ((Executor) invocation.getTarget()).getTransaction().getConnection();
                assertTrue(TransactionSynchronizationManager.isActualTransactionActive());
                beforeSt.verify(connection);
                try (var sql = connection.prepareStatement(
                        "UPDATE security SET current_st_status='INVALID' WHERE id=?")) {
                    sql.setLong(1, stId);
                    sql.executeUpdate();
                    fail("expected the ST CHECK to fail");
                } catch (SQLException error) {
                    assertEquals(3819, error.getErrorCode());
                    triggered = true;
                    System.out.printf("BATCH4 observed bar before ST CHECK error: SQLState=%s code=%d%n",
                            error.getSQLState(), error.getErrorCode());
                    throw error;
                }
            }
            Object result = invocation.proceed();
            if (commitAssertion != null && statement.getId().endsWith("SecurityMapper.upsert")) {
                Runnable verify = commitAssertion;
                commitAssertion = null;
                TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                    @Override
                    public void beforeCommit(boolean readOnly) {
                        verify.run();
                    }
                });
            }
            if (mapperCall != null && statement.getId().endsWith(mapperCall) && --remaining == 0) {
                assertTrue(TransactionSynchronizationManager.isActualTransactionActive());
                var connection = ((Executor) invocation.getTarget()).getTransaction().getConnection();
                assertFalse(connection.getAutoCommit());
                assertion.verify(connection);
                try (var sql = connection.createStatement()) {
                    // id=0 cannot exist after the test database preflight. The daily FK rejects this row.
                    sql.executeUpdate("""
                            INSERT INTO security_daily_bar
                            (security_id,trade_date,open_price,high_price,low_price,close_price,volume,amount,trade_status)
                            VALUES (0,'2087-04-07',10,10,10,10,100,1000,1)
                            """);
                    fail("expected an actual foreign-key error");
                } catch (SQLException error) {
                    assertEquals("23000", error.getSQLState());
                    assertEquals(1452, error.getErrorCode());
                    triggered = true;
                    System.out.printf("BATCH4 observed writes before constraint error: %s SQLState=%s code=%d%n",
                            mapperCall, error.getSQLState(), error.getErrorCode());
                    throw error;
                }
            }
            return result;
        }
    }

    @Test void portfolioRejectsAdjustedPrices() throws IOException {
        reserve(Set.of(sse(ONE)),List.of(A));
        give(STOCK,stock(ONE,"测试证券","1"));
        assertTrue(sync.syncStockBasic().committed());
        String good=bar(A,"sh."+ONE,"10.0000","null");
        for(String flag:List.of("1","2","x","")){
            give(dailyFile(A),good.replace("\"adjustflag\":\"3\"","\"adjustflag\":\""+flag+"\""));
            assertStats(sync.syncDaily(A),true,1,0,1,0,null);
        }
        give(dailyFile(A),good);
        assertStats(sync.syncDaily(A),true,1,1,0,0,null);
        long id=findId(jdbc,sse(ONE));
        jdbc.update("UPDATE security_daily_bar SET adjustment_flag=NULL WHERE security_id=?",id);
        assertNull(jdbc.queryForObject("SELECT adjustment_flag FROM security_daily_bar WHERE security_id=?",String.class,id));
        give(dailyFile(A),bar(A,"sh."+ONE,"11.0000","null"));
        assertStats(sync.syncDaily(A),true,1,1,0,0,null);
        assertEquals(1,count(jdbc,"SELECT COUNT(*) FROM security_daily_bar WHERE security_id=? AND adjustment_flag='3' AND close_price=11",id));
    }
}
