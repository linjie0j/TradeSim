package com.tradesim.market.service;

import com.tradesim.market.mapper.MarketTradeCalendarMapper;
import com.tradesim.market.mapper.SecurityDailyBarMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.concurrent.Semaphore;
import java.util.function.Consumer;
import java.util.function.Supplier;

import static com.tradesim.market.service.ImportUnitResult.FailureStage.DATABASE_UNAVAILABLE;
import static com.tradesim.market.service.ImportUnitResult.FailureStage.INTERRUPTED;
import static com.tradesim.market.service.MarketDataTaskResult.Task;
import static com.tradesim.market.service.MarketDataTaskResult.Trigger;
import static com.tradesim.market.sync.jsonl.TradeCalendarValidator.MARKET_CODE;
import static org.springframework.transaction.annotation.Propagation.NOT_SUPPORTED;

@Service
@Transactional(propagation = NOT_SUPPORTED)
public class MarketDataTaskService {

    public static final ZoneId MARKET_ZONE = ZoneId.of("Asia/Shanghai");
    private static final LocalTime MARKET_CLOSE = LocalTime.of(15, 0);
    private static final Logger LOG = LoggerFactory.getLogger(MarketDataTaskService.class);

    private final MarketDataSyncService sync;
    private final MarketSyncLogService logs;
    private final MarketTradeCalendarMapper calendar;
    private final SecurityDailyBarMapper bars;
    private final EnumMap<Task, Semaphore> locks = new EnumMap<>(Task.class);

    public MarketDataTaskService(MarketDataSyncService sync, MarketSyncLogService logs,
                                 MarketTradeCalendarMapper calendar, SecurityDailyBarMapper bars) {
        this.sync = sync;
        this.logs = logs;
        this.calendar = calendar;
        this.bars = bars;
        for (Task task : Task.values()) {
            locks.put(task, new Semaphore(1));
        }
    }

    public MarketDataTaskResult securityBasic() {
        return locked(Task.SECURITY_BASIC, Trigger.MANUAL, () ->
                run(Task.SECURITY_BASIC, Trigger.MANUAL, null, null, units -> units.add(sync.syncStockBasic())));
    }

    public MarketDataTaskResult tradeCalendar(LocalDate start, LocalDate end) {
        checkRange(start, end);
        return locked(Task.TRADE_CALENDAR, Trigger.MANUAL, () -> run(Task.TRADE_CALENDAR, Trigger.MANUAL,
                start, end, units -> units.add(sync.syncTradeCalendar(start, end))));
    }

    public MarketDataTaskResult dailyBar(LocalDate start, LocalDate end, Trigger trigger) {
        checkRange(start, end);
        if (trigger != Trigger.MANUAL && trigger != Trigger.INITIAL) {
            throw new IllegalArgumentException("日期范围日线只接受 MANUAL 或 INITIAL");
        }
        var lastCompleted = completedThrough(LocalDateTime.now(MARKET_ZONE));
        var through = end.isAfter(lastCompleted) ? lastCompleted : end;
        var coveredEnd = start.isAfter(through) ? end : through;
        return locked(Task.DAILY_BAR, trigger, () -> run(Task.DAILY_BAR, trigger, start, coveredEnd, units -> {
            if (!start.isAfter(through)) {
                runDays(calendar.findTradingDays(MARKET_CODE, start, through).stream()
                        .map(day -> day.getCalendarDate()).toList(), units);
            }
        }));
    }

