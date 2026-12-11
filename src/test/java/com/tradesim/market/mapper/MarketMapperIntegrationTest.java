package com.tradesim.market.mapper;

import com.tradesim.market.entity.MarketSyncLog;
import com.tradesim.market.entity.MarketTradeCalendar;
import com.tradesim.market.entity.Security;
import com.tradesim.market.entity.SecurityDailyBar;
import com.tradesim.testing.IsolatedDatabaseTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

@IsolatedDatabaseTest
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
@Transactional
class MarketMapperIntegrationTest {

    private static final String MARKET = "CN_A";
    private static final LocalDate DATE = LocalDate.of(2099, 6, 1);
    private static final String CODE = "998601";
    private static final BigDecimal PRICE = new BigDecimal("12.3456");

    @Autowired SecurityMapper securities;
    @Autowired SecurityDailyBarMapper bars;
    @Autowired MarketTradeCalendarMapper calendar;
    @Autowired MarketSyncLogMapper logs;
    @Autowired JdbcTemplate jdbc;
    @Autowired PlatformTransactionManager transactions;

    @Test
    void insertsSecurityAndKeepsIdentityCreationTimeAndStOnUpsert() {
        var row = insertSecurity("SSE");
        assertEquals("UNKNOWN", row.getCurrentStStatus());
        assertNull(row.getStStatusDate());
        assertNotNull(row.getCreateTime());
        assertNotNull(row.getLastSyncTime());
        assertEquals(row.getId(), securities.findIdByExchangeAndCode("SSE", CODE));
        assertEquals(1, securities.updateStStatus(row.getId(), "ST", DATE));
        row.setName("更名测试");
        row.setListingStatus("DELISTED");
        row.setDelistDate(DATE);
        securities.upsert(row);
        securities.upsert(row);
        var updated = securities.findByExchangeAndCode("SSE", CODE);
        assertEquals(row.getId(), updated.getId());
        assertEquals(row.getCreateTime(), updated.getCreateTime());
        assertEquals("更名测试", updated.getName());
        assertEquals("DELISTED", updated.getListingStatus());
        assertEquals(DATE, updated.getDelistDate());
        assertEquals("ST", updated.getCurrentStStatus());
        assertEquals(DATE, updated.getStStatusDate());
        row.setDelistDate(null);
        securities.upsert(row);
        updated = securities.findByExchangeAndCode("SSE", CODE);
        assertNull(updated.getDelistDate());
        assertEquals("DELISTED", updated.getListingStatus());
        assertEquals(1, jdbc.queryForObject(
                "SELECT COUNT(*) FROM security WHERE exchange = 'SSE' AND code = ?", Integer.class, CODE));
    }

    @Test
    void securityNaturalKeySeparatesExchangesAndEnforcesUniqueness() {
        var sse = insertSecurity("SSE");
        var szse = insertSecurity("SZSE");
        assertNotEquals(sse.getId(), szse.getId());
        assertThrows(DuplicateKeyException.class, () -> jdbc.update("""
                INSERT INTO security (exchange, code, name, board, security_type, listing_status)
                VALUES ('SSE', ?, 'duplicate', 'MAIN', 'STOCK', 'LISTED')
                """, CODE));
    }

    @Test
    void securityCheckRejectsUnsupportedExchangeBoardPair() {
        assertUnusedSecurity("SSE");
        Security value = security("SSE");
        value.setBoard("CHINEXT");
        assertViolation("chk_security_board_exchange", () -> securities.upsert(value));
    }

