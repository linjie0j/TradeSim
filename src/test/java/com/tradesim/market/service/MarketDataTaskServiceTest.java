package com.tradesim.market.service;

import com.tradesim.market.entity.MarketTradeCalendar;
import com.tradesim.market.mapper.MarketTradeCalendarMapper;
import com.tradesim.market.mapper.SecurityDailyBarMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;

import java.time.LocalDate;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;

import static com.tradesim.market.service.ImportUnitResult.FailureStage.*;
import static com.tradesim.market.service.ImportUnitResult.TaskType.DAILY;
import static com.tradesim.market.service.MarketDataTaskResult.Status.*;
import static com.tradesim.market.service.MarketDataTaskResult.Task.DAILY_BAR;
import static com.tradesim.market.service.MarketDataTaskResult.Trigger.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class MarketDataTaskServiceTest {

    private static final LocalDate DAY = LocalDate.of(2026, 12, 8);
    private final MarketDataSyncService sync = mock(MarketDataSyncService.class);
    private final MarketSyncLogService logs = mock(MarketSyncLogService.class);
    private final MarketTradeCalendarMapper calendar = mock(MarketTradeCalendarMapper.class);
    private final SecurityDailyBarMapper bars = mock(SecurityDailyBarMapper.class);
    private final MarketDataTaskService tasks = new MarketDataTaskService(sync, logs, calendar, bars);

    @BeforeEach
    void setup() {
        when(logs.start(any(), any(), any(), any())).thenReturn(1L);
    }

    @Test
    void statusesAndCountsUseCommittedLogicalRecordsAndActualExitCodes() {
        var pass = unit(DAY, true, 3, 2, 0, 1, null, 0);
        var rejected = unit(DAY, true, 3, 1, 1, 1, null, 0);
        var rolledBack = unit(DAY.plusDays(1), false, 3, 0, 1, 1, DATABASE, 0);
        var pythonFailure = unit(DAY.plusDays(2), false, 0, 0, 0, 0, COLLECTION, 7);
        var timeout = unit(DAY.plusDays(3), false, 0, 0, 0, 0, COLLECTION, null);

        assertEquals(SUCCESS, MarketDataTaskResult.summarize(1, List.of(pass), null).status());
        assertEquals(PARTIAL, MarketDataTaskResult.summarize(1, List.of(rejected), null).status());
        var partial = MarketDataTaskResult.summarize(1, List.of(pass, rolledBack, timeout, pythonFailure), null);
        assertEquals(PARTIAL, partial.status());
        assertArrayEquals(new long[]{6, 2, 1, 2}, new long[]{partial.sourceRecordCount(),
                partial.importedCount(), partial.rejectedCount(), partial.filteredCount()});
        assertEquals(7, partial.processExitCode());
        assertTrue(partial.errorSummary().contains("2026-12-09 数据库读写或提交失败"));
        assertFalse(partial.errorSummary().contains("secret"));
        var failed = MarketDataTaskResult.summarize(1, List.of(rolledBack, timeout), null);
        assertEquals(FAILED, failed.status());
        assertNull(failed.processExitCode());
        assertEquals(FAILED, MarketDataTaskResult.summarize(1, List.of(pass), "全局故障").status());
        assertEquals(0, MarketDataTaskResult.summarize(1, List.of(pass), null).processExitCode());
        assertEquals(7, MarketDataTaskResult.summarize(1, List.of(pythonFailure,
                unit(DAY, false, 0, 0, 0, 0, COLLECTION, 8)), null).processExitCode());
        var many = IntStream.range(0, 100).mapToObj(i -> rolledBack).toList();
        assertEquals(1000, MarketDataTaskResult.summarize(1, many, null).errorSummary().length());
    }

    @Test
    void databaseOutageStopsLaterDaysAndPreservesEarlierCommit() {
        when(calendar.findTradingDays("CN_A", DAY.minusDays(2), DAY)).thenReturn(
                List.of(day(DAY.minusDays(2), 1), day(DAY.minusDays(1), 1), day(DAY, 1)));
        when(sync.syncDaily(DAY.minusDays(2))).thenReturn(unit(DAY.minusDays(2), true, 2, 2, 0, 0, null, 0));
        when(sync.syncDaily(DAY.minusDays(1))).thenReturn(
                unit(DAY.minusDays(1), false, 1, 0, 0, 0, DATABASE_UNAVAILABLE, 0));
        var result = tasks.dailyBar(DAY.minusDays(2), DAY, INITIAL);
        assertEquals(FAILED, result.status());
        assertEquals(2, result.importedCount());
        assertEquals(0, result.rejectedCount());
        verify(sync, never()).syncDaily(DAY);
        verify(logs).finish(result);
    }

    @Test
    void logStartFailurePreventsCollectionAndFinishFailureKeepsBusinessOutcome() {
        when(logs.start(any(), any(), any(), any())).thenThrow(new DataAccessResourceFailureException("secret"));
        assertThrows(DataAccessResourceFailureException.class, tasks::securityBasic);
        verifyNoInteractions(sync);
        reset(logs);
        when(logs.start(any(), any(), any(), any())).thenReturn(2L);
        when(sync.syncStockBasic()).thenReturn(unit(DAY, false, 0, 0, 0, 0, COLLECTION, 3));
        doThrow(new IllegalStateException("secret")).when(logs).finish(any());
        var result = tasks.securityBasic();
        assertEquals(FAILED, result.status());
        assertEquals(3, result.processExitCode());
        assertFalse(result.logFinalized());
        assertFalse(result.errorSummary().contains("secret"));
    }

    @Test
    void scheduledTradingDayUsesOnlyBoundedWindowAndRepairsMissingDays() {
        when(calendar.findByKey("CN_A", DAY)).thenReturn(day(DAY, 1));
        when(calendar.findRecentTradingDates("CN_A", DAY, 5))
                .thenReturn(List.of(DAY, DAY.minusDays(1), DAY.minusDays(4)));
        when(bars.existsOnDate(DAY.minusDays(1))).thenReturn(true);
        when(sync.syncDaily(any())).thenAnswer(call -> unit(call.getArgument(0), true, 1, 1, 0, 0, null, 0));

        var result = tasks.scheduledDailyBar(DAY.atTime(18, 30), 5);
        assertEquals(SUCCESS, result.status());
        assertEquals(2, result.importedCount());
        var calls = inOrder(calendar, sync);
        calls.verify(calendar).findRecentTradingDates("CN_A", DAY, 5);
        calls.verify(sync).syncDaily(DAY.minusDays(4));
        calls.verify(sync).syncDaily(DAY);
        verifyNoMoreInteractions(sync);
        verify(calendar, never()).findTradingDays(anyString(), any(), any());
        verify(logs).start(DAILY_BAR, SCHEDULED, DAY.minusDays(4), DAY.minusDays(4));
        verify(logs).start(DAILY_BAR, SCHEDULED, DAY, DAY);
        verify(logs, never()).start(DAILY_BAR, SCHEDULED, DAY.minusDays(1), DAY.minusDays(1));
    }

    @Test
    void beforeCloseAndNonTradingDayDoNotCollectOrLog() {
        assertTrue(tasks.scheduledDailyBar(DAY.atTime(14, 59), 5).skipped());
        when(calendar.findByKey("CN_A", DAY)).thenReturn(day(DAY, 0));
        assertTrue(tasks.scheduledDailyBar(DAY.atTime(18, 30), 5).skipped());
        verifyNoInteractions(sync, bars, logs);
    }

    @Test
    void manualAndScheduledDailyShareAnExecutionLock() throws Exception {
        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        when(calendar.findTradingDays("CN_A", DAY, DAY)).thenReturn(List.of(day(DAY, 1)));
        when(sync.syncDaily(DAY)).thenAnswer(call -> {
            entered.countDown();
            assertTrue(release.await(10, TimeUnit.SECONDS));
            return unit(DAY, true, 1, 1, 0, 0, null, 0);
        });
        var executor = Executors.newSingleThreadExecutor();
        try {
            var manual = executor.submit(() -> tasks.dailyBar(DAY, DAY, MANUAL));
            assertTrue(entered.await(10, TimeUnit.SECONDS));
            assertTrue(tasks.scheduledDailyBar(DAY.atTime(18, 30), 5).skipped());
            verify(calendar, never()).findByKey(anyString(), any());
            verify(logs, never()).start(eq(DAILY_BAR), eq(SCHEDULED), any(), any());
            release.countDown();
            assertEquals(SUCCESS, manual.get(10, TimeUnit.SECONDS).status());
        } finally {
            release.countDown();
            executor.shutdownNow();
        }
    }

    static ImportUnitResult unit(LocalDate date, boolean committed, long source, long imported, long rejected,
                                 long filtered, ImportUnitResult.FailureStage stage, Integer exit) {
        return new ImportUnitResult(DAILY, date, date, committed, source, imported, rejected, filtered,
                stage, "secret", exit, null);
    }

    static MarketTradeCalendar day(LocalDate date, int trading) {
        var day = new MarketTradeCalendar();
        day.setCalendarDate(date);
        day.setIsTradingDay(trading);
        return day;
    }
}
