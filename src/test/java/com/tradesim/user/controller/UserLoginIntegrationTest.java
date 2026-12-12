package com.tradesim.user.controller;

import com.auth0.jwt.JWT;
import com.auth0.jwt.algorithms.Algorithm;
import com.tradesim.enums.ErrorCode;
import com.tradesim.exception.BusinessException;
import com.tradesim.user.dto.LoginRequest;
import com.tradesim.user.dto.RegisterRequest;
import com.tradesim.user.entity.SysUser;
import com.tradesim.user.mapper.UserMapper;
import com.tradesim.user.service.UserService;
import com.tradesim.TradesimApplication;
import com.tradesim.testing.IsolatedDatabaseTest;
import com.tradesim.testing.JwtCookieFixtures;
import com.tradesim.testing.TestDatabaseGuard;

import com.zaxxer.hikari.HikariDataSource;



import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.web.server.servlet.context.ServletWebServerApplicationContext;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.sql.SQLTransientConnectionException;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

import static com.tradesim.testing.TrustedOriginRequests.ORIGIN;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.doThrow;

/**
 * 登录及 JWT 集成测试。
 *
 * 使用真实 Web 容器、MySQL 和 BCrypt。
 * 每个测试使用独立的随机测试用户。
 *
 * 仅允许在本地隔离测试库中运行。
 */