    public MarketDataTaskResult scheduledDailyBar(LocalDateTime marketTime, int lookback) {
        if (lookback < 1 || lookback > 30) {
            throw new IllegalArgumentException("定时回看交易日必须在 1 至 30 天之间");
        }
        return locked(Task.DAILY_BAR, Trigger.SCHEDULED, () -> {
            LocalDate today = marketTime.toLocalDate();
            if (marketTime.toLocalTime().isBefore(MARKET_CLOSE)) {
                return MarketDataTaskResult.skipped("当日市场尚未收盘");
            }
            try {
                var day = calendar.findByKey(MARKET_CODE, today);
                if (day == null || day.getIsTradingDay() != 1) {
                    return MarketDataTaskResult.skipped("日历未确认当日为交易日");
                }
            } catch (RuntimeException error) {
                // Preserve a failed attempt if the log store can still be reached.
                return run(Task.DAILY_BAR, Trigger.SCHEDULED, null, null, units -> {
                    throw error;
                });
            }
            // Keep the original batch counters. Only per-day logs authorize matching.
            return run(Task.DAILY_BAR, Trigger.SCHEDULED, null, null, batch -> {
                var dates = calendar.findRecentTradingDates(MARKET_CODE, today, lookback).stream()
                        .filter(date -> date.equals(today) || !bars.existsOnDate(date))
                        .sorted().toList();
                for (var date : dates) {
                    int previous = batch.size();
                    var result = run(Task.DAILY_BAR, Trigger.SCHEDULED, date, date, units -> {
                        var unit = sync.syncDaily(date);
                        units.add(unit);
                        batch.add(unit);
                    });
                    if (batch.size() == previous || !result.logFinalized()) {
                        throw new IllegalStateException("单日日线同步或日志写入失败");
                    }
                    var failure = batch.get(previous).failureStage();
                    if (failure == DATABASE_UNAVAILABLE || failure == INTERRUPTED
                            || Thread.currentThread().isInterrupted()) break;
                }
            });
        });
    }

    private MarketDataTaskResult locked(Task task, Trigger trigger, Supplier<MarketDataTaskResult> action) {
        var lock = locks.get(task);
        if (!lock.tryAcquire()) {
            LOG.info("跳过同步任务 {} {}，同类任务正在执行", task, trigger);
            return MarketDataTaskResult.skipped("同类任务正在执行");
        }
        try {
            return action.get();
        } finally {
            lock.release();
        }
    }

    private MarketDataTaskResult run(Task task, Trigger trigger, LocalDate start, LocalDate end,
                                     Consumer<List<ImportUnitResult>> operation) {
        long logId = logs.start(task, trigger, start, end);
        List<ImportUnitResult> units = new ArrayList<>();
        String globalFailure = null;
        try {
            operation.accept(units);
            if (Thread.currentThread().isInterrupted()
                    || units.stream().anyMatch(unit -> unit.failureStage() == INTERRUPTED)) {
                globalFailure = "任务中断";
            } else if (units.stream().anyMatch(unit -> unit.failureStage() == DATABASE_UNAVAILABLE)) {
                globalFailure = "数据库连接不可用，停止任务";
            } else if (units.isEmpty()) {
                globalFailure = "没有已结束且由日历确认的交易日";
            }
        } catch (RuntimeException error) {
            globalFailure = "任务编排或交易日查询失败";
            LOG.error("同步任务 {} {} 编排失败，异常类型 {}", task, logId, error.getClass().getSimpleName());
        }
        var result = MarketDataTaskResult.summarize(logId, units, globalFailure);
        // Allow the log transaction to run after a collected interrupt, then restore the flag.
        boolean interrupted = Thread.interrupted();
        try {
            logs.finish(result);
            return result;
        } catch (RuntimeException error) {
            LOG.error("同步日志 {} 终态更新失败，业务状态 {}，异常类型 {}",
                    logId, result.status(), error.getClass().getSimpleName());
            return result.withoutFinalLog();
        } finally {
            if (interrupted) {
                Thread.currentThread().interrupt();
            }
        }
    }

    private void runDays(List<LocalDate> dates, List<ImportUnitResult> units) {
        for (LocalDate date : dates) {
            var unit = sync.syncDaily(date);
            units.add(unit);
            if (unit.failureStage() == INTERRUPTED || unit.failureStage() == DATABASE_UNAVAILABLE) {
                break;
            }
        }
    }

    private static LocalDate completedThrough(LocalDateTime marketTime) {
        return marketTime.toLocalTime().isBefore(MARKET_CLOSE)
                ? marketTime.toLocalDate().minusDays(1) : marketTime.toLocalDate();
    }

    private static void checkRange(LocalDate start, LocalDate end) {
        if (start == null || end == null || start.isAfter(end) || start.getYear() < 1000 || end.getYear() > 9999) {
            throw new IllegalArgumentException("需要有效起止日期，且起始日期不得晚于结束日期");
        }
    }
}
