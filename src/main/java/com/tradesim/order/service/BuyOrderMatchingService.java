package com.tradesim.order.service;

import com.tradesim.order.entity.TradeOrder;
import com.tradesim.order.mapper.BuyMatchingMapper;
import com.tradesim.order.mapper.TradeOrderMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;

@Slf4j
@Service
@RequiredArgsConstructor
public class BuyOrderMatchingService {
    private final TradeOrderMapper orders;
    private final BuyMatchingMapper market;
    private final BuyMatchingWorker worker;
    private final OrderTime time;

    private boolean ready(LocalDate day) {
        if (day == null || time.now().isBefore(OrderTime.close(day))) return false;
        var latest = market.latest(day);
        return latest != null && "SUCCESS".equals(latest.getStatus());
    }

    @Transactional(propagation=Propagation.NOT_SUPPORTED)
    public void matchTradeDate(LocalDate tradeDate) {
        if (!ready(tradeDate)) return;
        long cursor = 0;
        while (true) {
            var page = orders.pendingForDay(tradeDate, cursor);
            for (var row : page) {
                cursor = row.getId();
                try {
                    worker.match(row);
                } catch (RuntimeException failure) {
                    log.warn("委托撮合回滚 order={} type={}", cursor, failure.getClass().getSimpleName());
                }
            }
            if (page.size() < 100) return;
        }
    }

    public void matchCandidate(TradeOrder row) {
        if (ready(row.getTargetTradeDate())) worker.match(row);
    }
}
