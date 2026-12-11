package com.tradesim.market.sync.jsonl;

import java.math.BigDecimal;
import java.time.LocalDate;

/** 每条源日线，保留包含停牌数据在内的源空值。 */
public record DailyBarRecord(
        LocalDate date, String code, BigDecimal open, BigDecimal high, BigDecimal low, BigDecimal close,
        BigDecimal preclose, BigDecimal volume, BigDecimal amount, String adjustflag, BigDecimal turn,
        String tradestatus, BigDecimal pctChg, BigDecimal peTTM, BigDecimal pbMRQ, BigDecimal psTTM,
        BigDecimal pcfNcfTTM, Boolean isST) {
}
