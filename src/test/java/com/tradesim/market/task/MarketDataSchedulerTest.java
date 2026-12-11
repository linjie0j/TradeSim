package com.tradesim.market.task;

import com.tradesim.market.service.MarketDataTaskResult;
import com.tradesim.market.service.MarketDataTaskService;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.scheduling.config.CronTask;
import org.springframework.scheduling.config.ScheduledTaskHolder;
import org.springframework.scheduling.support.SimpleTriggerContext;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class MarketDataSchedulerTest {

    private final MarketDataTaskService service = mock(MarketDataTaskService.class);
    private final ApplicationContextRunner context = new ApplicationContextRunner()
            .withUserConfiguration(MarketDataScheduler.class)
            .withBean(MarketDataTaskService.class, () -> service);

    @Test
    void disabledByDefault() {
        context.run(app -> {
            assertTrue(app.getBeansOfType(ScheduledTaskHolder.class).isEmpty());
            verifyNoInteractions(service);
        });
    }

    @Test
    void registersConfiguredCronAndShanghaiTimezoneWithoutRunningOnStartup() {
        context.withPropertyValues("tradesim.market-data.scheduler.enabled=true",
                "tradesim.market-data.scheduler.daily-bar-cron=0 47 19 * * MON-FRI",
                "tradesim.market-data.scheduler.zone=Asia/Shanghai",
                "tradesim.market-data.scheduler.lookback-trading-days=4").run(app -> {
            var registered = app.getBean(ScheduledTaskHolder.class).getScheduledTasks();
            assertEquals(1, registered.size());
            var cron = assertInstanceOf(CronTask.class, registered.iterator().next().getTask());
            assertEquals("0 47 19 * * MON-FRI", cron.getExpression());
            var clock = Clock.fixed(Instant.parse("2026-12-08T00:00:00Z"), ZoneOffset.UTC);
            assertEquals(Instant.parse("2026-12-08T11:47:00Z"),
                    cron.getTrigger().nextExecution(new SimpleTriggerContext(clock)));
            verifyNoInteractions(service);
            var tick = LocalDateTime.of(2026, 12, 8, 19, 47);
            when(service.scheduledDailyBar(tick, 4)).thenReturn(new MarketDataTaskResult(
                    1L, MarketDataTaskResult.Status.SUCCESS, 1, 1, 0, 0, 0, null, true));
            app.getBean(MarketDataScheduler.class).tick(tick);
            verify(service).scheduledDailyBar(tick, 4);
        });
    }
}
