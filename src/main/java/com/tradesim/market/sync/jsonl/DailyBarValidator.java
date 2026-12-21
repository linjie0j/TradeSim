package com.tradesim.market.sync.jsonl;

import java.math.BigDecimal;

public final class DailyBarValidator {

    /** 校验 V4.1 日线数值约束。证券是否属于支持范围由业务分类决定。 */
    public TradingValues normalize(DailyBarRecord record) {
        if (!"3".equals(record.adjustflag())) throw new IllegalArgumentException("adjustflag 须为 3");
        BigDecimal open = price(record.open(), "open", false);
        BigDecimal high = price(record.high(), "high", false);
        BigDecimal low = price(record.low(), "low", false);
        BigDecimal close = price(record.close(), "close", false);
        price(record.preclose(), "preclose", true);
        if (high.compareTo(low) < 0 || high.compareTo(open) < 0 || high.compareTo(close) < 0
                || low.compareTo(open) > 0 || low.compareTo(close) > 0) {
            throw new IllegalArgumentException("OHLC 价格关系不合法");
        }

        int status = switch (record.tradestatus()) {
            case "0" -> 0;
            case "1" -> 1;
            default -> throw new IllegalArgumentException("tradestatus 须为 0 或 1");
        };
        BigDecimal volume = record.volume();
        BigDecimal amount = record.amount();
        if (status == 0 && volume == null && amount == null) {
            volume = BigDecimal.ZERO;
            amount = BigDecimal.ZERO;
        }
        if (volume == null || amount == null) {
            throw new IllegalArgumentException("volume 和 amount 的空值与交易状态不符");
        }
        long shares;
        try {
            shares = volume.longValueExact();
        } catch (ArithmeticException error) {
            throw new IllegalArgumentException("volume 须为 BIGINT 范围内的整数股数", error);
        }
        if (shares < 0 || amount.signum() < 0) {
            throw new IllegalArgumentException("volume 和 amount 须为非负数");
        }
        checkDecimal(amount, "amount", 20, 4);
        if (record.pctChg() != null) {
            checkDecimal(record.pctChg(), "pctChg", 10, 6);
        }
        return new TradingValues(record, shares, amount, status);
    }

    private static BigDecimal price(BigDecimal value, String field, boolean nullable) {
        if (nullable && value == null) {
            return null;
        }
        if (value == null || value.signum() <= 0) {
            throw new IllegalArgumentException(field + " 须大于 0");
        }
        checkDecimal(value, field, 12, 4);
        return value;
    }

    private static void checkDecimal(BigDecimal value, String field, int precision, int scale) {
        long integerDigits = (long) value.precision() - value.scale();
        if (value.scale() > scale || (value.signum() != 0 && integerDigits > precision - scale)) {
            throw new IllegalArgumentException(field + " 超出 DECIMAL(" + precision + "," + scale + ") 范围");
        }
    }

    /** 附带源行，规范化处理只覆盖入库候选的成交量和成交额。 */
    public record TradingValues(DailyBarRecord source, long volume, BigDecimal amount, int tradeStatus) {
    }
}
