package com.tradesim.config;

import com.tradesim.enums.ErrorCode;
import com.tradesim.exception.BusinessException;
import com.tradesim.exception.GlobalExceptionHandler;
import com.tradesim.user.controller.UserController;
import com.tradesim.user.service.UserService;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;

import org.springframework.http.MediaType;

import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasKey;
import static org.hamcrest.Matchers.nullValue;

import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doThrow;

import static com.tradesim.testing.TrustedOriginRequests.trustedPost;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import com.tradesim.user.auth.RequestAuthHelper;
import com.tradesim.user.auth.JwtAuthentication;

/**
 * Jackson 3 严格 JSON 配置测试。
 *
 * 使用真实 UserController 和 Spring MVC 测试环境，
 * 验证 JSON 反序列化及统一异常处理行为。
 *
 * UserService 使用 Mock 对象，不连接真实数据库。
 */
@WebMvcTest(controllers = UserController.class)
@Import({
        JacksonConfig.class,
        GlobalExceptionHandler.class,
        RequestAuthHelper.class
})
class JacksonConfigTest {

    private static final String REGISTER_URL = "/api/v1/users";

    @Autowired
    private MockMvc mockMvc;

    /**
     * 模拟用户业务服务，避免测试连接数据库。
     */
    @MockitoBean
    private JwtAuthentication authentication;

    @MockitoBean
    private UserService userService;

    /**
     * 空请求体经过 Controller 后会传入 null。
     *
     * 模拟真实 Service 对空请求抛出参数校验异常。
     */
    @BeforeEach
    void setUp() {

        doThrow(new BusinessException(ErrorCode.VALIDATION_FAILED))
                .when(userService)
                .register(isNull());
    }

    /**
     * 正常字符串应该能够正常解析。
     *
     * 同时验证 data 为 null 时仍然保留 JSON 字段。
     */
    @Test
    void shouldAcceptNormalStringFields() throws Exception {

        mockMvc.perform(
                        trustedPost(REGISTER_URL)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("""
                                {
                                    "username": "testuser",
                                    "password": "Test1234"
                                }
                                """)
                )
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.message").value("success"))
                .andExpect(jsonPath("$").value(hasKey("data")))
                .andExpect(jsonPath("$.data").value(nullValue()))
                .andExpect(
                        header().string(
                                "Cache-Control",
                                containsString("no-store")
                        )
                );
    }

    /**
     * 数字不能自动转换成 String。
     */
    @Test
    void shouldRejectIntegerAsString() throws Exception {

        assertJsonError(
                """
                {
                    "username": 123,
                    "password": "Test1234"
                }
                """,
                1002,
                "JSON 格式错误"
        );
    }

    /**
     * 浮点数不能自动转换成 String。
     */
    @Test
    void shouldRejectFloatAsString() throws Exception {

        assertJsonError(
                """
                {
                    "username": "testuser",
                    "password": 123.5
                }
                """,
                1002,
                "JSON 格式错误"
        );
    }

    /**
     * 布尔值不能自动转换成 String。
     */
    @Test
    void shouldRejectBooleanAsString() throws Exception {

        assertJsonError(
                """
                {
                    "username": true,
                    "password": "Test1234"
                }
                """,
                1002,
                "JSON 格式错误"
        );
    }

    /**
     * 数组不能自动转换成 String。
     */
    @Test
    void shouldRejectArrayAsString() throws Exception {

        assertJsonError(
                """
                {
                    "username": ["test"],
                    "password": "Test1234"
                }
                """,
                1002,
                "JSON 格式错误"
        );
    }

    /**
     * 不允许客户端额外指定 role。
     */
    @Test
    void shouldRejectUnknownRoleField() throws Exception {

        assertJsonError(
                """
                {
                    "username": "testuser",
                    "password": "Test1234",
                    "role": "ADMIN"
                }
                """,
                1001,
                "参数校验失败"
        );
    }

    /**
     * 不允许客户端额外指定 status。
     */
    @Test
    void shouldRejectUnknownStatusField() throws Exception {

        assertJsonError(
                """
                {
                    "username": "testuser",
                    "password": "Test1234",
                    "status": 1
                }
                """,
                1001,
                "参数校验失败"
        );
    }

    /**
     * 不允许客户端额外指定用户 ID。
     */
    @Test
    void shouldRejectUnknownIdField() throws Exception {

        assertJsonError(
                """
                {
                    "username": "testuser",
                    "password": "Test1234",
                    "id": 1
                }
                """,
                1001,
                "参数校验失败"
        );
    }

    /**
     * 畸形 JSON 返回 1002。
     */
    @Test
    void shouldRejectMalformedJson() throws Exception {

        assertJsonError(
                """
                {
                    "username":
                """,
                1002,
                "JSON 格式错误"
        );
    }

    /**
     * 空请求体返回 1001。
     */
    @Test
    void shouldRejectEmptyRequestBody() throws Exception {

        ResultActions actions = mockMvc.perform(
                trustedPost(REGISTER_URL)
                        .contentType(MediaType.APPLICATION_JSON)
        );

        assertErrorResponse(
                actions,
                1001,
                "参数校验失败"
        );
    }

    /**
     * 统一检查 JSON 反序列化错误。
     */
    private void assertJsonError(
            String json,
            int code,
            String message) throws Exception {

        ResultActions actions = mockMvc.perform(
                trustedPost(REGISTER_URL)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json)
        );

        assertErrorResponse(actions, code, message);
    }

    /**
     * 统一检查错误响应结构。
     */
    private void assertErrorResponse(
            ResultActions actions,
            int code,
            String message) throws Exception {

        actions
                .andExpect(status().isBadRequest())
                .andExpect(
                        content().contentTypeCompatibleWith(
                                MediaType.APPLICATION_JSON
                        )
                )
                .andExpect(
                        header().string(
                                "Cache-Control",
                                containsString("no-store")
                        )
                )
                .andExpect(jsonPath("$.code").value(code))
                .andExpect(jsonPath("$.message").value(message))
                .andExpect(jsonPath("$").value(hasKey("data")))
                .andExpect(jsonPath("$.data").value(nullValue()));
    }
}
