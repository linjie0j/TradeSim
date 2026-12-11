package com.tradesim.market.sync.jsonl;

import java.time.LocalDate;

/** 校验已确认的字段约束。通过后仍需按完整的业务范围规则分类。 */
public final class StockBasicValidator {

    public void validateFields(StockBasicRecord record) {
        String name = record.name();
        if (name.isBlank() || name.codePointCount(0, name.length()) > 64) {
            throw new IllegalArgumentException("code_name 必须为非空且不超过 64 个字符");
        }
        LocalDate ipo = record.ipoDate();
        LocalDate out = record.outDate();
        if (ipo != null && out != null && out.isBefore(ipo)) {
            throw new IllegalArgumentException("outDate 早于 ipoDate");
        }
    }
}
