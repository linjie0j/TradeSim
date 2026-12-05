package com.tradesim.user.controller;

import com.tradesim.enums.ErrorCode;
import com.tradesim.exception.BusinessException;
import com.tradesim.user.dto.LoginRequest;
import com.tradesim.user.dto.RegisterRequest;
import com.tradesim.user.mapper.UserMapper;
import com.tradesim.user.service.UserService;
import com.tradesim.user.session.SessionKeys;

import jakarta.servlet.http.HttpSession;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.annotation.DirtiesContext;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Collections;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 登录及 Session 集成测试。
 *
 * 使用真实 Web 容器、MySQL 和 BCrypt。
 * 每个测试使用独立的随机测试用户。
 *
 * 仅允许在本地开发数据库中运行。
 */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "server.servlet.session.cookie.secure=false"
)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class UserLoginIntegrationTest {

    @LocalServerPort
    private int port;

    @Autowired
    private UserService userService;

    @Autowired
    private UserMapper userMapper;

    @Autowired
    private AuthController authController;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    /**
     * 测试密码为虚构密码。
     * 保留首尾空格，用于验证登录不修改密码。
     */
    private static final String PASSWORD = " Trade1234 ";

    private String testUsername;

    /**
     * 不使用自动 Cookie 管理器。
     *
     * 每个 HTTP 请求是否携带 Cookie，
     * 都由测试代码明确控制。
     */
    private final HttpClient client = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .build();

    private final JsonMapper jsonMapper =
            JsonMapper.builder().build();

    /**
     * 使用已经验收的注册 Service 创建测试用户。
     */
    @BeforeEach
    void setUp() {

        String candidate = "lt_" + UUID.randomUUID()
                .toString()
                .replace("-", "")
                .substring(0, 16);

        assertEquals(0, countUsers(candidate));

        testUsername = candidate;

        RegisterRequest request = new RegisterRequest();
        request.setUsername(testUsername);
        request.setPassword(PASSWORD);

        userService.register(request);
    }

    /**
     * 只清理本次测试创建的用户。
     */
    @AfterEach
    void cleanUp() {

        if (testUsername != null) {

            jdbcTemplate.update(
                    "DELETE FROM sys_user WHERE username = ?",
                    testUsername
            );

            assertEquals(0, countUsers(testUsername));
        }
    }

    private int countUsers(String username) {

        return jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM sys_user WHERE username = ?",
                Integer.class,
                username
        );
    }

    /**
     * 构建登录 DTO。
     */
    private LoginRequest createRequest(
            String username,
            String password) {

        LoginRequest request = new LoginRequest();
        request.setUsername(username);
        request.setPassword(password);

        return request;
    }

    /**
     * 发送真实 HTTP 登录请求。
     */
    private HttpResponse<String> sendLogin(
            String username,
            String password,
            String cookie) throws Exception {

        String json = jsonMapper.writeValueAsString(
                Map.of(
                        "username", username,
                        "password", password
                )
        );

        return sendRawLogin(json, cookie);
    }

    /**
     * 发送原始 JSON，支持测试非法请求体。
     */
    private HttpResponse<String> sendRawLogin(
            String json,
            String cookie) throws Exception {

        HttpRequest.Builder builder = HttpRequest.newBuilder()
                .uri(URI.create(
                        "http://localhost:" + port
                                + "/api/v1/auth/login"
                ))
                .timeout(Duration.ofSeconds(15))
                .header("Content-Type", "application/json")
                .header("Accept", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(json));

        if (cookie != null) {
            builder.header("Cookie", cookie);
        }

        return client.send(
                builder.build(),
                HttpResponse.BodyHandlers.ofString()
        );
    }

    /**
     * 验证 HTTP 状态、统一 JSON 响应及安全响应头。
     */
    private void assertResponse(
            HttpResponse<String> response,
            int httpStatus,
            int code,
            String message) throws Exception {

        assertEquals(httpStatus, response.statusCode());

        JsonNode body = jsonMapper.readTree(response.body());

        // 必须只包含 code、message、data 三个字段。
        assertTrue(body.isObject());
        assertEquals(3, body.size());

        assertEquals(code, body.get("code").asInt());
        assertEquals(message, body.get("message").asString());

        assertNotNull(body.get("data"));
        assertTrue(body.get("data").isNull());

        assertEquals(
                "no-store",
                response.headers()
                        .firstValue("Cache-Control")
                        .orElse("")
        );

        if (httpStatus == 401) {

            assertEquals(
                    "Session realm=\"TradeSim\"",
                    response.headers()
                            .firstValue("WWW-Authenticate")
                            .orElse("")
            );
        }
    }

    /**
     * 提取并验证登录响应的 JSESSIONID Cookie。
     *
     * 不将实际 Session ID 输出至测试日志。
     */
    private String getSessionCookie(
            HttpResponse<String> response) {

        String header = response.headers()
                .allValues("Set-Cookie")
                .stream()
                .filter(value -> value.startsWith("JSESSIONID="))
                .findFirst()
                .orElseThrow(() ->
                        new AssertionError("登录未返回 JSESSIONID")
                );

        String lowerHeader = header.toLowerCase(Locale.ROOT);

        assertTrue(lowerHeader.contains("; path=/"));
        assertTrue(lowerHeader.contains("; httponly"));
        assertTrue(lowerHeader.contains("; samesite=lax"));

        assertFalse(lowerHeader.contains("; domain="));
        assertFalse(lowerHeader.contains("; secure"));

        String cookie = header.split(";", 2)[0];

        assertTrue(cookie.length() > "JSESSIONID=".length());

        return cookie;
    }

    /**
     * 验证失败登录没有签发新的 Session Cookie。
     */
    private void assertNoSessionCookie(
            HttpResponse<String> response) {

        assertFalse(
                response.headers()
                        .allValues("Set-Cookie")
                        .stream()
                        .anyMatch(value ->
                                value.startsWith("JSESSIONID="))
        );
    }

    /**
     * T01：正确登录及用户名规范化。
     */
    @Test
    void testLoginSuccess() throws Exception {

        String username =
                "  " + testUsername.toUpperCase(Locale.ROOT) + "  ";

        HttpResponse<String> response =
                sendLogin(username, PASSWORD, null);

        assertResponse(response, 200, 0, "success");

        getSessionCookie(response);
    }

    /**
     * T02：已有会话再次正确登录时更新 Session ID。
     */
    @Test
    void testSessionIdRotation() throws Exception {

        HttpResponse<String> first =
                sendLogin(testUsername, PASSWORD, null);

        assertResponse(first, 200, 0, "success");

        String oldCookie = getSessionCookie(first);

        HttpResponse<String> second =
                sendLogin(testUsername, PASSWORD, oldCookie);

        assertResponse(second, 200, 0, "success");

        String newCookie = getSessionCookie(second);

        // 不使用可能在失败时打印完整 Cookie 的断言。
        assertFalse(
                oldCookie.equals(newCookie),
                "再次登录后必须更新 Session ID"
        );
    }

    /**
     * T03：错误密码与不存在的用户名统一返回 1004。
     */
    @Test
    void testInvalidCredentials() throws Exception {

        HttpResponse<String> wrongPassword =
                sendLogin(testUsername, PASSWORD.strip(), null);

        assertResponse(
                wrongPassword,
                401,
                1004,
                "用户名或密码错误"
        );

        assertNoSessionCookie(wrongPassword);

        // 生成与当前测试用户不同的用户名。
        String missingUsername = "x" + testUsername;

        assertEquals(0, countUsers(missingUsername));

        HttpResponse<String> missingUser =
                sendLogin(missingUsername, PASSWORD, null);

        assertResponse(
                missingUser,
                401,
                1004,
                "用户名或密码错误"
        );

        assertNoSessionCookie(missingUser);
    }

    /**
     * T04：停用用户必须先验证密码，再返回停用状态。
     */
    @Test
    void testDisabledUser() throws Exception {

        jdbcTemplate.update(
                "UPDATE sys_user SET status = ? WHERE username = ?",
                "DISABLED",
                testUsername
        );

        HttpResponse<String> wrongPassword =
                sendLogin(testUsername, "Wrong1234", null);

        assertResponse(
                wrongPassword,
                401,
                1004,
                "用户名或密码错误"
        );

        assertNoSessionCookie(wrongPassword);

        HttpResponse<String> disabled =
                sendLogin(testUsername, PASSWORD, null);

        assertResponse(disabled, 403, 1005, "用户已停用");

        assertNoSessionCookie(disabled);
    }

    /**
     * T05：登录参数及 JSON 格式校验。
     */
    @Test
    void testInvalidRequest() throws Exception {

        String[] invalidRequests = {
                "",
                "{}",
                "{\"username\":\"abc\",\"password\":\"Test1234\"}",
                "{\"username\":\"testuser\",\"password\":\"\"}",
                """
                {
                    "username":"testuser",
                    "password":"Test1234",
                    "role":"ADMIN"
                }
                """
        };

        for (String json : invalidRequests) {

            HttpResponse<String> response =
                    sendRawLogin(json, null);

            assertResponse(response, 400, 1001, "参数校验失败");
            assertNoSessionCookie(response);
        }

        HttpResponse<String> invalidType = sendRawLogin(
                "{\"username\":123,\"password\":\"Test1234\"}",
                null
        );

        assertResponse(invalidType, 400, 1002, "JSON 格式错误");
        assertNoSessionCookie(invalidType);

        HttpResponse<String> malformedJson =
                sendRawLogin("{", null);

        assertResponse(malformedJson, 400, 1002, "JSON 格式错误");
        assertNoSessionCookie(malformedJson);
    }

    /**
     * T06：登录不重新执行注册强度规则，
     * 但必须限制 BCrypt 输入长度及 NUL 字符。
     */
    @Test
    void testLoginPasswordRules() throws Exception {

        // 单字符、纯空格及 72 字节密码，
        // 都应该进入凭据验证，而非注册强度校验。
        String[] validInputs = {
                "a",
                "   ",
                "a".repeat(72)
        };

        for (String password : validInputs) {

            HttpResponse<String> response =
                    sendLogin(testUsername, password, null);

            assertResponse(
                    response, 401, 1004, "用户名或密码错误"
            );

            assertNoSessionCookie(response);
        }

        String[] invalidInputs = {
                "a".repeat(73),
                "中".repeat(25),
                PASSWORD + '\0'
        };

        for (String password : invalidInputs) {

            HttpResponse<String> response =
                    sendLogin(testUsername, password, null);

            assertResponse(response, 400, 1001, "参数校验失败");
            assertNoSessionCookie(response);
        }
    }

    /**
     * T07：HTTP 登录失败不签发新会话凭证。
     */
    @Test
    void testFailedLoginWithExistingCookie() throws Exception {

        HttpResponse<String> successful =
                sendLogin(testUsername, PASSWORD, null);

        assertResponse(successful, 200, 0, "success");

        String cookie = getSessionCookie(successful);

        HttpResponse<String> failed =
                sendLogin(testUsername, "Wrong1234", cookie);

        assertResponse(failed, 401, 1004, "用户名或密码错误");

        assertNoSessionCookie(failed);
    }

    /**
     * T08：直接验证 Controller 的 Session 属性，
     * 以及密码错误时原有认证会话保持不变。
     *
     * 使用模拟 Servlet 请求，但业务 Service 和数据库是真实的。
     */
    @Test
    void testSessionAttributesAndFailedLogin() {

        MockHttpServletRequest request =
                new MockHttpServletRequest();

        // 未登录时密码错误，不得创建 Session。
        BusinessException initialFailure = assertThrows(
                BusinessException.class,
                () -> authController.login(
                        createRequest(testUsername, "Wrong1234"),
                        request
                )
        );

        assertEquals(
                ErrorCode.INVALID_CREDENTIALS,
                initialFailure.getErrorCode()
        );

        assertNull(request.getSession(false));

        // 正确登录，创建认证会话。
        authController.login(
                createRequest(testUsername, PASSWORD),
                request
        );

        HttpSession session = request.getSession(false);

        assertNotNull(session);

        Long expectedUserId = userMapper
                .findByUsername(testUsername)
                .getId();

        Object actualUserId =
                session.getAttribute(SessionKeys.USER_ID);

        assertInstanceOf(Long.class, actualUserId);
        assertEquals(expectedUserId, actualUserId);

        // Session 中只能保存必要的用户 ID。
        assertEquals(
                1,
                Collections.list(session.getAttributeNames()).size()
        );

        String sessionId = session.getId();

        // 已登录情况下再次输入错误密码。
        BusinessException failure = assertThrows(
                BusinessException.class,
                () -> authController.login(
                        createRequest(testUsername, "Wrong1234"),
                        request
                )
        );

        assertEquals(
                ErrorCode.INVALID_CREDENTIALS,
                failure.getErrorCode()
        );

        // 原会话对象、会话 ID 和认证用户身份均不改变。
        assertSame(session, request.getSession(false));

        assertTrue(
                sessionId.equals(session.getId()),
                "失败登录不应更新已有 Session ID"
        );

        assertEquals(
                expectedUserId,
                session.getAttribute(SessionKeys.USER_ID)
        );

        session.invalidate();
    }
}