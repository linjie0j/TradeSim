package com.tradesim.market.service;

import com.tradesim.market.entity.MarketSyncLog;
import com.tradesim.market.mapper.MarketSyncLogMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;

import static org.springframework.transaction.TransactionDefinition.PROPAGATION_REQUIRES_NEW;

@Service
public class MarketSyncLogService {

    private final MarketSyncLogMapper mapper;
    private final TransactionTemplate transaction;

    public MarketSyncLogService(MarketSyncLogMapper mapper, PlatformTransactionManager manager) {
        this.mapper = mapper;
        this.transaction = new TransactionTemplate(manager);
        this.transaction.setPropagationBehavior(PROPAGATION_REQUIRES_NEW);
    }

    public long start(MarketDataTaskResult.Task task, MarketDataTaskResult.Trigger trigger,
                      LocalDate start, LocalDate end) {
        var log = new MarketSyncLog();
        log.setTaskType(task.name());
        log.setTriggerType(trigger.name());
        log.setDataSource("BAOSTOCK");
        log.setTargetStartDate(start);
        log.setTargetEndDate(end);
        return transaction.execute(status -> {
            if (mapper.insertRunning(log) != 1 || log.getId() == null) {
                throw new IllegalStateException("未能创建 RUNNING 同步日志");
            }
            return log.getId();
        });
    }

    public void finish(MarketDataTaskResult result) {
        transaction.executeWithoutResult(status -> {
            var log = mapper.findById(result.logId());
            if (log == null || !"RUNNING".equals(log.getStatus())) {
                throw new IllegalStateException("同步日志已不存在或已结束");
            }
            log.setSourceRecordCount(Math.toIntExact(result.sourceRecordCount()));
            log.setImportedCount(Math.toIntExact(result.importedCount()));
            log.setRejectedCount(Math.toIntExact(result.rejectedCount()));
            log.setFilteredCount(Math.toIntExact(result.filteredCount()));
            log.setProcessExitCode(result.processExitCode());
            log.setErrorSummary(result.errorSummary());
            mapper.updateResult(log);
            var now = LocalDateTime.now(ZoneId.of("Asia/Shanghai"));
            var finished = now.isBefore(log.getStartedAt()) ? log.getStartedAt() : now;
            if (mapper.finish(result.logId(), result.status().name(), finished) != 1) {
                throw new IllegalStateException("未能更新同步日志终态");
            }
        });
    }
}
