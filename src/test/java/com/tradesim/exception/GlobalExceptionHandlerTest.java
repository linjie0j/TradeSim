
package com.tradesim.exception;

import com.tradesim.enums.ErrorCode;
import com.tradesim.pojo.Result;

import jakarta.validation.ConstraintViolationException;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.DataIntegrityViolationException;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;

import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import org.springframework.web.servlet.resource.NoResourceFoundException;

import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.exc.UnrecognizedPropertyException;
import tools.jackson.databind.json.JsonMapper;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasKey;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.nullValue;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.junit.jupiter.api.Assertions.assertNull;
/**
 * GlobalExceptionHandler 全局异常处理器测试。
 *
 * 使用 MockMvc 模拟 HTTP 请求，
 * 验证异常处理器的状态码、响应体和安全响应头。
 */
class GlobalExceptionHandlerTest {

    private MockMvc mockMvc;

    private final GlobalExceptionHandler exceptionHandler =
            new GlobalExceptionHandler();

    /**
     * 初始化独立的 Spring MVC 测试环境。
     *
     * 不启动完整 Spring Boot 容器，
     * 不连接 MySQL。
     */
    @BeforeEach
    void setUp() {

        mockMvc = MockMvcBuilders
                .standaloneSetup(new TestController())
                .setControllerAdvice(exceptionHandler)
                .build();
    }

    /**
     * 测试用户名重复异常。
     * HTTP 409 / code 1003
     */
    @Test
    void testBusinessException() throws Exception {

        assertErrorResponse(
                mockMvc.perform(get("/test/business")),
                409,
                1003,
                "用户名已存在"
        );
    }

    /**
     * 测试参数校验异常。
     * HTTP 400 / code 1001
     */
    @Test
    void testValidationException() throws Exception {

        assertErrorResponse(
                mockMvc.perform(get("/test/validation")),
                400,
                1001,
                "参数校验失败"
        );
    }

    /**
     * 测试空请求体。
     * HTTP 400 / code 1001
     */
    @Test
    void testEmptyRequestBody() throws Exception {

        assertErrorResponse(
                mockMvc.perform(
                        post("/test/body")
                                .contentType(MediaType.APPLICATION_JSON)
                ),
                400,
                1001,
                "参数校验失败"
        );
    }

