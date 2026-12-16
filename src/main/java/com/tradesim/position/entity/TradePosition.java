package com.tradesim.position.entity;

import lombok.Getter;
import lombok.Setter;
import java.math.BigDecimal;
import java.time.LocalDateTime;

@Getter @Setter
public class TradePosition {
    private Long id;
    private Long accountId;
    private Long securityId;
    private long totalQuantity;
    private long availableQuantity;
    private long frozenQuantity;
    private long t1LockedQuantity;
    private BigDecimal costAmount;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
}
