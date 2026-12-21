package com.tradesim.market.entity;

import com.tradesim.market.sync.jsonl.DailyBarValidator.TradingValues;
import com.tradesim.market.sync.jsonl.SecurityCodeClassifier.ClassifiedSecurity;
import com.tradesim.market.sync.jsonl.TradeCalendarValidator.MarketCalendarDay;

/** Maps validated BaoStock records to V4.1 persistence fields. */
public final class MarketDataEntityMapping {

    private static final String DATA_SOURCE = "BAOSTOCK";

    private MarketDataEntityMapping() {
    }

    public static Security toSecurity(ClassifiedSecurity value) {
        var security = new Security();
        security.setExchange(value.key().exchange().name());
        security.setCode(value.key().code());
        security.setName(value.source().name());
        security.setBoard(value.board().name());
        security.setSecurityType("STOCK");
        security.setListingStatus(value.listingStatus().name());
        security.setListDate(value.source().ipoDate());
        security.setDelistDate(value.source().outDate());
        security.setDataSource(DATA_SOURCE);
        return security;
    }

    public static SecurityDailyBar toDailyBar(long securityId, TradingValues value) {
        var source = value.source();
        var bar = new SecurityDailyBar();
        bar.setSecurityId(securityId);
        if (!"3".equals(source.adjustflag())) throw new IllegalArgumentException("adjustflag 须为 3");
        bar.setAdjustmentFlag(source.adjustflag());
        bar.setTradeDate(source.date());
        bar.setOpenPrice(source.open());
        bar.setHighPrice(source.high());
        bar.setLowPrice(source.low());
        bar.setClosePrice(source.close());
        bar.setPreClosePrice(source.preclose());
        bar.setVolume(value.volume());
        bar.setAmount(value.amount());
        bar.setChangePercent(source.pctChg());
        bar.setTradeStatus(value.tradeStatus());
        bar.setIsSt(source.isST() == null ? null : (source.isST() ? 1 : 0));
        bar.setDataSource(DATA_SOURCE);
        return bar;
    }

    public static MarketTradeCalendar toCalendar(MarketCalendarDay value) {
        var day = new MarketTradeCalendar();
        day.setMarketCode(value.marketCode());
        day.setCalendarDate(value.calendarDate());
        day.setIsTradingDay(value.tradingDay() ? 1 : 0);
        day.setDataSource(DATA_SOURCE);
        return day;
    }
}
