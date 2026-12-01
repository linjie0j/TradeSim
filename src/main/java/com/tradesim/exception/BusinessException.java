package com.tradesim.exception;

import com.tradesim.enums.ErrorCode;
import lombok.Getter;

/**
 * 自定义业务异常
 *
 * 用于在业务逻辑执行失败时抛出异常，
 * 由统一异常处理组件转换为标准接口响应。
 */
@Getter
public class BusinessException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    /**
     * 统一业务错误类型
     */
    private final ErrorCode errorCode;

    /**
     * 根据业务错误类型创建异常
     *
     * @param errorCode 业务错误类型
     */
    public BusinessException(ErrorCode errorCode) {
        super(errorCode.getMessage());
        this.errorCode = errorCode;
    }

    /**
     * 根据业务错误类型及原始异常创建业务异常
     *
     * @param errorCode 业务错误类型
     * @param cause 原始异常
     */
    public BusinessException(ErrorCode errorCode, Throwable cause) {
        super(errorCode.getMessage(), cause);
        this.errorCode = errorCode;
    }

    /**
     * 获取业务错误码
     */
    public int getCode() {
        return errorCode.getCode();
    }

    /**
     * 获取对应的 HTTP 状态码
     */
    public int getHttpStatus() {
        return errorCode.getHttpStatus();
    }
}