package com.tradesim.market.service;

import com.tradesim.market.entity.MarketDataEntityMapping;
import com.tradesim.market.mapper.MarketTradeCalendarMapper;
import com.tradesim.market.mapper.SecurityDailyBarMapper;
import com.tradesim.market.mapper.SecurityMapper;
import com.tradesim.market.sync.jsonl.SecurityCodeClassifier.ClassifiedSecurity;
import com.tradesim.market.sync.jsonl.SecurityCodeClassifier.IdentifiedDailyBar;
import com.tradesim.market.sync.jsonl.SecurityStState.Status;
import com.tradesim.market.sync.jsonl.TradeCalendarValidator.MarketCalendarDay;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

import static org.springframework.transaction.annotation.Propagation.REQUIRES_NEW;

@Service
@Transactional(propagation = REQUIRES_NEW)
public class MarketDataImportService {

    private final SecurityMapper securities;
    private final MarketTradeCalendarMapper calendar;
    private final SecurityDailyBarMapper bars;

    public MarketDataImportService(SecurityMapper securities, MarketTradeCalendarMapper calendar,
                                   SecurityDailyBarMapper bars) {
        this.securities = securities;
        this.calendar = calendar;
        this.bars = bars;
    }

    public void importStockBasic(List<ClassifiedSecurity> records) {
        for (var record : records) {
            securities.upsert(MarketDataEntityMapping.toSecurity(record));
        }
    }

    public void importTradeCalendar(List<MarketCalendarDay> records) {
        for (var record : records) {
            calendar.upsert(MarketDataEntityMapping.toCalendar(record));
        }
    }

    public void importDaily(List<IdentifiedDailyBar> records) {
        for (var record : records) {
            var bar = MarketDataEntityMapping.toDailyBar(record.securityId(), record.tradingValues());
            bars.upsert(bar);
            if (bar.getIsSt() != null) {
                Status status = bar.getIsSt() == 1 ? Status.ST : Status.NORMAL;
                securities.updateStStatus(record.securityId(), status.name(), bar.getTradeDate());
            }
        }
    }
}
