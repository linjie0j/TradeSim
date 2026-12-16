package com.tradesim.market.service;

import com.tradesim.market.entity.MarketSyncLog;
import com.tradesim.market.mapper.MarketSyncLogMapper;
import com.tradesim.market.mapper.MarketTradeCalendarMapper;
import com.tradesim.market.mapper.SecurityDailyBarMapper;
import com.tradesim.testing.IsolatedDatabaseTest;
import com.zaxxer.hikari.HikariDataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;

import static com.tradesim.market.service.MarketDataTaskResult.Status.*;
import static com.tradesim.market.service.MarketDataTaskResult.Trigger.*;
import static org.junit.jupiter.api.Assertions.*;

@IsolatedDatabaseTest
@Import(MarketDataSyncTransactionTest.Fixtures.class)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE,
        properties = "tradesim.market-data.output-directory=${java.io.tmpdir}/TradeSimBatch5/integration-output")
class MarketDataTaskIntegrationTest {

    private static final LocalDate A = LocalDate.of(1997, 2, 10);
    private static final LocalDate B = A.plusDays(1);
    private static final LocalDate C = B.plusDays(1);
    private static final String STOCK = "605993";

    @Autowired MarketDataTaskService tasks;
    @Autowired MarketSyncLogMapper logs;
    @Autowired MarketTradeCalendarMapper calendar;
    @Autowired SecurityDailyBarMapper bars;
    @Autowired MarketDataSyncTransactionTest.FixtureCollector collector;
    @Autowired MarketDataSyncTransactionTest.FaultProbe fault;
    @Autowired HikariDataSource dataSource;
    @Autowired JdbcTemplate jdbc;
    @TempDir Path temp;

    private final List<Long> logIds = new ArrayList<>();
    private boolean ownsStock;
    private boolean ownsDays;

    @BeforeEach
    void checkIsolation() {
        assertEquals(com.tradesim.testing.TestDatabaseGuard.expectedTestJdbcUrl(), dataSource.getJdbcUrl());
        assertEquals("trade_sim_test", jdbc.queryForObject("SELECT DATABASE()", String.class));
        assertEquals(0, count("SELECT COUNT(*) FROM security WHERE id=0"));
    }

    @AfterEach
    void cleanup() throws IOException {
        fault.clear();
        try {
            checkIsolation();
            if (ownsStock) {
                jdbc.update("""
                        DELETE b FROM security_daily_bar b JOIN security s ON s.id=b.security_id
                        WHERE s.exchange='SSE' AND s.code=? AND b.trade_date BETWEEN ? AND ?
                        """, STOCK, A, C);
                jdbc.update("DELETE FROM security WHERE exchange='SSE' AND code=?", STOCK);
                assertEquals(0, count("SELECT COUNT(*) FROM security WHERE exchange='SSE' AND code=?", STOCK));
            }
            if (ownsDays) {
                for (var date : List.of(A, B, C)) {
                    jdbc.update("DELETE FROM market_trade_calendar WHERE market_code='CN_A' AND calendar_date=?", date);
                }
                assertEquals(0, count("SELECT COUNT(*) FROM market_trade_calendar WHERE market_code='CN_A' AND calendar_date BETWEEN ? AND ?", A, C));
            }
            for (long id : logIds) {
                jdbc.update("DELETE FROM market_sync_log WHERE id=?", id);
                assertNull(logs.findById(id));
            }
        } finally {
            collector.reset();
        }
    }