    @Test
    void updatesStOnlyForLatestOrSameDateAndKnownStates() {
        var row = insertSecurity("SSE");
        long id = row.getId();
        assertEquals(1, securities.updateStStatus(id, "NORMAL", DATE));
        assertSt("NORMAL", DATE);
        assertEquals(1, securities.updateStStatus(id, "ST", DATE.plusDays(1)));
        assertEquals(0, securities.updateStStatus(id, "NORMAL", DATE));
        assertSt("ST", DATE.plusDays(1));
        assertEquals(1, securities.updateStStatus(id, "NORMAL", DATE.plusDays(1)));
        assertSt("NORMAL", DATE.plusDays(1));
        assertEquals(1, securities.updateStStatus(id, "ST", DATE.plusDays(1)));
        assertEquals(0, securities.updateStStatus(id, "NORMAL", null));
        assertSt("ST", DATE.plusDays(1));
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"UNKNOWN", "INVALID", "normal", "ST "})
    void invalidOrUnknownStCannotUpdateSnapshot(String status) {
        var row = insertSecurity("SSE");
        assertEquals(1, securities.updateStStatus(row.getId(), "NORMAL", DATE));
        assertEquals(0, securities.updateStStatus(row.getId(), status, DATE.plusDays(1)));
        assertSt("NORMAL", DATE);
    }

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void staleConcurrentWriterCannotOverwriteNewerSt() throws Exception {
        var transaction = new TransactionTemplate(transactions);
        transaction.setTimeout(20);
        var fixture = transaction.execute(status -> insertSecurity("SSE"));
        var newerConnection = new long[1];
        var olderConnection = new long[1];
        var newerUpdated = new CountDownLatch(1);
        var olderReady = new CountDownLatch(1);
        var allowCommit = new CountDownLatch(1);
        try {
            var threads = Executors.newFixedThreadPool(2);
            try {
                var newer = threads.submit(() -> transaction.execute(status -> {
                    newerConnection[0] = jdbc.queryForObject("SELECT CONNECTION_ID()", Long.class);
                    assertEquals(1, securities.updateStStatus(fixture.getId(), "ST", DATE.plusDays(1)));
                    newerUpdated.countDown();
                    await(allowCommit);
                    return null;
                }));
                var older = threads.submit(() -> {
                    await(newerUpdated);
                    return transaction.execute(status -> {
                        olderConnection[0] = jdbc.queryForObject("SELECT CONNECTION_ID()", Long.class);
                        olderReady.countDown();
                        return securities.updateStStatus(fixture.getId(), "NORMAL", DATE);
                    });
                });
                try {
                    await(olderReady);
                    long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
                    int waiting;
                    do {
                        waiting = jdbc.queryForObject("""
                                SELECT COUNT(*)
                                FROM performance_schema.data_lock_waits w
                                JOIN performance_schema.threads r ON r.thread_id = w.requesting_thread_id
                                JOIN performance_schema.threads b ON b.thread_id = w.blocking_thread_id
                                WHERE r.processlist_id = ? AND b.processlist_id = ?
                                """, Integer.class, olderConnection[0], newerConnection[0]);
                        if (waiting > 0) {
                            break;
                        }
                        Thread.sleep(20);
                    } while (System.nanoTime() < deadline);
                    assertNotEquals(olderConnection[0], newerConnection[0]);
                    assertTrue(waiting > 0, "旧日期 UPDATE 必须实际等待新日期 UPDATE 的行锁");
                    System.out.printf("ST race: connection %d waited for %d%n",
                            olderConnection[0], newerConnection[0]);
                } finally {
                    allowCommit.countDown();
                }
                newer.get(15, TimeUnit.SECONDS);
                assertEquals(0, older.get(15, TimeUnit.SECONDS));
            } finally {
                threads.shutdownNow();
                assertTrue(threads.awaitTermination(20, TimeUnit.SECONDS));
            }
            assertSt("ST", DATE.plusDays(1));
        } finally {
            assertEquals(1, jdbc.update("DELETE FROM security WHERE id = ?", fixture.getId()));
        }
    }

    @Test
    void dailyPreservesPrecisionAndAllowsSameDayCorrectionToNull() {
        var row = insertSecurity("SSE");
        SecurityDailyBar bar = bar(row.getId(), DATE);
        assertEquals(1, bars.upsert(bar));
        bars.upsert(bar);
        var original = bars.findByKey(row.getId(), DATE);
        assertEquals(new BigDecimal("12.3456"), original.getOpenPrice());
        assertEquals(new BigDecimal("1234567890123456.7890"), original.getAmount());
        assertEquals(new BigDecimal("-0.123456"), original.getChangePercent());
        assertEquals(1, original.getIsSt());
        bar.setClosePrice(new BigDecimal("13.0001"));
        bar.setPreClosePrice(null);
        bar.setChangePercent(null);
        bar.setIsSt(null);
        bars.upsert(bar);
        var corrected = bars.findByKey(row.getId(), DATE);
        assertEquals(original.getCreateTime(), corrected.getCreateTime());
        assertEquals(new BigDecimal("13.0001"), corrected.getClosePrice());
        assertNull(corrected.getPreClosePrice());
        assertNull(corrected.getChangePercent());
        assertNull(corrected.getIsSt());
        assertSt("UNKNOWN", null);
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM security_daily_bar WHERE security_id = ?",
                Integer.class, row.getId()));
    }

    @Test
    void dailyKeepsDatesIndependentAndSupportsSuspension() {
        long id = insertSecurity("SSE").getId();
        var suspended = bar(id, DATE.plusDays(1));
        suspended.setVolume(0L);
        suspended.setAmount(BigDecimal.ZERO);
        suspended.setTradeStatus(0);
        bars.upsert(bar(id, DATE));
        bars.upsert(suspended);
        assertEquals(1, bars.findByKey(id, DATE).getTradeStatus());
        var saved = bars.findByKey(id, suspended.getTradeDate());
        assertEquals(0, saved.getTradeStatus());
        assertEquals(0L, saved.getVolume());
        assertEquals(new BigDecimal("0.0000"), saved.getAmount());
    }

    @Test
    void dailyDatabaseEnforcesCompositeKeyForeignKeyAndChecks() {
        long id = insertSecurity("SSE").getId();
        bars.upsert(bar(id, DATE));
        assertThrows(DuplicateKeyException.class, () -> jdbc.update("""
                INSERT INTO security_daily_bar
                    (security_id, trade_date, open_price, high_price, low_price, close_price, volume, amount, trade_status)
                VALUES (?, ?, 1, 1, 1, 1, 1, 1, 1)
                """, id, DATE));
        assertTrue(jdbc.queryForList("SELECT id FROM security WHERE id = -1 FOR UPDATE").isEmpty());
        assertViolation("fk_daily_bar_security_id", () -> bars.upsert(bar(-1, DATE)));
        var invalid = bar(id, DATE.plusDays(1));
        invalid.setIsSt(2);
        assertViolation("chk_daily_bar_is_st", () -> bars.upsert(invalid));
    }

    @Test
    void calendarSupportsUpsertInclusiveRangesAndLatestTradingDay() {
        for (int offset = 0; offset < 3; offset++) {
            LocalDate date = DATE.plusDays(offset);
            assertTrue(jdbc.queryForList(
                    "SELECT calendar_date FROM market_trade_calendar WHERE market_code = ? AND calendar_date = ? FOR UPDATE",
                    MARKET, date).isEmpty());
            assertEquals(1, calendar.upsert(day(date, 1)));
        }
        var before = calendar.findByKey(MARKET, DATE.plusDays(1));
        calendar.upsert(day(DATE.plusDays(1), 0));
        calendar.upsert(day(DATE.plusDays(1), 0));
        var after = calendar.findByKey(MARKET, DATE.plusDays(1));
        assertEquals(0, after.getIsTradingDay());
        assertEquals(before.getCreateTime(), after.getCreateTime());
        assertEquals(List.of(DATE, DATE.plusDays(2)),
                calendar.findTradingDays(MARKET, DATE, DATE.plusDays(2)).stream()
                        .map(MarketTradeCalendar::getCalendarDate).toList());
        assertEquals(DATE, calendar.findLatestTradingDay(MARKET, DATE.plusDays(1)).getCalendarDate());
        assertEquals(DATE.plusDays(2), calendar.findLatestTradingDay(MARKET, DATE.plusDays(2)).getCalendarDate());
        assertNull(calendar.findLatestTradingDay("OTHER", DATE.plusDays(2)));
        assertThrows(DuplicateKeyException.class, () -> jdbc.update("""
                INSERT INTO market_trade_calendar (market_code, calendar_date, is_trading_day) VALUES (?, ?, 1)
                """, MARKET, DATE));
        assertViolation("chk_market_calendar_trading_day", () -> calendar.upsert(day(DATE, 2)));
    }

    @Test
    void createsRunningLogWithDefaultsAndUpdatesStatisticsAndDiagnostics() {
        var log = log(null, null);
        assertEquals(1, logs.insertRunning(log));
        assertNotNull(log.getId());
        var stored = logs.findById(log.getId());
        assertEquals("RUNNING", stored.getStatus());
        assertEquals(0, stored.getSourceRecordCount());
        assertEquals(0, stored.getImportedCount());
        assertEquals(0, stored.getRejectedCount());
        assertEquals(0, stored.getFilteredCount());
        assertNull(stored.getTargetStartDate());
        assertNull(stored.getTargetEndDate());
        assertNull(stored.getProcessExitCode());
        assertNull(stored.getErrorSummary());
        assertNull(stored.getFinishedAt());
        assertNotNull(stored.getStartedAt());
        log.setSourceRecordCount(10);
        log.setImportedCount(6);
        log.setRejectedCount(1);
        log.setFilteredCount(3);
        log.setProcessExitCode(9);
        log.setErrorSummary("校验摘要");
        assertEquals(1, logs.updateResult(log));
        var updated = logs.findById(log.getId());
        assertEquals(10, updated.getSourceRecordCount());
        assertEquals(6, updated.getImportedCount());
        assertEquals(1, updated.getRejectedCount());
        assertEquals(3, updated.getFilteredCount());
        assertEquals(9, updated.getProcessExitCode());
        assertEquals("校验摘要", updated.getErrorSummary());
        assertEquals("RUNNING", updated.getStatus());
        assertNull(updated.getFinishedAt());
        log.setProcessExitCode(null);
        log.setErrorSummary(null);
        assertEquals(1, logs.updateResult(log));
        updated = logs.findById(log.getId());
        assertNull(updated.getProcessExitCode());
        assertNull(updated.getErrorSummary());
        log.setRejectedCount(-1);
        assertViolation("chk_market_sync_counts", () -> logs.updateResult(log));
    }

    @ParameterizedTest
    @ValueSource(strings = {"SUCCESS", "PARTIAL", "FAILED"})
    void finishesRunningLogAtomicallyAndPreventsSecondTransition(String terminal) {
        var log = log(DATE, DATE.plusDays(1));
        logs.insertRunning(log);
        var running = logs.findById(log.getId());
        var end = running.getStartedAt().plusSeconds(1);
        assertEquals(DATE, running.getTargetStartDate());
        assertEquals(DATE.plusDays(1), running.getTargetEndDate());
        assertEquals(1, logs.finish(log.getId(), terminal, end));
        assertEquals(0, logs.finish(log.getId(), "FAILED", end.plusSeconds(1)));
        var finished = logs.findById(log.getId());
        assertEquals(terminal, finished.getStatus());
        assertEquals(end, finished.getFinishedAt());
    }

    @Test
    void rejectsInvalidLogDateAndStatusTimeCombinations() {
        assertViolation("chk_market_sync_dates", () -> logs.insertRunning(log(DATE, null)));
        assertViolation("chk_market_sync_dates", () -> logs.insertRunning(log(null, DATE)));
        assertViolation("chk_market_sync_dates", () -> logs.insertRunning(log(DATE, DATE.minusDays(1))));
        var log = log(null, null);
        logs.insertRunning(log);
        var start = logs.findById(log.getId()).getStartedAt();
        assertEquals(0, logs.finish(log.getId(), "RUNNING", start));
        assertEquals(0, logs.finish(log.getId(), "SUCCESS", null));
        assertViolation("chk_market_sync_finished_time", () -> logs.finish(log.getId(), "SUCCESS", start.minusSeconds(1)));
        assertViolation("chk_market_sync_status_time", () -> jdbc.update(
                "UPDATE market_sync_log SET status = 'SUCCESS' WHERE id = ?", log.getId()));
        assertViolation("chk_market_sync_status_time", () -> jdbc.update(
                "UPDATE market_sync_log SET finished_at = started_at WHERE id = ?", log.getId()));
        assertEquals("RUNNING", logs.findById(log.getId()).getStatus());
        assertNull(logs.findById(log.getId()).getFinishedAt());
    }

    private Security insertSecurity(String exchange) {
        assertUnusedSecurity(exchange);
        assertEquals(1, securities.upsert(security(exchange)));
        return securities.findByExchangeAndCode(exchange, CODE);
    }

    private void assertUnusedSecurity(String exchange) {
        assertTrue(jdbc.queryForList("SELECT id FROM security WHERE exchange = ? AND code = ? FOR UPDATE",
                exchange, CODE).isEmpty(), "测试证券自然键已占用");
    }

    private void assertSt(String status, LocalDate date) {
        var security = securities.findByExchangeAndCode("SSE", CODE);
        assertEquals(status, security.getCurrentStStatus());
        assertEquals(date, security.getStStatusDate());
    }

    private static Security security(String exchange) {
        var row = new Security();
        row.setCode(CODE);
        row.setName("专用测试证券");
        row.setExchange(exchange);
        row.setBoard("MAIN");
        row.setSecurityType("STOCK");
        row.setListingStatus("LISTED");
        row.setListDate(DATE.minusYears(1));
        row.setDataSource("BAOSTOCK");
        return row;
    }

    private static SecurityDailyBar bar(long id, LocalDate date) {
        var row = new SecurityDailyBar();
        row.setSecurityId(id);
        row.setTradeDate(date);
        row.setOpenPrice(PRICE);
        row.setHighPrice(new BigDecimal("13.0001"));
        row.setLowPrice(new BigDecimal("12.0001"));
        row.setClosePrice(PRICE);
        row.setPreClosePrice(PRICE);
        row.setVolume(45L);
        row.setAmount(new BigDecimal("1234567890123456.7890"));
        row.setChangePercent(new BigDecimal("-0.123456"));
        row.setTradeStatus(1);
        row.setIsSt(1);
        row.setDataSource("BAOSTOCK");
        return row;
    }

    private static MarketTradeCalendar day(LocalDate date, int flag) {
        var day = new MarketTradeCalendar();
        day.setMarketCode(MARKET);
        day.setCalendarDate(date);
        day.setIsTradingDay(flag);
        day.setDataSource("BAOSTOCK");
        return day;
    }

    private static MarketSyncLog log(LocalDate start, LocalDate end) {
        var log = new MarketSyncLog();
        log.setTaskType("SECURITY_BASIC");
        log.setTriggerType("MANUAL");
        log.setDataSource("BAOSTOCK");
        log.setTargetStartDate(start);
        log.setTargetEndDate(end);
        return log;
    }

    private static void await(CountDownLatch latch) {
        try {
            assertTrue(latch.await(10, TimeUnit.SECONDS), "并发测试等待超时");
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new AssertionError(exception);
        }
    }

    private static void assertViolation(String constraint, Runnable action) {
        var exception = assertThrows(DataAccessException.class, action::run);
        var sql = assertInstanceOf(SQLException.class, exception.getMostSpecificCause());
        boolean foreignKey = constraint.startsWith("fk_");
        assertEquals(foreignKey ? 1452 : 3819, sql.getErrorCode());
        assertEquals(foreignKey ? "23000" : "HY000", sql.getSQLState());
        assertTrue(sql.getMessage().contains(constraint), sql::getMessage);
    }
}
