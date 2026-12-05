package com.tradesim.exception;

import com.tradesim.enums.ErrorCode;
import com.tradesim.pojo.Result;

import jakarta.validation.ConstraintViolationException;

import lombok.extern.slf4j.Slf4j;

import org.springframework.core.NestedRuntimeException;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.TransientDataAccessException;

import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;

import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.HttpRequestMethodNotSupportedException;

import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingServletRequestParameterException;

import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

import org.springframework.web.servlet.NoHandlerFoundException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

import org.springframework.transaction.CannotCreateTransactionException;

import tools.jackson.databind.exc.UnrecognizedPropertyException;

import java.sql.SQLNonTransientConnectionException;
import java.sql.SQLTransientConnectionException;

/**
 * TradeSim 全局异常处理器。
 *
 * 统一处理 Spring MVC 请求过程中产生的异常，
 * 将异常转换为符合 TradeSim API 契约的 HTTP 响应。
 *
 * Service 层不直接返回 Result，也不负责处理 HTTP 状态码。
 */
@Slf4j
@RestControllerAdvice
public class GlobalExceptionHandler {

    /**
     * 处理自定义业务异常。
     *
     * 根据 BusinessException 携带的 ErrorCode，
     * 获取对应的业务错误码、提示信息和 HTTP 状态码。
     */
    @ExceptionHandler(BusinessException.class)
    public ResponseEntity<Result<Void>> handleBusinessException(
            BusinessException exception) {

        return buildResponse(exception.getErrorCode());
    }

    /**
     * 处理 Bean Validation 参数校验异常。
     *
     * 不向客户端返回具体字段错误详情，
     * 统一按照 API 契约返回 1001。
     */
    @ExceptionHandler({
            MethodArgumentNotValidException.class,
            HandlerMethodValidationException.class,
            ConstraintViolationException.class,
            MissingServletRequestParameterException.class,
            MethodArgumentTypeMismatchException.class
    })
    public ResponseEntity<Result<Void>> handleValidationException(
            Exception exception) {

        return buildResponse(ErrorCode.VALIDATION_FAILED);
    }

    /**
     * 处理 JSON 请求体解析异常。
     *
     * 具体区分：
     *
     * 1. 空请求体：1001。
     * 2. 未知 JSON 字段：1001。
     * 3. JSON 语法错误：1002。
     * 4. JSON 字段类型错误：1002。
     *
     * 注意：异常内部信息仅用于服务端判断，
     * 不直接返回给客户端。
     */
    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<Result<Void>> handleJsonException(
            HttpMessageNotReadableException exception) {

        // 未知字段属于请求参数不符合接口约定。
        if (containsCause(
                exception,
                UnrecognizedPropertyException.class
        )) {
            return buildResponse(ErrorCode.VALIDATION_FAILED);
        }

        // 没有底层解析异常时，按照必需请求体缺失处理。
        if (exception.getCause() == null) {
            return buildResponse(ErrorCode.VALIDATION_FAILED);
        }

        // 其他 JSON 解析及数据类型映射错误。
        return buildResponse(ErrorCode.INVALID_JSON);
    }

    /**
     * 处理不支持的请求媒体类型。
     *
     * 例如：接口要求 application/json，
     * 客户端却发送 text/plain。
     */
    @ExceptionHandler(HttpMediaTypeNotSupportedException.class)
    public ResponseEntity<Result<Void>> handleUnsupportedMediaType(
            HttpMediaTypeNotSupportedException exception) {

        return buildResponse(ErrorCode.UNSUPPORTED_MEDIA_TYPE);
    }

    /**
     * 处理不支持的 HTTP 请求方法。
     *
     * 同时保留 Spring 提供的 Allow 响应头，
     * 告知客户端该资源实际支持哪些请求方法。
     */
    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    public ResponseEntity<Result<Void>> handleMethodNotAllowed(
            HttpRequestMethodNotSupportedException exception) {

        HttpHeaders headers = new HttpHeaders();

        if (exception.getSupportedHttpMethods() != null) {
            headers.setAllow(exception.getSupportedHttpMethods());
        }

        return buildResponse(
                ErrorCode.METHOD_NOT_ALLOWED,
                headers
        );
    }

