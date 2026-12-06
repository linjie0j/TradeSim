package com.tradesim.account.dto;

import jakarta.validation.constraints.NotBlank;

import lombok.Getter;
import lombok.Setter;
import lombok.NoArgsConstructor;

/**
 * 模拟证券账户开户请求 DTO。
 *
 * 客户端只允许提供账户名称。
 * 用户ID来自服务端 Session，
 * 账户状态及其他字段由后端决定。
 */
@Getter
@Setter
@NoArgsConstructor
public class OpenAccountRequest {

    /**
     * 模拟证券账户名称。
     *
     * 基础校验：不能为空或纯空白。
     * Service 层负责去除首尾空白及长度校验。
     */
    @NotBlank
    private String accountName;
}