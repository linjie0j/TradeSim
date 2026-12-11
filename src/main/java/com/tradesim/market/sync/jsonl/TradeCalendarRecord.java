package com.tradesim.market.sync.jsonl;

import java.time.LocalDate;

public record TradeCalendarRecord(LocalDate calendarDate, boolean tradingDay) {
}
