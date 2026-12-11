package com.tradesim.market.sync.jsonl;

public record RecordValidationResult<T>(long lineNumber, ValidationStatus status, T record, String reason) {

    public static <T> RecordValidationResult<T> valid(long line, T record) {
        return new RecordValidationResult<>(line, ValidationStatus.VALID, record, null);
    }

    public static <T> RecordValidationResult<T> rejected(long line, String reason) {
        return new RecordValidationResult<>(line, ValidationStatus.REJECTED, null, reason);
    }

    public static <T> RecordValidationResult<T> filtered(long line, String reason) {
        return new RecordValidationResult<>(line, ValidationStatus.FILTERED, null, reason);
    }
}