    /**
     * 测试畸形 JSON。
     * HTTP 400 / code 1002
     */
    @Test
    void testMalformedJson() throws Exception {

        assertErrorResponse(
                mockMvc.perform(
                        post("/test/body")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{")
                ),
                400,
                1002,
                "JSON 格式错误"
        );
    }

    /**
     * 测试未知 JSON 字段。
     * HTTP 400 / code 1001
     *
     * 此处使用 Jackson 3 显式生成真实的未知字段异常，
     * 再验证 GlobalExceptionHandler 对该异常的分类。
     */
    @Test
    void testUnknownJsonField() {

        JsonMapper mapper = JsonMapper.builder()
                .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
                .build();

        UnrecognizedPropertyException cause = assertThrows(
                UnrecognizedPropertyException.class,
                () -> mapper.readValue(
                        """
                        {
                            "username": "test",
                            "role": "ADMIN"
                        }
                        """,
                        TestPayload.class
                )
        );

        HttpMessageNotReadableException exception =
                new HttpMessageNotReadableException(
                        "JSON 解析失败",
                        cause,
                        null
                );

        ResponseEntity<Result<Void>> response =
                exceptionHandler.handleJsonException(exception);

        assertErrorResponse(
                response,
                400,
                1001,
                "参数校验失败"
        );
    }

    /**
     * 测试 HTTP 请求方法不支持。
     * HTTP 405 / code 1010
     *
     * 同时检查 Allow 响应头。
     */
    @Test
    void testMethodNotAllowed() throws Exception {

        assertErrorResponse(
                mockMvc.perform(get("/test/method")),
                405,
                1010,
                "请求方法不支持"
        ).andExpect(
                header().string(
                        HttpHeaders.ALLOW,
                        containsString("POST")
                )
        );
    }

    /**
     * 测试请求媒体类型不支持。
     * HTTP 415 / code 1011
     */
    @Test
    void testUnsupportedMediaType() throws Exception {

        assertErrorResponse(
                mockMvc.perform(
                        post("/test/media")
                                .contentType(MediaType.TEXT_PLAIN)
                                .content("test")
                ),
                415,
                1011,
                "请求媒体类型不支持"
        );
    }

    /**
     * 测试资源不存在。
     * HTTP 404 / code 1009
     */
    @Test
    void testResourceNotFound() throws Exception {

        assertErrorResponse(
                mockMvc.perform(get("/test/not-found")),
                404,
                1009,
                "资源不存在"
        );
    }

    /**
     * 测试数据库资源不可用。
     * HTTP 503 / code 1098
     */
    @Test
    void testDatabaseUnavailable() throws Exception {

        assertErrorResponse(
                mockMvc.perform(get("/test/db-unavailable")),
                503,
                1098,
                "服务暂不可用"
        ).andExpect(
                content().string(
                        not(containsString("DB_INTERNAL_SECRET"))
                )
        );
    }

    /**
     * 测试其他数据库异常。
     * HTTP 500 / code 1099
     */
    @Test
    void testDatabaseException() throws Exception {

        assertErrorResponse(
                mockMvc.perform(get("/test/db-error")),
                500,
                1099,
                "系统内部错误"
        ).andExpect(
                content().string(
                        not(containsString("SQL_INTERNAL_SECRET"))
                )
        );
    }

    /**
     * 测试未预期系统异常。
     * HTTP 500 / code 1099
     */
    @Test
    void testUnexpectedSystemException() throws Exception {

        assertErrorResponse(
                mockMvc.perform(get("/test/system")),
                500,
                1099,
                "系统内部错误"
        ).andExpect(
                content().string(
                        not(containsString("STACKTRACE_INTERNAL_SECRET"))
                )
        );
    }
    /**
     * 验证 MockMvc 返回的统一错误响应。
     */
    private ResultActions assertErrorResponse(
            ResultActions actions,
            int httpStatus,
            int code,
            String message) throws Exception {

        return actions
                .andExpect(status().is(httpStatus))
                .andExpect(
                        header().string(
                                HttpHeaders.CACHE_CONTROL,
                                containsString("no-store")
                        )
                )
                .andExpect(
                        content().contentTypeCompatibleWith(
                                MediaType.APPLICATION_JSON
                        )
                )
                .andExpect(jsonPath("$.code").value(code))
                .andExpect(jsonPath("$.message").value(message))
                .andExpect(jsonPath("$").value(hasKey("data")))
                .andExpect(jsonPath("$.data").value(nullValue()));
    }

    /**
     * 验证直接调用异常处理器得到的响应。
     */
    private void assertErrorResponse(
            ResponseEntity<Result<Void>> response,
            int httpStatus,
            int code,
            String message) {

        assertEquals(httpStatus, response.getStatusCode().value());
        assertEquals("no-store", response.getHeaders().getCacheControl());

        assertNotNull(response.getBody());

        assertEquals(code, response.getBody().getCode());
        assertEquals(message, response.getBody().getMessage());
        assertNull(response.getBody().getData());
    }
    /**
     * 测试专用 Controller。
     *
     * 仅用于模拟不同异常，不属于正式业务代码。
     */
    @RestController
    static class TestController {

        /**
         * 模拟用户名重复。
         */
        @GetMapping("/test/business")
        public void business() {
            throw new BusinessException(
                    ErrorCode.USERNAME_ALREADY_EXISTS
            );
        }

        /**
         * 模拟参数校验失败。
         */
        @GetMapping("/test/validation")
        public void validation() {
            throw new ConstraintViolationException(
                    "模拟参数校验失败",
                    Set.of()
            );
        }

        /**
         * 用于测试空请求体及 JSON 解析异常。
         */
        @PostMapping(
                value = "/test/body",
                consumes = MediaType.APPLICATION_JSON_VALUE
        )
        public void body(@RequestBody TestPayload payload) {
            // 测试过程中不需要执行业务逻辑。
        }

        /**
         * 仅支持 POST，用于测试 405。
         */
        @PostMapping("/test/method")
        public void method() {
        }

        /**
         * 仅支持 application/json，用于测试 415。
         */
        @PostMapping(
                value = "/test/media",
                consumes = MediaType.APPLICATION_JSON_VALUE
        )
        public void media() {
        }

        /**
         * 模拟资源不存在。
         */
        @GetMapping("/test/not-found")
        public void notFound() throws Exception {
            throw new NoResourceFoundException(
                    HttpMethod.GET,
                    "/test/not-found",
                    "/test/not-found"
            );
        }

        /**
         * 模拟数据库资源不可用。
         */
        @GetMapping("/test/db-unavailable")
        public void databaseUnavailable() {
            throw new DataAccessResourceFailureException(
                    "DB_INTERNAL_SECRET"
            );
        }

        /**
         * 模拟其他数据库异常。
         */
        @GetMapping("/test/db-error")
        public void databaseError() {
            throw new DataIntegrityViolationException(
                    "SQL_INTERNAL_SECRET"
            );
        }

        /**
         * 模拟未预期系统异常。
         */
        @GetMapping("/test/system")
        public void systemError() {
            throw new IllegalStateException(
                    "STACKTRACE_INTERNAL_SECRET"
            );
        }
    }

    /**
     * 测试专用 JSON 对象。
     */
    public static class TestPayload {

        public String username;
    }
}