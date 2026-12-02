
package com.tradesim.user.dto;

import jakarta.validation.constraints.NotBlank;

import lombok.Getter;
import lombok.Setter;
import lombok.NoArgsConstructor;

/**
 * 用户注册请求 DTO。
 *
 * 用于接收客户端调用 POST /api/v1/users 接口时
 * 提交的 JSON 请求数据。
 *
 * 该类仅负责承载注册请求参数和基础参数校验，
 * 不负责用户注册的业务逻辑，
 * 也不直接与数据库表进行映射。
 *
 * 出于安全考虑，只允许接收用户名和密码，
 * 不提供用户 ID、角色、账户状态等字段。
 */
@Getter
@Setter
@NoArgsConstructor
public class RegisterRequest {

    /**
     * 用户名。
     *
     * 基础校验：
     * 不允许为 null、空字符串或纯空白字符串。
     *
     * 业务规则：
     * 1. 去除首尾空白字符后进行校验。
     * 2. 长度必须为 4～20 个字符。
     * 3. 仅允许 ASCII 字母、数字和下划线。
     * 4. 统一转换为小写后进行查询和存储。
     *
     * 用户名规范化及复杂规则由 Service 层负责。
     */
    @NotBlank
    private String username;

    /**
     * 用户输入的原始密码。
     *
     * 基础校验：
     * 不允许为 null、空字符串或纯空白字符串。
     *
     * 业务规则由 Service 层负责：
     * 1. Unicode 码点数量为 8～64。
     * 2. 至少包含一个 ASCII 字母和一个数字。
     * 3. UTF-8 编码长度不得超过 72 字节。
     * 4. 禁止 NUL 字符及非法 Unicode 编码。
     *
     * 密码不应执行 trim、大小写转换等操作，
     * 必须保留用户输入的原始内容。
     */
    @NotBlank
    private String password;
}
