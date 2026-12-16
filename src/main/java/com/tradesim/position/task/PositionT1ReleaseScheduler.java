package com.tradesim.position.task;

import com.tradesim.order.service.OrderTime;
import com.tradesim.position.service.T1ReleaseService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import java.time.LocalDate;
import java.util.concurrent.atomic.AtomicBoolean;

@Slf4j
@Component
@org.springframework.scheduling.annotation.EnableScheduling
@RequiredArgsConstructor
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@ConditionalOnProperty(name = "tradesim.positions.t1-release-enabled", havingValue = "true", matchIfMissing = true)
public class PositionT1ReleaseScheduler {
    private final T1ReleaseService service;
    private final OrderTime time;
    private final AtomicBoolean busy = new AtomicBoolean();

    @org.springframework.context.event.EventListener(org.springframework.boot.context.event.ApplicationReadyEvent.class)
    @Scheduled(cron = "15 * * * * *", zone = "Asia/Shanghai")
    public void scan() {
        if (!busy.compareAndSet(false, true)) return;
        try { service.releaseDue(time.now().toLocalDate()); }
        catch (RuntimeException ex) { log.error("T+1解禁扫描失败 type={}", ex.getClass().getSimpleName()); }
        finally { busy.set(false); }
    }
}