    /**
     * 处理请求路径不存在。
     *
     * 兼容 Spring MVC 的资源未找到和 Handler 未找到异常。
     */
    @ExceptionHandler({
            NoResourceFoundException.class,
            NoHandlerFoundException.class
    })
    public ResponseEntity<Result<Void>> handleResourceNotFound(
            Exception exception) {

        return buildResponse(ErrorCode.RESOURCE_NOT_FOUND);
    }

    /**
     * 将已识别的数据库资源故障映射为 503，其余数据库异常返回 500。
     */
    @ExceptionHandler({DataAccessException.class, CannotCreateTransactionException.class})
    public ResponseEntity<Result<Void>> handleDatabaseException(NestedRuntimeException exception) {
        // MyBatis 查询和事务开启都可能包装连接故障，按异常链判断。
        boolean unavailable = exception.contains(DataAccessResourceFailureException.class)
                || exception.contains(TransientDataAccessException.class)
                || exception.contains(SQLTransientConnectionException.class)
                || exception.contains(SQLNonTransientConnectionException.class);
        ErrorCode errorCode = unavailable ? ErrorCode.SERVICE_UNAVAILABLE : ErrorCode.INTERNAL_SERVER_ERROR;

        // JDBC 异常原文可能包含 SQL、参数或连接信息，只记录诊断类型。
        log.error("数据库操作失败，业务码={}，异常类型={}，根因类型={}",
                errorCode.getCode(), exception.getClass().getSimpleName(),
                exception.getMostSpecificCause().getClass().getSimpleName());
        return buildResponse(errorCode);
    }

    /**
     * 处理其他未预期系统异常。
     *
     * 服务端记录完整异常信息用于排查，
     * 客户端只接收统一的系统内部错误响应。
     */
    @ExceptionHandler(Exception.class)
    public ResponseEntity<Result<Void>> handleSystemException(
            Exception exception) {

        log.error("系统发生未预期异常", exception);

        return buildResponse(ErrorCode.INTERNAL_SERVER_ERROR);
    }

    /**
     * 构建统一错误响应。
     *
     * 默认创建响应头，并统一设置禁止缓存策略。
     */
    private ResponseEntity<Result<Void>> buildResponse(
            ErrorCode errorCode) {

        return buildResponse(errorCode, new HttpHeaders());
    }

    /**
     * 构建包含自定义响应头的统一错误响应。
     *
     * @param errorCode 业务错误类型
     * @param headers HTTP 响应头
     */
    /**
     * 根据统一错误码及指定响应头构建错误响应。
     *
     * 所有错误响应禁止缓存。
     * HTTP 401 使用 v0.1.0 Session 身份认证约定。
     */
    private ResponseEntity<Result<Void>> buildResponse(
            ErrorCode errorCode,
            HttpHeaders headers) {

        // 所有统一错误响应禁止缓存。
        headers.setCacheControl(CacheControl.noStore());

        // 为身份认证失败补充 Session challenge。
        if (errorCode.getHttpStatus() == 401) {

            headers.set(
                    HttpHeaders.WWW_AUTHENTICATE,
                    "Session realm=\"TradeSim\""
            );
        }

        return ResponseEntity
                .status(errorCode.getHttpStatus())
                .headers(headers)
                .body(
                        Result.<Void>error(
                                errorCode.getCode(),
                                errorCode.getMessage()
                        )
                );
    }

    /**
     * 检查异常链中是否包含指定类型的异常。
     *
     * Jackson 异常可能被 Spring 包装，
     * 因此不能只检查最外层异常。
     *
     * @param exception 原始异常
     * @param targetType 需要查找的异常类型
     * @return 是否存在指定异常
     */
    private boolean containsCause(
            Throwable exception,
            Class<? extends Throwable> targetType) {

        Throwable current = exception;

        while (current != null) {

            if (targetType.isInstance(current)) {
                return true;
            }

            current = current.getCause();
        }

        return false;
    }
}
