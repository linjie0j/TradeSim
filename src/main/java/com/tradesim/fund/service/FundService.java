package com.tradesim.fund.service;

import com.tradesim.fund.vo.FundAccountVO;
import com.tradesim.fund.vo.FundFlowVO;
import com.tradesim.fund.vo.FundFlowPageVO;

/**
 * 模拟资金业务服务接口。
 */
public interface FundService {

    /**
     * F001：初始化模拟资金。
     */
    void initializeFunds(Long userId);

    /**
     * F002：查询本人资金余额。
     */
    FundAccountVO getMyFunds(Long userId);

    /**
     * F003：模拟资金转入。
     */
    FundFlowVO deposit(
            Long userId,
            String amount,
            String requestId
    );

    /**
     * F004：模拟资金转出。
     */
    FundFlowVO withdraw(
            Long userId,
            String amount,
            String requestId
    );

    /**
     * F005：分页查询本人资金流水。
     */
    FundFlowPageVO getMyFundFlows(
            Long userId,
            int page,
            int pageSize
    );
}