    @Test
    void createsIndependentLogsForThreeTaskTypesAndCommitsAcrossFailedStDay() throws IOException {
        assertEquals(0, count("SELECT COUNT(*) FROM security WHERE exchange='SSE' AND code=?", STOCK));
        ownsStock = true;
        assertEquals(0, count("SELECT COUNT(*) FROM market_trade_calendar WHERE market_code='CN_A' AND calendar_date BETWEEN ? AND ?", A, C));
        ownsDays = true;
        fixture("stock_basic.jsonl", stock() + stock() + """
                {"code":"sh.689009","code_name":"过滤存托凭证","ipoDate":"1995-01-01","outDate":null,"type":"1","status":"1"}
                """);
        var stock = remember(tasks.securityBasic());
        assertLog(stock, "SECURITY_BASIC", "MANUAL", SUCCESS, 3, 2, 0, 1);
        var duplicate = remember(tasks.securityBasic());
        assertLog(duplicate, "SECURITY_BASIC", "MANUAL", SUCCESS, 3, 2, 0, 1);
        assertEquals(1, count("SELECT COUNT(*) FROM security WHERE exchange='SSE' AND code=?", STOCK));

        fixture("trade_calendar_" + A + "_" + C + ".jsonl", calendar(A) + calendar(B) + calendar(C));
        var days = remember(tasks.tradeCalendar(A, C));
        assertLog(days, "TRADE_CALENDAR", "MANUAL", SUCCESS, 3, 3, 0, 0);
        assertEquals(List.of(C, B), calendar.findRecentTradingDates("CN_A", C, 2));

        fixture("daily/daily_bar_" + A + ".jsonl", bar(A));
        fixture("daily/daily_bar_" + B + ".jsonl", bar(B) + "bad json\n");
        fixture("daily/daily_bar_" + C + ".jsonl", bar(C));
        long id = jdbc.queryForObject("SELECT id FROM security WHERE exchange='SSE' AND code=?", Long.class, STOCK);
        fault.arm("SecurityMapper.updateStStatus", 2, connection -> {
            var writer = new JdbcTemplate(new SingleConnectionDataSource(connection, true));
            assertEquals(1, writer.queryForObject("SELECT COUNT(*) FROM security_daily_bar WHERE security_id=? AND trade_date=?",
                    Integer.class, id, B));
            try (var separate = dataSource.getConnection()) {
                var reader = new JdbcTemplate(new SingleConnectionDataSource(separate, true));
                var running = reader.queryForMap("""
                        SELECT status, finished_at FROM market_sync_log
                        WHERE task_type='DAILY_BAR' AND trigger_type='INITIAL' AND target_start_date=? AND target_end_date=?
                        """, A, C);
                assertEquals("RUNNING", running.get("status"));
                assertNull(running.get("finished_at"));
                assertEquals(1, reader.queryForObject("SELECT COUNT(*) FROM security_daily_bar WHERE security_id=? AND trade_date=?",
                        Integer.class, id, A));
                assertEquals(0, reader.queryForObject("SELECT COUNT(*) FROM security_daily_bar WHERE security_id=? AND trade_date=?",
                        Integer.class, id, B));
            }
        });
        var partial = remember(tasks.dailyBar(A, C, INITIAL));
        assertLog(partial, "DAILY_BAR", "INITIAL", PARTIAL, 4, 2, 1, 0);
        assertTrue(partial.errorSummary().contains(B.toString()));
        fault.assertTriggered();
        assertTrue(bars.existsOnDate(A));
        assertNull(bars.findByKey(id, B));
        assertNotNull(bars.findByKey(id, C));
        assertEquals(C, jdbc.queryForObject("SELECT st_status_date FROM security WHERE id=?", LocalDate.class, id));

        fault.arm("SecurityMapper.updateStStatus", 1, connection -> assertFalse(connection.getAutoCommit()));
        var failed = remember(tasks.dailyBar(B, B, MANUAL));
        assertLog(failed, "DAILY_BAR", "MANUAL", FAILED, 2, 0, 1, 0);
        assertNull(bars.findByKey(id, B));

        fault.clear();
        var scheduled = remember(tasks.scheduledDailyBar(C.atTime(18, 30), 3));
        var dailyIds = jdbc.queryForList("""
                SELECT id FROM market_sync_log WHERE id>? AND task_type='DAILY_BAR' AND trigger_type='SCHEDULED'
                  AND target_start_date BETWEEN ? AND ? AND target_start_date=target_end_date ORDER BY target_start_date
                """,Long.class,scheduled.logId(),A,C);
        logIds.addAll(dailyIds);
        assertEquals(2,dailyIds.size());
        var repair = logs.findById(dailyIds.get(0));
        var today = logs.findById(dailyIds.get(1));
        assertEquals(B,repair.getTargetStartDate());
        assertEquals("PARTIAL",repair.getStatus());
        assertEquals(C,today.getTargetStartDate());
        assertEquals("SUCCESS",today.getStatus());
        assertLog(scheduled, "DAILY_BAR", "SCHEDULED", PARTIAL, 3, 2, 1, 0);
        assertNotNull(bars.findByKey(id, B));
    }

