package com.tradesim.user.vo;

import lombok.Getter;
import lombok.AllArgsConstructor;

import java.time.OffsetDateTime;

/**
 * 当前用户信息响应 VO。
 *
 * 用于封装 GET /api/v1/users/me 接口返回的用户信息，
 * 对应 Result 统一响应对象中的 data 部分。
 *
 * 该类与数据库实体 SysUser 相互独立，
 * 仅包含 API 接口契约允许对客户端公开的字段。
 *
 * 设计目的：
 * 1. 避免直接暴露数据库实体及内部字段。
 * 2. 防止用户密码哈希等敏感数据泄露。
 * 3. 统一 API 对外的数据类型及时间表示方式。
 * 4. 使用不可变字段，避免响应对象创建后被意外修改。
 *
 * Entity 到 VO 的转换由后续 Service 层负责，
 * 本类不负责数据库查询、身份认证及业务逻辑处理。
 */
@Getter
@AllArgsConstructor
public class UserInfoVO {

    /**
     * 用户唯一标识。
     *
     * 数据库使用 BIGINT 类型，Java 实体使用 Long 类型，
     * 但 API 对外统一使用 String 类型返回用户 ID。
     *
     * 这样可以避免未来 ID 数值过大时，
     * JavaScript Number 类型无法精确表示整数的问题。
     *
     * 该字段由 Service 层根据 SysUser.id 转换得到。
     */
    private final String id;

    /**
     * 用户名。
     *
     * 返回数据库中已经完成规范化处理的用户名，
     * 即去除首尾空白并统一转换为小写后的用户名。
     */
    private final String username;

    /**
     * 用户角色。
     *
     * 当前版本支持：
     * USER  - 普通用户
     * ADMIN - 管理员
     *
     * 该字段用于向客户端展示当前用户的角色信息，
     * 不作为客户端自行决定服务端访问权限的依据。
     *
     * 实际权限判断必须由服务端认证及授权组件完成。
     */
    private final String role;

    /**
     * 用户账户状态。
     *
     * 当前版本支持：
     * ACTIVE   - 正常状态
     * DISABLED - 禁用状态
     *
     * 当前用户信息接口属于受保护接口，
     * 禁用账户应在认证或业务检查阶段被拒绝访问。
     */
    private final String status;

    /**
     * 用户账户创建时间。
     *
     * 数据库使用 DATETIME 类型存储创建时间，
     * SysUser 实体中使用 LocalDateTime 类型承载。
     *
     * 对外响应使用 OffsetDateTime 类型，
     * 用于表示包含 UTC 偏移量的日期和时间。
     *
     * API 响应格式示例：
     * 2026-12-01T19:40:00+08:00
     *
     * Service 层需要根据统一的数据库时间存储约定，
     * 将 LocalDateTime 转换为 OffsetDateTime。
     *
     * 具体时区配置及 JSON 序列化格式将在后续
     * 当前用户信息接口开发阶段统一实现并测试。
     */
    private final OffsetDateTime createTime;
}
