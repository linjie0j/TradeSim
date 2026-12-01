package com.tradesim.pojo;

import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Getter;

/**
 * 统一接口响应结果
 *
 * @param <T> 业务数据类型
 */
@Getter
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class Result<T> {

    private final Integer code;
    private final String message;
    private final T data;

    /**
     * 成功响应（无数据）
     */
    public static Result<Void> success() {
        return new Result<>(0, "success", null);
    }

    /**
     * 成功响应（有数据）
     */
    public static <T> Result<T> success(T data) {
        return new Result<>(0, "success", data);
    }

    /**
     * 失败响应
     */
    public static <T> Result<T> error(Integer code, String message) {
        return new Result<>(code, message, null);
    }
}