    @Test
    void finishFailureRollsBackLogStatisticsWithoutRollingBackBusiness() throws IOException {
        assertEquals(0, count("SELECT COUNT(*) FROM security WHERE exchange='SSE' AND code=?", STOCK));
        ownsStock = true;
        fixture("stock_basic.jsonl", stock());
        fault.arm("MarketSyncLogMapper.finish", 1, connection -> {
            try (var separate = dataSource.getConnection()) {
                var reader = new JdbcTemplate(new SingleConnectionDataSource(separate, true));
                assertEquals(1, reader.queryForObject("SELECT COUNT(*) FROM security WHERE exchange='SSE' AND code=?",
                        Integer.class, STOCK));
            }
        });
        var result = remember(tasks.securityBasic());
        assertEquals(SUCCESS, result.status());
        assertFalse(result.logFinalized());
        fault.assertTriggered();
        var log = logs.findById(result.logId());
        assertEquals("RUNNING", log.getStatus());
        assertEquals(0, log.getImportedCount());
        assertNull(log.getFinishedAt());
    }

    @Test
    void logCreationFailureRollsBackAndPreventsCollector() {
        int before = count("SELECT COUNT(*) FROM market_sync_log");
        fault.arm("MarketSyncLogMapper.insertRunning", 1, connection -> assertFalse(connection.getAutoCommit()));
        assertThrows(RuntimeException.class, tasks::securityBasic);
        fault.assertTriggered();
        assertTrue(collector.outputs.isEmpty());
        assertEquals(before, count("SELECT COUNT(*) FROM market_sync_log"));
    }

    private MarketDataTaskResult remember(MarketDataTaskResult result) {
        logIds.add(result.logId());
        return result;
    }

    private void assertLog(MarketDataTaskResult result, String type, String trigger, MarketDataTaskResult.Status status,
                           int source, int imported, int rejected, int filtered) {
        assertEquals(status, result.status(), result::errorSummary);
        assertTrue(result.logFinalized());
        MarketSyncLog log = logs.findById(result.logId());
        assertEquals(type, log.getTaskType());
        assertEquals(trigger, log.getTriggerType());
        assertEquals(status.name(), log.getStatus());
        assertNotNull(log.getFinishedAt());
        assertFalse(log.getFinishedAt().isBefore(log.getStartedAt()));
        assertEquals(result.processExitCode(), log.getProcessExitCode());
        assertEquals(result.errorSummary(), log.getErrorSummary());
        assertEquals(source, log.getSourceRecordCount());
        assertEquals(imported, log.getImportedCount());
        assertEquals(rejected, log.getRejectedCount());
        assertEquals(filtered, log.getFilteredCount());
    }

    private int count(String sql, Object... args) {
        return jdbc.queryForObject(sql, Integer.class, args);
    }

    private void fixture(String filename, String content) throws IOException {
        var files = new HashMap<>(collector.files);
        Path path = temp.resolve(filename);
        Files.createDirectories(path.getParent());
        Files.writeString(path, content);
        files.put(filename, path);
        collector.files = files;
    }

    private static String stock() {
        return """
                {"code":"sh.%s","code_name":"第五批事务测试","ipoDate":"1995-01-01","outDate":null,"type":"1","status":"1"}
                """.formatted(STOCK);
    }

    private static String calendar(LocalDate date) {
        return """
                {"calendar_date":"%s","is_trading_day":"1"}
                """.formatted(date);
    }

    private static String bar(LocalDate date) {
        return """
                {"date":"%s","code":"sh.%s","open":"10.0000","high":"10.0000","low":"10.0000","close":"10.0000",
                "preclose":"10","volume":"100","amount":"1000","adjustflag":"3","turn":null,"tradestatus":"1",
                "pctChg":"0","peTTM":null,"pbMRQ":null,"psTTM":null,"pcfNcfTTM":null,"isST":"1"}
                """.formatted(date, STOCK).replace("\n", "") + "\n";
    }
}
