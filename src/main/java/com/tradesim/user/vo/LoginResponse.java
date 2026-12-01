
package com.tradesim.user.vo;

import lombok.Getter;
import lombok.AllArgsConstructor;

/**
 * 用户登录响应 VO。
 *
 * 用于封装用户登录成功后返回给客户端的认证信息，
 * 对应 POST /api/v1/auth/login 接口响应中的 data 部分。
 *
 * 该类仅负责承载登录成功后的响应数据，
 * 不负责用户身份验证、JWT 生成及 Token 校验。
 * 上述业务逻辑由 Service 层及 JWT 认证组件负责。
 *
 * 安全设计：
 * 1. 不包含用户原始密码或密码哈希。
 * 2. 不包含与登录响应无关的数据库字段。
 * 3. 不使用 @Data 或 @ToString 注解，
 *    避免 Token 被意外输出到日志中。
 * 4. 使用 final 修饰字段，避免响应对象创建后被修改。
 */
@Getter
@AllArgsConstructor
public class LoginResponse {

    /**
     * JWT 访问令牌。
     *
     * 用户身份验证成功后，由服务端 JWT 认证组件生成。
     *
     * 客户端后续访问需要身份认证的接口时，
     * 应通过 HTTP Authorization 请求头携带该令牌。
     *
     * 请求头格式：
     * Authorization: Bearer <accessToken>
     *
     * Token 属于敏感认证凭证，
     * 不允许将其输出到普通业务日志中。
     */
    private final String accessToken;

    /**
     * Token 类型。
     *
     * TradeSim v0.1.0 采用 Bearer Token 认证方式，
     * 因此该字段的值应为 Bearer。
     *
     * 客户端可以根据该字段与 accessToken
     * 构造后续请求的 Authorization 请求头。
     */
    private final String tokenType;

    /**
     * Token 有效期，单位为秒。
     *
     * TradeSim v0.1.0 默认有效期为 7200 秒，
     * 即 2 小时。
     *
     * 该字段表示 Token 签发时的有效时长，
     * 并非 Token 的过期时间戳。
     *
     * 实际数值应由 JWT 配置或认证组件提供，
     * 确保与 JWT 内部的过期时间保持一致。
     */
    private final Long expiresIn;
}
