package com.tradesim.market.task;

import com.tradesim.market.service.MarketDataTaskService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

import java.time.LocalDateTime;

import static com.tradesim.market.service.MarketDataTaskService.MARKET_ZONE;

@Configuration(proxyBeanMethods = false)
@EnableScheduling
@ConditionalOnProperty(prefix = "tradesim.market-data.scheduler", name = "enabled", havingValue = "true")
public class MarketDataScheduler {

    private static final Logger LOG = LoggerFactory.getLogger(MarketDataScheduler.class);
    private final MarketDataTaskService tasks;
    private final int lookback;

    public MarketDataScheduler(MarketDataTaskService tasks,
                               @Value("${tradesim.market-data.scheduler.lookback-trading-days:5}") int lookback) {
        if (lookback < 1 || lookback > 30) {
            throw new IllegalArgumentException("定时回看交易日必须在 1 至 30 天之间");
        }
        this.tasks = tasks;
        this.lookback = lookback;
    }

    @Scheduled(cron = "${tradesim.market-data.scheduler.daily-bar-cron:0 30 18 * * MON-FRI}",
               zone = "${tradesim.market-data.scheduler.zone:Asia/Shanghai}")
    public void syncDailyBar() {
        tick(LocalDateTime.now(MARKET_ZONE));
    }

    void tick(LocalDateTime marketTime) {
        try {
            var result = tasks.scheduledDailyBar(marketTime, lookback);
            if (result.skipped()) {
                LOG.info("定时日线任务跳过：{}", result.errorSummary());
            } else {
                LOG.info("定时日线任务 {}：{}，导入 {} 条，日志已结束 {}",
                        result.logId(), result.status(), result.importedCount(), result.logFinalized());
            }
        } catch (RuntimeException error) {
            LOG.error("定时日线任务无法启动，异常类型 {}", error.getClass().getSimpleName());
        }
    }
}
