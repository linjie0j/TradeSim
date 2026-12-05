package com.tradesim.user.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * 用户登录请求 DTO。
 *
 * 对应接口：POST /api/v1/auth/login
 *
 * 仅负责接收登录参数及基础非空校验。
 * 用户名规范化、密码安全校验和身份验证由 Service 层负责。
 *
 * 不使用 @Data 或 @ToString，避免原始密码被意外输出。
 */
@Getter
@Setter
@NoArgsConstructor
public class LoginRequest {

    /**
     * 用户名不能为空或纯空白。
     */
    @NotBlank
    private String username;

    /**
     * 用户输入的原始密码。
     *
     * 登录不重新执行注册密码强度规则。
     * 不允许 null 或空字符串，但保留所有原始空格。
     */
    @NotEmpty
    private String password;
}