package com.tradesim.user.dto;

import lombok.Getter;
import lombok.Setter;
import lombok.NoArgsConstructor;

/**
 * 用户登录请求 DTO。
 *
 * 用于接收客户端调用 POST /api/v1/auth/login 接口时
 * 提交的 JSON 请求数据。
 *
 * 该类只负责承载登录请求参数，不负责查询数据库、
 * 校验密码、检查账户状态或生成 JWT。
 * 上述业务逻辑由 Service 层及认证组件负责。
 *
 * 由于该类包含用户原始密码，因此不使用 Lombok 的
 * @Data 和 @ToString 注解，降低敏感信息泄露的风险。
 */
@Getter
@Setter
@NoArgsConstructor
public class LoginRequest {

    /**
     * 用户名。
     *
     * 登录时需要对用户名进行规范化处理：
     * 1. 去除首尾空白字符。
     * 2. 统一转换为小写。
     * 3. 按照接口契约检查用户名是否合法。
     *
     * 规范化后的用户名用于查询 sys_user 表，
     * 确保登录与注册采用一致的用户名处理规则。
     */
    private String username;

    /**
     * 用户输入的原始密码。
     *
     * 登录时不直接使用原始密码查询数据库，
     * 而是先根据用户名查询对应的用户记录，
     * 再通过 BCrypt 的 matches 方法，
     * 将原始密码与数据库中的密码哈希进行匹配。
     *
     * 注意事项：
     * 1. 不允许将原始密码保存到数据库。
     * 2. 不允许将原始密码输出到日志。
     * 3. 不对密码执行去除空白或大小写转换。
     * 4. 不将密码作为接口响应字段返回。
     */
    private String password;
}
