package com.tradesim.fund.vo;

import lombok.Getter;
import lombok.AllArgsConstructor;

import java.util.List;

/**
 * 本人资金流水分页响应对象。
 *
 * 对外提供统一分页结构，
 * 不直接暴露PageHelper内部对象。
 */
@Getter
@AllArgsConstructor
public class FundFlowPageVO {

    // 符合查询条件的流水总数
    private final long total;

    // 当前请求页码
    private final int page;

    // 每页记录数
    private final int pageSize;

    // 当前页资金流水
    private final List<FundFlowVO> records;
}