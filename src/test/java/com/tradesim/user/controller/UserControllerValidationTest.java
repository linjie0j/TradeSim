
package com.tradesim.user.controller;

import com.tradesim.config.JacksonConfig;
import com.tradesim.exception.GlobalExceptionHandler;
import com.tradesim.user.service.UserService;

import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import static org.mockito.Mockito.verifyNoInteractions;

import static com.tradesim.testing.TrustedOriginRequests.trustedPost;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import com.tradesim.user.dto.RegisterRequest;

import org.mockito.ArgumentCaptor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.verify;
import com.tradesim.user.auth.RequestAuthHelper;
import com.tradesim.user.auth.JwtAuthentication;

/**
 * 用户注册接口 Bean Validation 参数校验测试。
 *
 * 使用真实 UserController 和 Spring MVC，
 * 验证 RegisterRequest 中的校验注解是否生效。
 *
 * UserService 使用 Mock 对象，不连接真实数据库。
 */
@WebMvcTest(controllers = UserController.class)
@Import({
        JacksonConfig.class,
        GlobalExceptionHandler.class,
        RequestAuthHelper.class
})
class UserControllerValidationTest {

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
     * 测试用户名为空时，参数校验是否生效。
     */
    @Test
    void shouldRejectBlankUsername() throws Exception {

        mockMvc.perform(
                        trustedPost(REGISTER_URL)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("""
                                {
                                    "username": "",
                                    "password": "Test1234"
                                }
                                """)
                )
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(1001))
                .andExpect(jsonPath("$.message").value("参数校验失败"))
                .andExpect(jsonPath("$.data").value(org.hamcrest.Matchers.nullValue()));

        // 校验失败后，UserService 不应该被调用。
        verifyNoInteractions(userService);
    }

    /**
     * 测试密码为空时，参数校验是否生效。
     */
    @Test
    void shouldRejectBlankPassword() throws Exception {

        mockMvc.perform(
                        trustedPost(REGISTER_URL)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("""
                                {
                                    "username": "testuser",
                                    "password": ""
                                }
                                """)
                )
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(1001))
                .andExpect(jsonPath("$.message").value("参数校验失败"))
                .andExpect(jsonPath("$.data").value(org.hamcrest.Matchers.nullValue()));

        // 校验失败后，UserService 不应该被调用。
        verifyNoInteractions(userService);
    }

    @Test
    void shouldRejectNullUsername() throws Exception {

        mockMvc.perform(
                        trustedPost(REGISTER_URL)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("""
                            {
                                "username": null,
                                "password": "Test1234"
                            }
                            """)
                )
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(1001))
                .andExpect(jsonPath("$.message").value("参数校验失败"));

        verifyNoInteractions(userService);
    }

    @Test
    void shouldRejectWhitespaceOnlyUsername() throws Exception {

        mockMvc.perform(
                        trustedPost(REGISTER_URL)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("""
                            {
                                "username": "   ",
                                "password": "Test1234"
                            }
                            """)
                )
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(1001))
                .andExpect(jsonPath("$.message").value("参数校验失败"));

        verifyNoInteractions(userService);
    }

    @Test
    void shouldRejectNullPassword() throws Exception {

        mockMvc.perform(
                        trustedPost(REGISTER_URL)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("""
                            {
                                "username": "testuser",
                                "password": null
                            }
                            """)
                )
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(1001))
                .andExpect(jsonPath("$.message").value("参数校验失败"));

        verifyNoInteractions(userService);
    }

    @Test
    void shouldRejectWhitespaceOnlyPassword() throws Exception {

        mockMvc.perform(
                        trustedPost(REGISTER_URL)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("""
                            {
                                "username": "testuser",
                                "password": "   "
                            }
                            """)
                )
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(1001))
                .andExpect(jsonPath("$.message").value("参数校验失败"));

        verifyNoInteractions(userService);
    }


    /**
     * 验证 Bean Validation 不会擅自修改用户名和密码。
     *
     * 用户名和密码均允许保留有效内容两侧的空格。
     * 原始参数应完整传递给 Service。
     */
    @Test
    void shouldPreserveOriginalUsernameAndPassword() throws Exception {

        String rawUsername = "  TestUser  ";
        String rawPassword = " Test1234 ";

        mockMvc.perform(
                        trustedPost(REGISTER_URL)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("""
                            {
                                "username": "  TestUser  ",
                                "password": " Test1234 "
                            }
                            """)
                )
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.code").value(0));

        ArgumentCaptor<RegisterRequest> captor =
                ArgumentCaptor.forClass(RegisterRequest.class);

        verify(userService).register(captor.capture());

        RegisterRequest actualRequest = captor.getValue();

        // Bean Validation 只检查，不负责修改请求参数。
        assertEquals(rawUsername, actualRequest.getUsername());
        assertEquals(rawPassword, actualRequest.getPassword());
    }


}
