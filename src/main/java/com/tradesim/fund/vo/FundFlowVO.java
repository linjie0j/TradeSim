package com.tradesim.fund.vo;

import com.fasterxml.jackson.annotation.JsonInclude;
import lombok.Getter;
import lombok.AllArgsConstructor;

/**
 * 模拟资金流水响应对象。
 *
 * 用于资金转入、资金转出、
 * 幂等请求重放及资金流水查询。
 */
@Getter
@AllArgsConstructor
public class FundFlowVO {

    // 资金流水ID
    private final String flowId;

    // 所属证券账户ID
    private final String accountId;

    // 流水类型：INIT、DEPOSIT、WITHDRAW
    private final String flowType;

    // 带符号的资金变动金额
    private final String amount;

    // 变动前可用余额
    private final String balanceBefore;

    // 变动后可用余额
    private final String balanceAfter;

    // 幂等请求标识
    private final String requestId;
    private final String orderId;
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private final String executionId;
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private final String settlementAmount;
    private final String frozenBefore;
    private final String frozenAfter;

    // 流水创建时间，ISO 8601格式
    private final String createTime;
}