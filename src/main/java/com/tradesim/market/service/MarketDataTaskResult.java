package com.tradesim.market.service;

import java.util.ArrayList;
import java.util.List;

import static com.tradesim.market.service.ImportUnitResult.FailureStage;

public record MarketDataTaskResult(Long logId, Status status, long sourceRecordCount, long importedCount,
                                   long rejectedCount, long filteredCount, Integer processExitCode,
                                   String errorSummary, boolean logFinalized) {

    public enum Task { SECURITY_BASIC, TRADE_CALENDAR, DAILY_BAR }
    public enum Trigger { INITIAL, SCHEDULED, MANUAL }
    public enum Status { SUCCESS, PARTIAL, FAILED }

    public boolean skipped() {
        return logId == null;
    }

    static MarketDataTaskResult skipped(String reason) {
        return new MarketDataTaskResult(null, null, 0, 0, 0, 0, null, reason, false);
    }

    static MarketDataTaskResult summarize(long id, List<ImportUnitResult> units, String globalFailure) {
        long source = 0, imported = 0, rejected = 0, filtered = 0;
        int committed = 0;
        Integer firstNonzero = null;
        boolean allExitCodesKnown = !units.isEmpty();
        List<String> notes = new ArrayList<>();
        if (globalFailure != null) {
            notes.add(globalFailure);
        }
        for (var unit : units) {
            source += unit.sourceRecordCount();
            rejected += unit.rejectedCount();
            filtered += unit.filteredCount();
            if (unit.committed()) {
                committed++;
                imported += unit.importedCount();
            } else {
                notes.add(unitLabel(unit) + " " + failureLabel(unit.failureStage(), unit.pythonExitCode()));
            }
            Integer exitCode = unit.pythonExitCode();
            allExitCodesKnown &= exitCode != null;
            if (firstNonzero == null && exitCode != null && exitCode != 0) {
                firstNonzero = exitCode;
            }
        }
        if (rejected > 0) {
            notes.add("校验拒绝 " + rejected + " 条");
        }
        Status status = globalFailure != null || committed == 0 ? Status.FAILED
                : committed < units.size() || rejected > 0 ? Status.PARTIAL : Status.SUCCESS;
        Integer exit = firstNonzero;
        if (exit == null && allExitCodesKnown) {
            exit = units.get(0).pythonExitCode();
        }
        String summary = notes.isEmpty() ? null : String.join("；", notes);
        if (summary != null && summary.length() > 1000) {
            summary = summary.substring(0, 999) + "…";
        }
        return new MarketDataTaskResult(id, status, source, imported, rejected, filtered, exit, summary, true);
    }

    MarketDataTaskResult withoutFinalLog() {
        return new MarketDataTaskResult(logId, status, sourceRecordCount, importedCount, rejectedCount,
                filteredCount, processExitCode, errorSummary, false);
    }

    private static String unitLabel(ImportUnitResult unit) {
        if (unit.startDate() == null) {
            return "证券基础信息";
        }
        return unit.startDate().equals(unit.endDate()) ? unit.startDate().toString()
                : unit.startDate() + " 至 " + unit.endDate();
    }

    private static String failureLabel(FailureStage stage, Integer exit) {
        return switch (stage) {
            case COLLECTION -> exit != null && exit != 0 ? "Python 退出码 " + exit : "Python 启动或执行失败";
            case FILE -> "本次文件缺失、为空或读取失败";
            case INTERRUPTED -> "线程中断";
            case VALIDATION -> "文件级校验失败";
            case DATABASE -> "数据库读写或提交失败";
            case DATABASE_UNAVAILABLE -> "数据库连接不可用";
        };
    }
}
