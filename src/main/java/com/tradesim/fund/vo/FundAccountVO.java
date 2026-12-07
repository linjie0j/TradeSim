package com.tradesim.fund.vo;

import lombok.Getter;
import lombok.AllArgsConstructor;

/**
 * 本人资金账户响应对象。
 * 用于向客户端返回资金余额信息。
 */
@Getter
@AllArgsConstructor
public class FundAccountVO {

    // 证券账户ID
    private final String accountId;

    // 可用资金
    private final String availableBalance;

    // 冻结资金
    private final String frozenBalance;

    // 总资金
    private final String totalBalance;
}