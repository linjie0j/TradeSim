package com.tradesim.market.sync.jsonl;

import java.time.LocalDate;
import java.util.Objects;

public final class TradeCalendarValidator {

    public static final String MARKET_CODE = "CN_A";

    private final LocalDate startDate;
    private final LocalDate endDate;

    public TradeCalendarValidator(String market, LocalDate startDate, LocalDate endDate) {
        if (!MARKET_CODE.equals(market)) {
            throw new IllegalArgumentException("market_code 仅支持 CN_A");
        }
        this.startDate = Objects.requireNonNull(startDate, "开始日期不能为空");
        this.endDate = Objects.requireNonNull(endDate, "结束日期不能为空");
        if (startDate.isAfter(endDate)) {
            throw new IllegalArgumentException("开始日期不能晚于结束日期");
        }
    }

    /** market_code 由采集任务提供，BaoStock 日历行仅包含日期和交易日标识。 */
    public RecordValidationResult<MarketCalendarDay> validate(JsonlRecordParser.Line<TradeCalendarRecord> line) {
        if (line.rejected()) {
            return RecordValidationResult.rejected(line.lineNumber(), line.error());
        }
        TradeCalendarRecord record = line.record();
        if (record.calendarDate().isBefore(startDate) || record.calendarDate().isAfter(endDate)) {
            return RecordValidationResult.rejected(line.lineNumber(), "calendar_date 超出采集日期范围");
        }
        return RecordValidationResult.valid(line.lineNumber(),
                new MarketCalendarDay(MARKET_CODE, record.calendarDate(), record.tradingDay()));
    }

    public record MarketCalendarDay(String marketCode, LocalDate calendarDate, boolean tradingDay) {
    }
}
