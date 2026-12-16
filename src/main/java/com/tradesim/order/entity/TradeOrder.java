package com.tradesim.order.entity;

import lombok.Getter;
import lombok.Setter;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

@Getter
@Setter
public class TradeOrder {
    private Long id;
    private long accountId;
    private long securityId;
    private BigDecimal orderPrice;
    private int orderQuantity;
    private BigDecimal orderAmount;
    private BigDecimal estimatedFee;
    private BigDecimal frozenAmount;
    private String status;
    private String requestId;
    private String side;
    private LocalDate tradeDate;
    private LocalDate targetTradeDate;
    private LocalDateTime expireTime;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
    private LocalDateTime closeTime;
}
