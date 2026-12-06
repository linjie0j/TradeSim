package com.tradesim.account.dto;

import jakarta.validation.constraints.NotBlank;
import lombok.Getter;
import lombok.Setter;
import lombok.NoArgsConstructor;

/**
 * 模拟证券账户名称修改请求 DTO。
 *
 * 客户端只能提供新的账户名称。
 * 账户身份及状态由服务端确定。
 */
@Getter
@Setter
@NoArgsConstructor
public class UpdateAccountRequest {

    /**
     * 新的证券账户名称。
     * Service 层负责规范化及长度校验。
     */
    @NotBlank
    private String accountName;
}