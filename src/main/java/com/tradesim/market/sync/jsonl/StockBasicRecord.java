package com.tradesim.market.sync.jsonl;

import java.time.LocalDate;

/** BaoStock 基础信息，保留源证券代码和类型。 */
public record StockBasicRecord(String code, String name, LocalDate ipoDate, LocalDate outDate,
                               String type, String status) {
}
