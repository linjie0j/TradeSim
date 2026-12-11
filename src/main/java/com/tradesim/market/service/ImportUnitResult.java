package com.tradesim.market.service;

import java.nio.file.Path;
import java.time.LocalDate;

public record ImportUnitResult(
        TaskType taskType, LocalDate startDate, LocalDate endDate, boolean committed,
        long sourceRecordCount, long importedCount, long rejectedCount, long filteredCount,
        FailureStage failureStage, String errorSummary, Integer pythonExitCode, Path processLogFile) {

    public enum TaskType { STOCK_BASIC, TRADE_CALENDAR, DAILY }

    public enum FailureStage { COLLECTION, FILE, INTERRUPTED, VALIDATION, DATABASE, DATABASE_UNAVAILABLE }
}
