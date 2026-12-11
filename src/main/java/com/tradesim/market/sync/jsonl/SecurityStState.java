package com.tradesim.market.sync.jsonl;

import java.time.LocalDate;

/** 单只证券的当前 ST 状态。调用方负责按证券键保存状态。 */
public record SecurityStState(Status status, LocalDate date) {

    public enum Status { UNKNOWN, NORMAL, ST }

    public static SecurityStState unknown() {
        return new SecurityStState(Status.UNKNOWN, null);
    }

    public SecurityStState after(RecordValidationResult<DailyBarValidator.TradingValues> daily) {
        if (daily.status() != ValidationStatus.VALID) {
            return this;
        }
        DailyBarRecord source = daily.record().source();
        if (source.isST() == null || (date != null && source.date().isBefore(date))) {
            return this;
        }
        return new SecurityStState(source.isST() ? Status.ST : Status.NORMAL, source.date());
    }
}
