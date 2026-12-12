package com.tradesim.enums;

import lombok.AllArgsConstructor;
import lombok.Getter;

/**
 * TradeSim 统一业务错误码
 *
 * 错误码及响应信息遵循项目 API 接口规范。
 * 新增或修改错误码时，需要同步维护接口文档。
 */
@Getter
@AllArgsConstructor
public enum ErrorCode {

    // 请求参数相关错误
    VALIDATION_FAILED(1001, 400, "参数校验失败"),
    INVALID_JSON(1002, 400, "JSON 格式错误"),

    // 模拟证券账户相关错误
    ACCOUNT_ALREADY_EXISTS(2001, 409, "模拟证券账户已存在"),
    ACCOUNT_NOT_FOUND(2002, 404, "模拟证券账户不存在"),
    ACCOUNT_CLOSED(2003, 409, "模拟证券账户已销户"),

    // 模拟资金账户相关错误
    FUND_ACCOUNT_NOT_INITIALIZED(
            2004, 409, "资金账户尚未初始化"
    ),
    INSUFFICIENT_BALANCE(
            2005, 409, "可用资金不足"
    ),
    IDEMPOTENCY_CONFLICT(
            2006, 409, "幂等请求内容不一致"
    ),
    ACCOUNT_HAS_FUNDS(
            2007, 409, "账户存在资金，无法销户"
    ),
    FUND_BALANCE_LIMIT_EXCEEDED(
            2008, 409, "资金余额超过上限"
    ),

    // 证券与行情查询相关错误
    INVALID_SECURITY_ID(3001, 400, "证券 ID 无效"),
    SECURITY_NOT_FOUND(3002, 404, "证券不存在"),
    DAILY_BAR_NOT_FOUND(3003, 404, "证券日线不存在"),
    INVALID_MARKET_DATE(3004, 400, "行情日期格式无效"),
    INVALID_MARKET_DATE_RANGE(3005, 400, "开始日期不能晚于结束日期"),
    INVALID_SECURITY_PAGINATION(3006, 400, "证券分页参数无效"),
    MARKET_DATE_RANGE_TOO_WIDE(3007, 400, "行情查询范围不能超过 366 个自然日"),
    INVALID_SECURITY_FILTER(3008, 400, "证券筛选参数无效"),

    SECURITY_NOT_ELIGIBLE(3009, 409, "该证券当前不可加入自选"),

    // 用户与权限相关错误
    USERNAME_ALREADY_EXISTS(1003, 409, "用户名已存在"),
    INVALID_CREDENTIALS(1004, 401, "用户名或密码错误"),
    USER_DISABLED(1005, 403, "用户已停用"),
    TOKEN_MISSING(1006, 401, "未提供登录凭证"),
    TOKEN_INVALID(1007, 401, "登录凭证无效或过期"),
    ACCESS_DENIED(1008, 403, "权限不足"),

    CURRENT_PASSWORD_INCORRECT(1013, 400, "当前密码不正确"),

    // 公共请求相关错误
    RESOURCE_NOT_FOUND(1009, 404, "资源不存在"),
    METHOD_NOT_ALLOWED(1010, 405, "请求方法不支持"),
    UNSUPPORTED_MEDIA_TYPE(1011, 415, "请求媒体类型不支持"),
    TOO_MANY_REQUESTS(1012, 429, "请求过于频繁"),

    // 系统相关错误
    SERVICE_UNAVAILABLE(1098, 503, "服务暂不可用"),
    INTERNAL_SERVER_ERROR(1099, 500, "系统内部错误");



    /**
     * 业务错误码
     */
    private final int code;

    /**
     * 对应的 HTTP 状态码
     */
    private final int httpStatus;

    /**
     * 对客户端公开的错误提示
     */
    private final String message;
}
