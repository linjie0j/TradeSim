package com.tradesim.market.entity;

import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.LocalDate;
import java.time.LocalDateTime;

@Getter
@Setter
@NoArgsConstructor
public class MarketSyncLog {

    private Long id;
    private String taskType;
    private String dataSource;
    private String triggerType;
    private LocalDate targetStartDate;
    private LocalDate targetEndDate;
    private String status;
    private Integer sourceRecordCount;
    private Integer importedCount;
    private Integer rejectedCount;
    private Integer filteredCount;
    private Integer processExitCode;
    private String errorSummary;
    private LocalDateTime startedAt;
    private LocalDateTime finishedAt;
}
