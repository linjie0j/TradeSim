package com.tradesim.user.dto;

import lombok.Getter;
import lombok.Setter;
import lombok.NoArgsConstructor;

/**
 * 用户注册请求 DTO。
 *
 * 用于接收客户端调用 POST /api/v1/users 接口时
 * 提交的 JSON 请求数据。
 *
 * 该类仅负责承载注册请求参数，不负责用户注册的业务逻辑，
 * 也不直接与数据库表进行映射。
 *
 * 出于安全考虑，只允许接收用户名和密码，
 * 不提供用户 ID、角色、账户状态等字段，
 * 避免客户端控制应当由服务端管理的数据。
 */
@Getter
@Setter
@NoArgsConstructor
public class RegisterRequest {

    /**
     * 用户名。
     *
     * 业务规则：
     * 1. 去除首尾空白字符后进行校验。
     * 2. 长度必须为 4～20 个字符。
     * 3. 仅允许 ASCII 字母、数字和下划线。
     * 4. 统一转换为小写后进行查询和存储。
     *
     * 用户名规范化及参数校验将在后续业务开发中实现。
     */
    private String username;

    /**
     * 用户输入的原始密码。
     *
     * 该字段仅用于接收注册请求中的密码，
     * 不允许直接存入数据库，也不允许输出到日志中。
     *
     * 密码不应执行去除空白、大小写转换等操作，
     * 避免改变用户实际输入的密码。
     *
     * Service 层完成密码合法性校验后，
     * 使用 BCrypt 生成密码哈希，
     * 再将哈希值赋给 SysUser.passwordHash 字段。
     */
    private String password;
}
