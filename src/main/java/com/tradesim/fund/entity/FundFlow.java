package com.tradesim.fund.entity;

import lombok.Getter;
import lombok.Setter;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 模拟资金流水实体类。
 * 对应数据库 fund_flow 表。
 */
@Getter
@Setter
@NoArgsConstructor
public class FundFlow {

    // 资金流水ID
    private Long id;

    // 所属资金账户ID
    private Long accountId;
    private LocalDateTime accountingEventAt;

    // 流水类型：INIT、DEPOSIT、WITHDRAW
    private String flowType;

    // 资金变动金额，增加为正，减少为负
    private BigDecimal amount;

    // 变动前可用资金余额
    private BigDecimal balanceBefore;

    // 变动后可用资金余额
    private BigDecimal balanceAfter;

    // 业务幂等键
    private String requestId;
    private Long orderId;
    private Long executionId;
    private BigDecimal settlementAmount = BigDecimal.ZERO;
    private BigDecimal frozenBefore;
    private BigDecimal frozenAfter;

    // 流水创建时间
    private LocalDateTime createTime;
}