@IsolatedDatabaseTest
@ExtendWith(OutputCaptureExtension.class)
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "tradesim.jwt.cookie-secure=${tradesim.test.cookie.secure:true}"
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

    @Autowired
    private PasswordEncoder passwordEncoder;

    @MockitoSpyBean
    private HikariDataSource dataSource;

    @Value("${tradesim.jwt.cookie-secure}")
    private boolean secureCookie;

    @Value("${tradesim.jwt.secret}")
    private String jwtSecret;

    /**
     * 测试密码为虚构密码。
     * 保留首尾空格，用于验证登录不修改密码。
     */
    private static final String PASSWORD = " Trade1234 ";

    private final JwtCookieFixtures jwtCookies = new JwtCookieFixtures();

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
        jwtCookies.cleanUp(jdbcTemplate);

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
        return sendJsonPost("/api/v1/auth/login", json, cookie);
    }

    private HttpResponse<String> sendJsonPost(
            String path, String json, String cookie) throws Exception {

        HttpRequest.Builder builder = HttpRequest.newBuilder()
                .uri(URI.create("http://localhost:" + port + path))
                .timeout(Duration.ofSeconds(15))
                .header("Content-Type", "application/json")
                .header("Accept", "application/json")
                .header("Origin", ORIGIN)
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
                    "Cookie realm=\"TradeSim\"",
                    response.headers()
                            .firstValue("WWW-Authenticate")
                            .orElse("")
            );
        }
    }

    /**
     * 提取并验证登录响应的 TRADESIM_ACCESS_TOKEN Cookie。
     *
     * 不将实际 Token ID 输出至测试日志。
     */
    private String getTokenCookie(
            HttpResponse<String> response) {

        String header = response.headers()
                .allValues("Set-Cookie")
                .stream()
                .filter(value -> value.startsWith("TRADESIM_ACCESS_TOKEN="))
                .findFirst()
                .orElseThrow(() ->
                        new AssertionError("登录未返回 TRADESIM_ACCESS_TOKEN")
                );

        String lowerHeader = header.toLowerCase(Locale.ROOT);

        assertTrue(lowerHeader.contains("; path=/api/v1"));
        assertTrue(lowerHeader.contains("; httponly"));
        assertTrue(lowerHeader.contains("; max-age=1800") || lowerHeader.contains("; max-age=1799"));
        assertTrue(lowerHeader.contains("; samesite=lax"));

        assertFalse(lowerHeader.contains("; domain="));
        assertEquals(secureCookie, lowerHeader.contains("; secure"));

        String cookie = header.split(";", 2)[0];

        assertTrue(cookie.length() > "TRADESIM_ACCESS_TOKEN=".length());

        return jwtCookies.track(cookie);
    }

    /**
     * 验证失败登录没有签发新的 Token Cookie。
     */
    private void assertNoTokenCookie(
            HttpResponse<String> response) {

        assertFalse(
                response.headers()
                        .allValues("Set-Cookie")
                        .stream()
                        .anyMatch(value ->
                                value.startsWith("TRADESIM_ACCESS_TOKEN="))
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

        getTokenCookie(response);
    }

    /**
     * T02：已有会话再次正确登录时更新 Token ID。
     */
    @Test
    void testTokenIdRotation() throws Exception {

        HttpResponse<String> first =
                sendLogin(testUsername, PASSWORD, null);

        assertResponse(first, 200, 0, "success");

        String oldCookie = getTokenCookie(first);

        HttpResponse<String> second =
                sendLogin(testUsername, PASSWORD, oldCookie);

        assertResponse(second, 200, 0, "success");

        String newCookie = getTokenCookie(second);

        // 不使用可能在失败时打印完整 Cookie 的断言。
        assertFalse(
                oldCookie.equals(newCookie),
                "再次登录后必须更新 Token ID"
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

        assertNoTokenCookie(wrongPassword);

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

        assertNoTokenCookie(missingUser);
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

        assertNoTokenCookie(wrongPassword);

        HttpResponse<String> disabled =
                sendLogin(testUsername, PASSWORD, null);

        assertResponse(disabled, 403, 1005, "用户已停用");

        assertNoTokenCookie(disabled);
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
            assertNoTokenCookie(response);
        }

        HttpResponse<String> invalidType = sendRawLogin(
                "{\"username\":123,\"password\":\"Test1234\"}",
                null
        );

        assertResponse(invalidType, 400, 1002, "JSON 格式错误");
        assertNoTokenCookie(invalidType);

        HttpResponse<String> malformedJson =
                sendRawLogin("{", null);

        assertResponse(malformedJson, 400, 1002, "JSON 格式错误");
        assertNoTokenCookie(malformedJson);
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

            assertNoTokenCookie(response);
        }

        // 模拟历史账户，验证恰好 72 字节且不符合注册强度的密码仍能登录。
        String legacyPassword = "中".repeat(24);
        assertEquals(1, jdbcTemplate.update(
                "UPDATE sys_user SET password_hash = ? WHERE username = ?",
                passwordEncoder.encode(legacyPassword), testUsername
        ));
        HttpResponse<String> legacyLogin = sendLogin(testUsername, legacyPassword, null);
        assertResponse(legacyLogin, 200, 0, "success");
        getTokenCookie(legacyLogin);

        String[] invalidInputs = {
                "a".repeat(73),
                "中".repeat(25),
                PASSWORD + '\0'
        };

        for (String password : invalidInputs) {

            HttpResponse<String> response =
                    sendLogin(testUsername, password, null);

            assertResponse(response, 400, 1001, "参数校验失败");
            assertNoTokenCookie(response);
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

        String cookie = getTokenCookie(successful);

        HttpResponse<String> failed =
                sendLogin(testUsername, "Wrong1234", cookie);

        assertResponse(failed, 401, 1004, "用户名或密码错误");

        assertNoTokenCookie(failed);
    }

    @Test
    void correctLoginIssuesCookieWithoutCreatingToken() {
        var request = new MockHttpServletRequest();
        var response = authController.login(createRequest(testUsername, PASSWORD), request);
        assertTrue(response.getHeaders().getFirst("Set-Cookie").startsWith("TRADESIM_ACCESS_TOKEN="));
        assertNull(request.getSession(false));
    }

    /**
     * 发送不包含请求体的 HTTP 请求。
     *
     * 用于测试当前用户查询和退出登录。
     * Cookie 由调用方显式提供，避免自动 Cookie 管理
     * 干扰缺少凭证及旧凭证重放测试。
     */
    private HttpResponse<String> sendTokenRequest(
            String method,
            String path,
            String cookie) throws Exception {

        HttpRequest.Builder builder = HttpRequest.newBuilder()
                .uri(URI.create("http://localhost:" + port + path))
                .timeout(Duration.ofSeconds(15))
                .header("Accept", "application/json")
                .method(
                        method,
                        HttpRequest.BodyPublishers.noBody()
                );

        if ("POST".equals(method)) {
            builder.header("Origin", ORIGIN);
        }

        if (cookie != null) {
            builder.header("Cookie", cookie);
        }

        return client.send(
                builder.build(),
                HttpResponse.BodyHandlers.ofString()
        );
    }

    /**
     * 使用指定测试用户登录，返回会话 Cookie。
     */
    private String loginAndGetCookie(
            String username) throws Exception {

        HttpResponse<String> response =
                sendLogin(username, PASSWORD, null);

        assertResponse(response, 200, 0, "success");

        return getTokenCookie(response);
    }

    /**
     * 验证当前用户查询失败时的响应。
     *
     * 认证失败不得创建新的 Token。
     */
    private void assertMeFailure(
            String cookie,
            ErrorCode errorCode) throws Exception {

        HttpResponse<String> response = sendTokenRequest(
                "GET",
                "/api/v1/users/me",
                cookie
        );

        assertResponse(
                response,
                errorCode.getHttpStatus(),
                errorCode.getCode(),
                errorCode.getMessage()
        );

        assertNoTokenCookie(response);
    }

    /**
     * 验证当前用户查询成功及响应字段契约。
     */
    private void assertMeSuccess(
            String cookie,
            String path,
            String expectedUsername) throws Exception {

        HttpResponse<String> response = sendTokenRequest(
                "GET",
                path,
                cookie
        );

        assertEquals(200, response.statusCode());

        assertEquals(
                "no-store",
                response.headers()
                        .firstValue("Cache-Control")
                        .orElse("")
        );

        JsonNode body = jsonMapper.readTree(response.body());

        assertEquals(3, body.size());
        assertEquals(0, body.get("code").asInt());
        assertEquals("success", body.get("message").asString());

        JsonNode data = body.get("data");

        assertNotNull(data);
        assertTrue(data.isObject());

        // API 只允许返回五个用户信息字段。
        assertEquals(5, data.size());

        SysUser expectedUser =
                userMapper.findByUsername(expectedUsername);

        assertNotNull(expectedUser);

        // 验证用户 ID 的 JSON 类型为字符串，而不是数字。
        assertTrue(data.get("id").isTextual());

        assertEquals(
                expectedUser.getId().toString(),
                data.get("id").asString()
        );

        assertEquals(
                expectedUsername,
                data.get("username").asString()
        );

        assertEquals(
                expectedUser.getRole(),
                data.get("role").asString()
        );

        assertEquals("ACTIVE", data.get("status").asString());

        // 验证创建时间为带 UTC 偏移的 ISO 8601 字符串。
        assertTrue(data.get("createTime").isTextual());

        OffsetDateTime createTime = OffsetDateTime.parse(
                data.get("createTime").asString()
        );

        assertEquals(
                ZoneOffset.ofHours(8),
                createTime.getOffset()
        );

        assertEquals(
                expectedUser.getCreateTime(),
                createTime.toLocalDateTime()
        );

        // 确认不存在敏感信息泄露。
        assertFalse(data.has("password"));
        assertFalse(data.has("passwordHash"));
        assertFalse(data.has("updateTime"));
    }

    /**
     * 验证退出登录成功及客户端 Cookie 删除指令。
     */
    private void assertLogoutSuccess(
            String cookie) throws Exception {

        HttpResponse<String> response = sendTokenRequest(
                "POST",
                "/api/v1/auth/logout",
                cookie
        );

        assertResponse(response, 200, 0, "success");

        // 必须发送 TRADESIM_ACCESS_TOKEN 删除指令，
        // 且 Cookie 作用域与登录时一致。
        long deletionCount = response.headers()
                .allValues("Set-Cookie")
                .stream()
                .filter(value -> value.startsWith("TRADESIM_ACCESS_TOKEN="))
                .filter(value -> {

                    String header = value.toLowerCase(Locale.ROOT);

                    return header.startsWith("tradesim_access_token=;")
                            && header.contains("max-age=0")
                            && header.contains("; path=/api/v1")
                            && header.contains("; httponly")
                            && header.contains("; samesite=lax")
                            && !header.contains("; domain=")
                            && (header.contains("; secure") == secureCookie);
                })
                .count();

        assertEquals(
                1L,
                deletionCount,
                "必须返回正确的会话 Cookie 删除指令"
        );

        // 不允许退出接口额外签发新的会话凭证。
        long sessionCookieCount = response.headers()
                .allValues("Set-Cookie")
                .stream()
                .filter(value -> value.startsWith("TRADESIM_ACCESS_TOKEN="))
                .count();

        assertEquals(1L, sessionCookieCount);
    }

    /**
     * T09：正常获取当前用户信息。
     *
     * 同时验证数据库会话时区和 JSON 时间格式。
     */
    @Test
    void testGetCurrentUser() throws Exception {

        Integer offsetMinutes = jdbcTemplate.queryForObject(
                """
                SELECT TIMESTAMPDIFF(
                    MINUTE,
                    UTC_TIMESTAMP(),
                    NOW()
                )
                """,
                Integer.class
        );

        assertEquals(Integer.valueOf(480), offsetMinutes);
        assertEquals("+08:00", jdbcTemplate.queryForObject("SELECT @@session.time_zone", String.class));

        String cookie = loginAndGetCookie(testUsername);

        // 登录后修改测试用户资料，确认接口重新读取数据库中的角色和时间。
        LocalDateTime createTime = LocalDateTime.of(2026, 12, 1, 9, 0);
        assertEquals(1, jdbcTemplate.update(
                "UPDATE sys_user SET role = ?, create_time = ? WHERE username = ?",
                "ADMIN", createTime, testUsername
        ));

        assertMeSuccess(
                cookie,
                "/api/v1/users/me",
                testUsername
        );
    }

    /**
     * T10：区分缺少凭证与无效凭证。
     */
    @Test
    void testMissingAndInvalidToken() throws Exception {

        // 未携带 Cookie。
        assertMeFailure(
                null,
                ErrorCode.TOKEN_MISSING
        );

        // 携带空 Cookie。
        assertMeFailure(
                "TRADESIM_ACCESS_TOKEN=",
                ErrorCode.TOKEN_MISSING
        );

        // 携带无法匹配真实 Token 的随机凭证。
        assertMeFailure(
                "TRADESIM_ACCESS_TOKEN=" + UUID.randomUUID(),
                ErrorCode.TOKEN_INVALID
        );
    }

    /**
     * T11：用户被停用或删除时，
     * 必须拒绝访问并销毁对应认证会话。
     */
    @Test
    void testDisabledAndDeletedUserToken() throws Exception {

        String cookie = loginAndGetCookie(testUsername);

        // 停用当前测试账户。
        assertEquals(
                1,
                jdbcTemplate.update(
                        "UPDATE sys_user SET status = ? WHERE username = ?",
                        "DISABLED",
                        testUsername
                )
        );

        assertMeFailure(cookie, ErrorCode.USER_DISABLED);

        // 重新启用账户。
        assertEquals(
                1,
                jdbcTemplate.update(
                        "UPDATE sys_user SET status = ? WHERE username = ?",
                        "ACTIVE",
                        testUsername
                )
        );

        // 账户恢复正常后，旧 Token 仍然不能恢复使用。
        assertMeFailure(cookie, ErrorCode.TOKEN_INVALID);

        // 重新登录获得新会话。
        String newCookie = loginAndGetCookie(testUsername);

        // 删除本次测试专用账户。
        assertEquals(
                1,
                jdbcTemplate.update(
                        "DELETE FROM sys_user WHERE username = ?",
                        testUsername
                )
        );

        // 用户已经不存在，原认证会话必须失效。
        assertMeFailure(newCookie, ErrorCode.TOKEN_INVALID);

        assertMeFailure(newCookie, ErrorCode.TOKEN_INVALID);
    }

    /**
     * T12：退出登录、旧凭证重放及重复退出。
     */
    @Test
    void testLogoutLifecycle() throws Exception {

        String cookie = loginAndGetCookie(testUsername);

        // 退出前能够正常访问。
        assertMeSuccess(
                cookie,
                "/api/v1/users/me",
                testUsername
        );

        // 正常退出。
        assertLogoutSuccess(cookie);

        // 客户端不再携带 Cookie。
        assertMeFailure(null, ErrorCode.TOKEN_MISSING);

        // 手动重放已经退出的旧凭证，必须认证失败。
        assertMeFailure(cookie, ErrorCode.TOKEN_INVALID);

        // 重复退出、匿名退出及无效会话退出均返回成功。
        assertLogoutSuccess(cookie);
        assertLogoutSuccess(null);

        assertLogoutSuccess(
                "TRADESIM_ACCESS_TOKEN=" + UUID.randomUUID()
        );
    }

    /**
     * T13：真实 HTTP Token ID 更新及失败登录状态保持。
     */
    @Test
    void testTokenRotationAndPreservation() throws Exception {

        String oldCookie = loginAndGetCookie(testUsername);

        // 使用已有会话再次登录。
        HttpResponse<String> loginResponse =
                sendLogin(testUsername, PASSWORD, oldCookie);

        assertResponse(loginResponse, 200, 0, "success");

        String newCookie = getTokenCookie(loginResponse);

        assertFalse(
                oldCookie.equals(newCookie),
                "重新登录必须更新 Token ID"
        );

        // 旧 Token ID 必须失效。
        assertMeFailure(
                oldCookie,
                ErrorCode.TOKEN_INVALID
        );

        // 新 Token ID 可以正常使用。
        assertMeSuccess(
                newCookie,
                "/api/v1/users/me",
                testUsername
        );

        // 已有会话状态下尝试错误密码登录。
        HttpResponse<String> failedLogin =
                sendLogin(testUsername, "Wrong1234", newCookie);

        assertResponse(
                failedLogin,
                401,
                1004,
                "用户名或密码错误"
        );

        assertNoTokenCookie(failedLogin);

        // 登录失败不能破坏原来有效的认证会话。
        assertMeSuccess(
                newCookie,
                "/api/v1/users/me",
                testUsername
        );
    }

    /**
     * T14：两个用户之间的身份隔离。
     *
     * 即使客户端主动传入另一个用户的 ID，
     * 服务端仍然只能返回 Token 对应的用户信息。
     */
    @Test
    void testUserIdentityIsolation() throws Exception {

        // 创建第二个独立测试账户。
        String otherUsername = "lt_" + UUID.randomUUID()
                .toString()
                .replace("-", "")
                .substring(0, 16);

        assertEquals(0, countUsers(otherUsername));

        RegisterRequest otherRequest = new RegisterRequest();
        otherRequest.setUsername(otherUsername);
        otherRequest.setPassword(PASSWORD);

        userService.register(otherRequest);

        try {

            String cookieA = loginAndGetCookie(testUsername);
            String cookieB = loginAndGetCookie(otherUsername);

            Long userIdA = userMapper
                    .findByUsername(testUsername)
                    .getId();

            Long userIdB = userMapper
                    .findByUsername(otherUsername)
                    .getId();

            assertNotEquals(userIdA, userIdB);

            // 用户 A 尝试指定用户 B 的 ID。
            assertMeSuccess(
                    cookieA,
                    "/api/v1/users/me?userId=" + userIdB,
                    testUsername
            );

            // 用户 B 尝试指定用户 A 的 ID。
            assertMeSuccess(
                    cookieB,
                    "/api/v1/users/me?userId=" + userIdA,
                    otherUsername
            );

            // 用户 A 退出，不应影响用户 B 的会话。
            assertLogoutSuccess(cookieA);

            assertMeFailure(
                    cookieA,
                    ErrorCode.TOKEN_INVALID
            );

            assertMeSuccess(
                    cookieB,
                    "/api/v1/users/me",
                    otherUsername
            );

            assertLogoutSuccess(cookieB);

        } finally {

            // 只删除本次测试创建的第二个账户。
            // 第一个账户继续由原有 @AfterEach 清理。
            jdbcTemplate.update(
                    "DELETE FROM sys_user WHERE username = ?",
                    otherUsername
            );

            assertEquals(0, countUsers(otherUsername));
        }
    }

    @Test
    void rejectsExpiredJwtAndLegacySessionCookie() throws Exception {
        long userId = userMapper.findByUsername(testUsername).getId();
        Instant now = Instant.now();
        String legacy = JWT.create()
                .withSubject(Long.toString(userId))
                .withJWTId(UUID.randomUUID().toString())
                .withIssuedAt(now.minusSeconds(1))
                .withExpiresAt(now.plusSeconds(120))
                .withIssuer("TradeSim")
                .withAudience("TradeSim-Web")
                .sign(Algorithm.HMAC256(Base64.getDecoder().decode(jwtSecret)));
        assertMeFailure("TRADESIM_ACCESS_TOKEN=" + legacy, ErrorCode.TOKEN_INVALID);
        String expired = JWT.create().withClaim("ver", 0)
                .withSubject(Long.toString(userId))
                .withJWTId(UUID.randomUUID().toString())
                .withIssuedAt(now.minusSeconds(1801))
                .withExpiresAt(now.minusSeconds(1))
                .withIssuer("TradeSim")
                .withAudience("TradeSim-Web")
                .sign(Algorithm.HMAC256(Base64.getDecoder().decode(jwtSecret)));
        assertMeFailure("TRADESIM_ACCESS_TOKEN=" + expired, ErrorCode.TOKEN_INVALID);
        assertMeFailure("JSESSIONID=" + UUID.randomUUID(), ErrorCode.TOKEN_MISSING);
        assertLogoutSuccess("TRADESIM_ACCESS_TOKEN=" + expired);
    }

    @Test
    void concurrentAndRepeatedLogoutPersistOneRevocation() throws Exception {
        String cookie = loginAndGetCookie(testUsername);
        String token = cookie.substring(cookie.indexOf('=') + 1);
        var jwt = JWT.decode(token);
        try {
            var request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/v1/auth/logout"))
                    .header("Origin", "http://localhost:5173")
                    .header("Cookie", cookie)
                    .POST(HttpRequest.BodyPublishers.noBody())
                    .build();
            var first = client.sendAsync(request, HttpResponse.BodyHandlers.ofString());
            var second = client.sendAsync(request, HttpResponse.BodyHandlers.ofString());
            CompletableFuture.allOf(first, second).get(20, TimeUnit.SECONDS);
            assertResponse(first.join(), 200, 0, "success");
            assertResponse(second.join(), 200, 0, "success");

            var row = jdbcTemplate.queryForMap(
                    "SELECT expires_at, revoked_at FROM auth_jwt_revocation WHERE jti = ?", jwt.getId());
            assertEquals(jwt.getExpiresAtAsInstant().getEpochSecond(), ((Number) row.get("expires_at")).longValue());
            assertTrue(((Number) row.get("revoked_at")).longValue() > 0);
            assertLogoutSuccess(cookie);
            assertEquals(row, jdbcTemplate.queryForMap(
                    "SELECT expires_at, revoked_at FROM auth_jwt_revocation WHERE jti = ?", jwt.getId()));
            assertMeFailure(cookie, ErrorCode.TOKEN_INVALID);
        } finally {
            jdbcTemplate.update("DELETE FROM auth_jwt_revocation WHERE jti = ?", jwt.getId());
        }
    }

    @Test
    void logoutDatabaseFailurePreservesCookieAndDoesNotReportSuccess() throws Exception {
        String cookie = loginAndGetCookie(testUsername);
        failNextDatabaseConnection();
        var failure = sendTokenRequest("POST", "/api/v1/auth/logout", cookie);
        assertResponse(failure, 503, 1098, "服务暂不可用");
        assertTrue(failure.headers().allValues("Set-Cookie").isEmpty());
        assertMeSuccess(cookie, "/api/v1/users/me", testUsername);
        assertLogoutSuccess(cookie);
        assertMeFailure(cookie, ErrorCode.TOKEN_INVALID);
    }

    @Test
    void testDatabaseConnectionFailureDoesNotInvalidateToken() throws Exception {
        String cookie = loginAndGetCookie(testUsername);

        // 让下一次 JDBC 取连接暂时失败，随后恢复真实连接池，不停止本地数据库。
        failNextDatabaseConnection();
        assertMeFailure(cookie, ErrorCode.SERVICE_UNAVAILABLE);
        assertMeSuccess(cookie, "/api/v1/users/me", testUsername);

        failNextDatabaseConnection();
        String registerBody = jsonMapper.writeValueAsString(Map.of("username", testUsername, "password", PASSWORD));
        HttpResponse<String> response = sendJsonPost("/api/v1/users", registerBody, null);
        assertResponse(response, 503, 1098, "服务暂不可用");
    }

    @Test
    void revocationSurvivesANewApplicationContext() throws Exception {
        String revoked = loginAndGetCookie(testUsername);
        String active = loginAndGetCookie(testUsername);
        assertLogoutSuccess(revoked);

        var restarted = new SpringApplication(TradesimApplication.class);
        restarted.setAdditionalProfiles("test");
        restarted.addInitializers(new TestDatabaseGuard());
        try (var context = (ServletWebServerApplicationContext) restarted.run(
                "--server.port=0", "--server.address=127.0.0.1")) {
            int newPort = context.getWebServer().getPort();
            var activeResponse = readMe(newPort, active);
            assertEquals(200, activeResponse.statusCode());
            var activeBody = jsonMapper.readTree(activeResponse.body());
            assertEquals(0, activeBody.path("code").asInt());
            assertEquals(testUsername, activeBody.path("data").path("username").asString());
            assertResponse(readMe(newPort, revoked), 401, 1007, "登录凭证无效或过期");
        }
    }

    @Test
    void authenticationLogsExcludeCredentials(CapturedOutput output) throws Exception {
        String cookie = loginAndGetCookie(testUsername);
        assertMeFailure(cookie + "changed", ErrorCode.TOKEN_INVALID);
        assertLogoutSuccess(cookie);

        String token = cookie.substring(cookie.indexOf('=') + 1);
        assertFalse(output.getAll().contains(token), "JWT leaked to the application log");
        assertFalse(output.getAll().contains(PASSWORD), "Password leaked to the application log");
        assertFalse(output.getAll().contains(jwtSecret), "Signing key leaked to the application log");
    }

    private HttpResponse<String> readMe(int targetPort, String cookie) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + targetPort + "/api/v1/users/me"))
                .header("Cookie", cookie)
                .GET()
                .build();
        return client.send(request, HttpResponse.BodyHandlers.ofString());
    }

    private void failNextDatabaseConnection() throws Exception {
        doThrow(new SQLTransientConnectionException("synthetic-jdbc-diagnostic", "08001"))
                .doCallRealMethod()
                .when(dataSource)
                .getConnection();
    }

}
