package com.tradesim.fund.service;

import com.tradesim.fund.vo.FundAccountVO;

/**
 * 模拟资金账户业务服务接口。
 */
public interface FundService {

    /**
     * 初始化当前用户的模拟资金。
     *
     * 正常账户重复初始化时幂等成功。
     *
     * @param userId 服务端认证获得的用户ID
     */
    void initializeFunds(Long userId);

    /**
     * 查询当前用户的资金余额。
     *
     * @param userId 服务端认证获得的用户ID
     * @return 资金账户响应对象
     */
    FundAccountVO getMyFunds(Long userId);
}