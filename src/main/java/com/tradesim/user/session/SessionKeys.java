package com.tradesim.user.session;

/**
 * 用户模块 Session 属性名。
 *
 * 登录接口与当前用户查询接口使用统一的属性名称，
 * 避免不同 Controller 使用不一致的字符串。
 */
public final class SessionKeys {

    /**
     * 当前登录用户 ID。
     *
     * 对应的属性值必须为 Long 类型。
     */
    public static final String USER_ID = "LOGIN_USER_ID";

    /**
     * 常量类不需要创建实例。
     */
    private SessionKeys() {
    }
}