package com.tradesim.fund.entity;

import lombok.Getter;
import lombok.Setter;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 模拟资金账户实体类。
 * 对应数据库 fund_account 表。
 */
@Getter
@Setter
@NoArgsConstructor
public class FundAccount {

    // 证券账户ID，同时作为资金账户主键
    private Long accountId;

    // 可用资金余额
    private BigDecimal availableBalance;

    // 冻结资金余额
    private BigDecimal frozenBalance;

    // 资金账户初始化时间
    private LocalDateTime createTime;

    // 资金账户最后更新时间
    private LocalDateTime updateTime;
}