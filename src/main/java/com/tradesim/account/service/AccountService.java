package com.tradesim.account.service;

import com.tradesim.account.dto.OpenAccountRequest;
import com.tradesim.account.vo.AccountInfoVO;

/**
 * 模拟证券账户业务服务接口。
 */
public interface AccountService {

    /**
     * 为已认证用户申请模拟证券账户。
     *
     * @param userId 服务端身份认证获得的用户ID
     * @param request 开户请求
     */
    void openAccount(
            Long userId,
            OpenAccountRequest request
    );

    /**
     * 查询已认证用户的证券账户。
     *
     * @param userId 服务端身份认证获得的用户ID
     * @return 证券账户响应信息
     */
    AccountInfoVO getMyAccount(Long userId);
}