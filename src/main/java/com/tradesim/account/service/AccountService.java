package com.tradesim.account.service;

import com.tradesim.account.dto.OpenAccountRequest;
import com.tradesim.account.vo.AccountInfoVO;
import com.tradesim.account.dto.UpdateAccountRequest;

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

    /**
     * 修改当前认证用户的证券账户名称。
     *
     * @param userId 服务端认证获取的用户ID
     * @param request 账户名称修改请求
     */
    void updateAccountName(
            Long userId,
            UpdateAccountRequest request
    );

    /**
     * 为当前认证用户申请销户。
     *
     * 已销户时重复调用正常返回成功。
     * 不删除账户历史记录。
     *
     * @param userId 服务端认证获取的用户ID
     */
    void closeAccount(Long userId);
}