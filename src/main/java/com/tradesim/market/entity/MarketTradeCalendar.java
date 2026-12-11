package com.tradesim.market.entity;

import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.LocalDate;
import java.time.LocalDateTime;

@Getter
@Setter
@NoArgsConstructor
public class MarketTradeCalendar {

    private String marketCode;
    private LocalDate calendarDate;
    private Integer isTradingDay;
    private String dataSource;
    private LocalDateTime lastSyncTime;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
}
