package com.tradesim.exception;

import com.tradesim.enums.ErrorCode;
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 公共业务异常及错误码单元测试
 */
class BusinessExceptionTest {

    /**
     * 验证注册参数校验异常
     */
    @Test
    void testValidationFailed() {
        BusinessException exception =
                new BusinessException(ErrorCode.VALIDATION_FAILED);

        assertEquals(1001, exception.getCode());
        assertEquals(400, exception.getHttpStatus());
        assertEquals("参数校验失败", exception.getMessage());
    }

    /**
     * 验证用户名重复异常
     */
    @Test
    void testUsernameAlreadyExists() {
        BusinessException exception =
                new BusinessException(ErrorCode.USERNAME_ALREADY_EXISTS);

        assertEquals(1003, exception.getCode());
        assertEquals(409, exception.getHttpStatus());
        assertEquals("用户名已存在", exception.getMessage());
        assertEquals(
                ErrorCode.USERNAME_ALREADY_EXISTS,
                exception.getErrorCode()
        );
    }

    /**
     * 验证系统内部异常
     */
    @Test
    void testInternalServerError() {
        BusinessException exception =
                new BusinessException(ErrorCode.INTERNAL_SERVER_ERROR);

        assertEquals(1099, exception.getCode());
        assertEquals(500, exception.getHttpStatus());
        assertEquals("系统内部错误", exception.getMessage());
    }

    /**
     * 验证业务异常能够正常抛出和捕获
     */
    @Test
    void testThrowBusinessException() {
        BusinessException exception = assertThrows(
                BusinessException.class,
                () -> {
                    throw new BusinessException(
                            ErrorCode.USERNAME_ALREADY_EXISTS
                    );
                }
        );

        assertEquals(1003, exception.getCode());
    }

    /**
     * 验证原始异常能够被保留，
     * 且公开错误提示不包含底层异常信息
     */
    @Test
    void testExceptionCause() {
        RuntimeException cause =
                new RuntimeException("模拟底层数据库异常");

        BusinessException exception =
                new BusinessException(
                        ErrorCode.INTERNAL_SERVER_ERROR,
                        cause
                );

        assertSame(cause, exception.getCause());
        assertEquals("系统内部错误", exception.getMessage());
        assertEquals(1099, exception.getCode());
    }

    /**
     * 验证所有业务错误码唯一且合法
     */
    @Test
    void testErrorCodeUniqueness() {
        Set<Integer> codes = new HashSet<>();

        for (ErrorCode errorCode : ErrorCode.values()) {
            assertTrue(
                    codes.add(errorCode.getCode()),
                    "存在重复错误码：" + errorCode.getCode()
            );

            assertTrue(errorCode.getCode() > 0);

            assertTrue(
                    errorCode.getHttpStatus() >= 400
                            && errorCode.getHttpStatus() <= 599
            );

            assertNotNull(errorCode.getMessage());
            assertFalse(errorCode.getMessage().isBlank());
        }
    }

    /**
     * 验证未来登录及认证模块的错误码
     */
    @Test
    void testAuthenticationErrorCodes() {
        assertEquals(1004, ErrorCode.INVALID_CREDENTIALS.getCode());
        assertEquals(401, ErrorCode.INVALID_CREDENTIALS.getHttpStatus());

        assertEquals(1005, ErrorCode.USER_DISABLED.getCode());
        assertEquals(403, ErrorCode.USER_DISABLED.getHttpStatus());

        assertEquals(1006, ErrorCode.TOKEN_MISSING.getCode());
        assertEquals(401, ErrorCode.TOKEN_MISSING.getHttpStatus());

        assertEquals(1007, ErrorCode.TOKEN_INVALID.getCode());
        assertEquals(401, ErrorCode.TOKEN_INVALID.getHttpStatus());

        assertEquals(1008, ErrorCode.ACCESS_DENIED.getCode());
        assertEquals(403, ErrorCode.ACCESS_DENIED.getHttpStatus());
    }
}