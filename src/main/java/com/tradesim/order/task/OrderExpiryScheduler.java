package com.tradesim.order.task;

import com.tradesim.order.entity.TradeOrder;
import com.tradesim.order.mapper.TradeOrderMapper;
import com.tradesim.order.service.OrderReleaseService;
import com.tradesim.order.service.OrderTime;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.concurrent.atomic.AtomicBoolean;

@Slf4j
@Component
@EnableScheduling
@ConditionalOnWebApplication(type=ConditionalOnWebApplication.Type.SERVLET)
@RequiredArgsConstructor
@ConditionalOnProperty(name="tradesim.orders.expiry-enabled", havingValue="true", matchIfMissing=true)
public class OrderExpiryScheduler {
    private final TradeOrderMapper orders;
    private final OrderReleaseService worker;
    private final OrderTime time;
    private final AtomicBoolean busy = new AtomicBoolean();
    private LocalDateTime cutoff;
    private TradeOrder cursor;

    @EventListener(ApplicationReadyEvent.class)
    @Scheduled(cron="0 * * * * *", zone="Asia/Shanghai")
    public void scan() {
        if (!busy.compareAndSet(false, true)) return;
        int seen = 0;
        int errors = 0;
        try {
            if (cutoff == null) cutoff = time.now();
            for (int page = 0; page < 10; page++) {
                var rows = orders.due(cutoff, cursor);
                for (var row : rows) {
                    cursor = row; // Advance even on a bad ledger. Resume the same sweep next minute.
                    seen++;
                    try {
                        worker.expire(row.getAccountId(), row.getId());
                    } catch (RuntimeException e) {
                        if (++errors <= 5) log.warn("到期处理失败 order={} type={}", row.getId(), e.getClass().getSimpleName());
                    }
                }
                if (rows.size() < 100) {
                    cursor = null;
                    cutoff = null;
                    break;
                }
            }
        } catch (RuntimeException e) {
            log.error("到期扫描失败，保留游标等待重试 type={}", e.getClass().getSimpleName());
        } finally {
            if (seen > 0) log.info("到期扫描 candidates={} errors={} resume={}", seen, errors, cursor != null);
            busy.set(false);
        }
    }
}
