package com.tradesim.market.entity;

import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

@Getter
@Setter
@NoArgsConstructor
public class SecurityDailyBar {

    private Long securityId;
    private String adjustmentFlag;
    private LocalDate tradeDate;
    private BigDecimal openPrice;
    private BigDecimal highPrice;
    private BigDecimal lowPrice;
    private BigDecimal closePrice;
    private BigDecimal preClosePrice;
    private Long volume;
    private BigDecimal amount;
    private BigDecimal changePercent;
    private Integer tradeStatus;
    private Integer isSt;
    private String dataSource;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
}
