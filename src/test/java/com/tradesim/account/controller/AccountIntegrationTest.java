package com.tradesim.account.controller;

import com.tradesim.account.mapper.AccountMapper;
import com.tradesim.user.dto.RegisterRequest;
import com.tradesim.user.entity.SysUser;
import com.tradesim.user.mapper.UserMapper;
import com.tradesim.user.service.UserService;
import com.tradesim.testing.IsolatedDatabaseTest;
import com.tradesim.testing.JwtCookieFixtures;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static com.tradesim.testing.TrustedOriginRequests.ORIGIN;
import static org.junit.jupiter.api.Assertions.*;

/**
 * 模拟证券账户真实 HTTP 集成测试。
 *
 * 仅允许在本地隔离测试数据库 trade_sim_test 运行。
 * 使用独立的随机测试用户，测试结束后主动清理数据。
 */
@IsolatedDatabaseTest
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "tradesim.jwt.cookie-secure=false"
)
class AccountIntegrationTest {

    @LocalServerPort
    private int port;

    @Autowired
    private UserService userService;

    @Autowired
    private UserMapper userMapper;

    @Autowired
    private AccountMapper accountMapper;

    private final JwtCookieFixtures jwtCookies = new JwtCookieFixtures();

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private TransactionTemplate transactionTemplate;

    private static final String ACCOUNT_URL =
            "/api/v1/accounts";

    private static final String ACCOUNT_ME_URL = ACCOUNT_URL + "/me";

    private static final String ACCOUNT_CLOSE_URL = ACCOUNT_ME_URL + "/close";

    private static final String PASSWORD = "Trade1234";

    private static final String VALID_BODY =
            """
            {
                "accountName": "测试证券账户"
            }
            """;

    private final JsonMapper jsonMapper =
            JsonMapper.builder().build();

    private final HttpClient client = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .build();

    private final List<TestUser> createdUsers = new ArrayList<>();

    private record TestUser(Long id, String username) {
    }

    private Long userId;
    private String cookie;

    /**
     * 每个测试创建独立用户并登录。
     */
    @BeforeEach
    void setUp() throws Exception {

        TestUser user = createUser();
        userId = user.id();
        cookie = login(user.username());
    }

    /**
     * 先清理证券账户，再清理所属用户。
     *
     * HTTP 请求运行在独立服务端线程，
     * 不能依靠测试方法上的事务回滚。
     */
    @AfterEach
    void cleanUp() {
        jwtCookies.cleanUp(jdbcTemplate);

        if (createdUsers.isEmpty()) {
            return;
        }

        transactionTemplate.executeWithoutResult(transaction -> {
            for (TestUser user : createdUsers) {
                jdbcTemplate.update(
                        """
                        DELETE a FROM trade_account a
                        JOIN sys_user u ON u.id = a.user_id
                        WHERE u.id = ? AND BINARY u.username = ?
                        """,
                        user.id(), user.username()
                );

                int removedUsers = jdbcTemplate.update(
                        """
                        DELETE FROM sys_user
                        WHERE id = ? AND BINARY username = ?
                        """,
                        user.id(), user.username()
                );
                assertEquals(1, removedUsers, "未删除已登记的测试用户 " + user.id());

                assertEquals(0, jdbcTemplate.queryForObject(
                        "SELECT COUNT(*) FROM trade_account WHERE user_id = ?",
                        Integer.class, user.id()
                ), "测试账户清理后仍有残留 " + user.id());
                assertEquals(0, jdbcTemplate.queryForObject(
                        "SELECT COUNT(*) FROM sys_user WHERE id = ? OR BINARY username = ?",
                        Integer.class, user.id(), user.username()
                ), "测试用户清理后仍有残留 " + user.id());
            }
        });
    }

    /**
     * 使用现有注册业务创建测试用户，确认成功后才登记清理。
     */
    private TestUser createUser() {
        String username = "at_" + UUID.randomUUID()
                .toString()
                .replace("-", "")
                .substring(0, 16);

        RegisterRequest request = new RegisterRequest();
        request.setUsername(username);
        request.setPassword(PASSWORD);
        TestUser user = transactionTemplate.execute(transaction -> {
            userService.register(request);

            SysUser saved = userMapper.findByUsername(username);
            assertNotNull(saved, "注册成功后未找到测试用户");
            assertNotNull(saved.getId(), "测试用户没有主键");
            assertEquals(username, saved.getUsername());
            return new TestUser(saved.getId(), saved.getUsername());
        });
        createdUsers.add(user);
        return user;
    }

    /**
     * 使用真实登录接口获取 TRADESIM_ACCESS_TOKEN。
     */
    private String login(String username) throws Exception {

        String body = jsonMapper.writeValueAsString(
                Map.of(
                        "username", username,
                        "password", PASSWORD
                )
        );

        HttpResponse<String> response = send(
                "POST",
                "/api/v1/auth/login",
                body,
                null
        );

        assertResponse(response, 200, 0);

        return jwtCookies.track(response.headers()
                .allValues("Set-Cookie")
                .stream()
                .filter(value ->
                        value.startsWith("TRADESIM_ACCESS_TOKEN="))
                .findFirst()
                .orElseThrow()
                .split(";", 2)[0]);
    }

    /**
     * 构建真实 HTTP 请求。
     */
    private HttpRequest.Builder requestBuilder(
            String method,
            String path,
            String body,
            String sessionCookie) {

        HttpRequest.Builder builder = HttpRequest.newBuilder()
                .uri(URI.create(
                        "http://localhost:" + port + path
                ))
                .timeout(Duration.ofSeconds(15))
                .header("Accept", "application/json");

        if (sessionCookie != null) {
            builder.header("Cookie", sessionCookie);
        }

        // POST、PATCH 均支持 JSON 请求体
        if ("POST".equals(method) || "PATCH".equals(method)) {

            builder.header("Content-Type", "application/json");

            builder.method(
                    method,
                    body == null
                            ? HttpRequest.BodyPublishers.noBody()
                            : HttpRequest.BodyPublishers.ofString(body)
            );

        } else if ("GET".equals(method)) {

            builder.GET();

        } else {

            throw new IllegalArgumentException(
                    "不支持的测试请求方法：" + method
            );
        }

        return builder;
    }

    /**
     * 发送 HTTP 请求。
     */
    private HttpResponse<String> send(
            String method,
            String path,
            String body,
            String sessionCookie) throws Exception {

        return client.send(buildRequest(method, path, body, sessionCookie), HttpResponse.BodyHandlers.ofString());
    }

    private HttpRequest buildRequest(String method, String path, String body, String sessionCookie) {
        HttpRequest.Builder builder = requestBuilder(method, path, body, sessionCookie);
        if (!"GET".equals(method)) {
            builder.header("Origin", ORIGIN);
        }
        return builder.build();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "", "null", "https://example.invalid", "http://localhost:5174",
            "http://localhost:5173/", "http://localhost:5173, http://localhost:5173"
    })
    void rejectsUntrustedOriginWithoutChangingAccount(String origin) throws Exception {
        assertResponse(send("POST", ACCOUNT_URL, VALID_BODY, cookie), 201, 0);
        JsonNode before = assertResponse(send("GET", ACCOUNT_ME_URL, null, cookie), 200, 0);

        HttpRequest.Builder rename = requestBuilder("PATCH", ACCOUNT_ME_URL,
                "{\"accountName\":\"另一个名称\"}", cookie);
        if (!origin.isEmpty()) {
            rename.header("Origin", origin);
        }
        rename.header("X-Forwarded-Host", "localhost:5173");
        assertCsrfRejected(rename);

        assertEquals(before, assertResponse(send("GET", ACCOUNT_ME_URL, null, cookie), 200, 0));
    }

    @Test
    void rejectsRepeatedOriginBeforeClosingAccount() throws Exception {
        assertResponse(send("POST", ACCOUNT_URL, VALID_BODY, cookie), 201, 0);
        JsonNode before = assertResponse(send("GET", ACCOUNT_ME_URL, null, cookie), 200, 0);

        assertCsrfRejected(requestBuilder("POST", ACCOUNT_CLOSE_URL, null, cookie)
                .header("Origin", ORIGIN).header("Origin", ORIGIN));

        assertEquals(before, assertResponse(send("GET", ACCOUNT_ME_URL, null, cookie), 200, 0));
    }

    @Test
    void rejectsUntrustedLoginRegistrationAndLogoutBeforeSessionOrBusinessChanges() throws Exception {
        TestUser user = createUser();
        String loginBody = jsonMapper.writeValueAsString(Map.of("username", user.username(), "password", PASSWORD));
        assertCsrfRejected(requestBuilder("POST", "/api/v1/auth/login", loginBody, null));

        String blockedUser = "csrf_" + UUID.randomUUID().toString().replace("-", "").substring(0, 14);
        String registerBody = jsonMapper.writeValueAsString(Map.of("username", blockedUser, "password", PASSWORD));
        try {
            assertCsrfRejected(requestBuilder("POST", "/api/v1/users", registerBody, null));
            assertNull(userMapper.findByUsername(blockedUser));
        } finally {
            jdbcTemplate.update("DELETE FROM sys_user WHERE BINARY username = ?", blockedUser);
        }

        assertCsrfRejected(requestBuilder("POST", "/api/v1/auth/logout", null, cookie));
        assertResponse(send("GET", "/api/v1/users/me", null, cookie), 200, 0);
    }

    @Test
    void checksOriginBeforeMvcRejectsRequestMediaType() throws Exception {
        assertCsrfRejected(requestBuilder("POST", ACCOUNT_URL, VALID_BODY, cookie)
                .setHeader("Content-Type", "text/plain"));
        assertCsrfRejected(requestBuilder("PATCH", ACCOUNT_ME_URL, "accountName=%", cookie)
                .setHeader("Content-Type", "application/x-www-form-urlencoded"));
    }

    @Test
    void safeMethodsKeepNormalHandlingWithoutOrigin() throws Exception {
        assertResponse(send("GET", ACCOUNT_ME_URL, null, cookie), 404, 2002);
        for (String method : List.of("HEAD", "OPTIONS")) {
            var request = requestBuilder("GET", "/api/v1/users/me", null, cookie)
                    .method(method, HttpRequest.BodyPublishers.noBody()).build();
            var response = client.send(request, HttpResponse.BodyHandlers.discarding());
            assertEquals(200, response.statusCode());
            assertTrue(response.headers().firstValue("Access-Control-Allow-Origin").isEmpty());
        }
    }

    private void assertCsrfRejected(HttpRequest.Builder request) throws Exception {
        var response = client.send(request.build(), HttpResponse.BodyHandlers.ofString());
        assertResponse(response, 403, 1008);
        assertTrue(response.headers().allValues("Set-Cookie").isEmpty());
        assertTrue(response.headers().allValues("Access-Control-Allow-Origin").isEmpty());
    }

    /**
     * 验证统一响应契约。
     */
    private JsonNode assertResponse(
            HttpResponse<String> response,
            int httpStatus,
            int code) throws Exception {

        assertEquals(httpStatus, response.statusCode());

        JsonNode json = jsonMapper.readTree(response.body());

        assertEquals(code, json.get("code").asInt());

        assertTrue(json.has("message"));
        assertTrue(json.has("data"));

        assertTrue(
                response.headers()
                        .firstValue("Cache-Control")
                        .orElse("")
                        .contains("no-store")
        );

        if (code != 0) {

            assertTrue(json.get("data").isNull());
        }

        return json;
    }

    /**
     * 验证未开户查询、正常开户、账户查询、重复开户。
     */
    @Test
    void shouldOpenAndQueryAccount() throws Exception {

        // 未开户
        assertResponse(
                send("GET", ACCOUNT_URL + "/me", null, cookie),
                404,
                2002
        );

        // 开户，验证去除首尾空白
        JsonNode opened = assertResponse(
                send(
                        "POST",
                        ACCOUNT_URL,
                        """
                        {
                            "accountName": "  我的模拟账户  "
                        }
                        """,
                        cookie
                ),
                201,
                0
        );

        assertTrue(opened.get("data").isNull());

        // 查询本人账户
        JsonNode data = assertResponse(
                send("GET", ACCOUNT_URL + "/me", null, cookie),
                200,
                0
        ).get("data");

        assertTrue(data.get("id").isTextual());

        assertEquals(
                accountMapper.findByUserId(userId)
                        .getId()
                        .toString(),
                data.get("id").asText()
        );

        assertEquals(
                "我的模拟账户",
                data.get("accountName").asText()
        );

        assertEquals("ACTIVE", data.get("status").asText());

        assertTrue(data.get("closeTime").isNull());

        assertFalse(data.has("userId"));

        // 验证时间包含 +08:00 偏移量
        assertEquals(
                ZoneOffset.ofHours(8),
                OffsetDateTime.parse(
                        data.get("createTime").asText()
                ).getOffset()
        );

        assertEquals(
                ZoneOffset.ofHours(8),
                OffsetDateTime.parse(
                        data.get("updateTime").asText()
                ).getOffset()
        );

        // 重复开户
        assertResponse(
                send("POST", ACCOUNT_URL, VALID_BODY, cookie),
                409,
                2001
        );
    }

    /**
     * 验证非法账户名称和严格 JSON 校验。
     */
    @Test
    void shouldRejectInvalidRequest() throws Exception {

        List<String> invalidBodies = List.of(
                "{}",
                "{\"accountName\":null}",
                "{\"accountName\":\"\"}",
                "{\"accountName\":\"   \"}",
                "{\"accountName\":\"\\t\\n\"}",
                "{\"accountName\":\"" + "a".repeat(31) + "\"}",
                "{\"accountName\":\"" + "😀".repeat(16) + "\"}",
                "{\"accountName\":\"\\u0000\"}",
                "{\"accountName\":\"测试账户\",\"id\":1}",
                "{\"accountName\":\"测试账户\",\"userId\":1}",
                "{\"accountName\":\"测试账户\",\"status\":\"ACTIVE\"}"
        );

        for (String body : invalidBodies) {

            assertResponse(
                    send("POST", ACCOUNT_URL, body, cookie),
                    400,
                    1001
            );
        }

        // 空请求体
        assertResponse(
                send("POST", ACCOUNT_URL, null, cookie),
                400,
                1001
        );

        // JSON 数据类型错误
        assertResponse(
                send(
                        "POST",
                        ACCOUNT_URL,
                        "{\"accountName\":123}",
                        cookie
                ),
                400,
                1002
        );

        assertNull(accountMapper.findByUserId(userId));

        // 去除首尾空白后正好30个字符，应允许开户
        String validName = "a".repeat(30);

        assertResponse(
                send(
                        "POST",
                        ACCOUNT_URL,
                        jsonMapper.writeValueAsString(
                                Map.of(
                                        "accountName",
                                        "  " + validName + "  "
                                )
                        ),
                        cookie
                ),
                201,
                0
        );

        assertEquals(
                validName,
                accountMapper.findByUserId(userId)
                        .getAccountName()
        );
    }

    /**
     * 验证未登录与无效 Session。
     */
    @Test
    void shouldRequireAuthentication() throws Exception {

        assertResponse(
                send("POST", ACCOUNT_URL, VALID_BODY, null),
                401,
                1006
        );

        assertResponse(
                send("GET", ACCOUNT_URL + "/me", null, null),
                401,
                1006
        );

        String invalidCookie = "TRADESIM_ACCESS_TOKEN=invalid-session";

        assertResponse(
                send(
                        "POST",
                        ACCOUNT_URL,
                        VALID_BODY,
                        invalidCookie
                ),
                401,
                1007
        );

        assertResponse(
                send(
                        "GET",
                        ACCOUNT_URL + "/me",
                        null,
                        invalidCookie
                ),
                401,
                1007
        );

        assertNull(accountMapper.findByUserId(userId));
    }

    /**
     * 验证用户停用后不能继续开户，
     * 且原认证 Session 被销毁。
     */
    @Test
    void shouldRejectDisabledUser() throws Exception {

        jdbcTemplate.update(
                """
                UPDATE sys_user
                SET status = 'DISABLED'
                WHERE id = ?
                """,
                userId
        );

        assertResponse(
                send("POST", ACCOUNT_URL, VALID_BODY, cookie),
                403,
                1005
        );

        // 原 Session 已经失效
        assertResponse(
                send("GET", ACCOUNT_URL + "/me", null, cookie),
                401,
                1007
        );

        assertNull(accountMapper.findByUserId(userId));
    }

    /**
     * 验证用户只能操作自己的证券账户。
     */
    @Test
    void shouldIsolateUserAccounts() throws Exception {

        // 第一个用户正常开户
        assertResponse(
                send("POST", ACCOUNT_URL, VALID_BODY, cookie),
                201,
                0
        );

        // 创建第二个用户并登录
        TestUser secondUser = createUser();
        String secondCookie = login(secondUser.username());
        Long secondUserId = secondUser.id();

        // 第二个用户未开户，不能通过查询参数访问他人账户
        assertResponse(
                send(
                        "GET",
                        ACCOUNT_URL + "/me?userId=" + userId,
                        null,
                        secondCookie
                ),
                404,
                2002
        );

        // 不能在请求体中指定其他用户ID
        assertResponse(
                send(
                        "POST",
                        ACCOUNT_URL,
                        """
                        {
                            "accountName": "越权测试",
                            "userId": %d
                        }
                        """.formatted(userId),
                        secondCookie
                ),
                400,
                1001
        );

        // 第二个用户申请自己的证券账户
        assertResponse(
                send(
                        "POST",
                        ACCOUNT_URL,
                        "{\"accountName\":\"第二个用户账户\"}",
                        secondCookie
                ),
                201,
                0
        );

        JsonNode data = assertResponse(
                send(
                        "GET",
                        ACCOUNT_URL + "/me?userId=" + userId,
                        null,
                        secondCookie
                ),
                200,
                0
        ).get("data");

        // 即使传入他人的查询参数，仍只能查询本人账户
        assertEquals(
                accountMapper.findByUserId(secondUserId)
                        .getId()
                        .toString(),
                data.get("id").asText()
        );

        assertEquals(
                "第二个用户账户",
                data.get("accountName").asText()
        );

        assertEquals(
                "测试证券账户",
                accountMapper.findByUserId(userId)
                        .getAccountName()
        );
    }

    /**
     * 验证两个并发开户请求只能成功一个。
     */
    @Test
    void shouldPreventConcurrentOpening() throws Exception {

        HttpRequest request1 = buildRequest(
                "POST",
                ACCOUNT_URL,
                VALID_BODY,
                cookie
        );

        HttpRequest request2 = buildRequest(
                "POST",
                ACCOUNT_URL,
                VALID_BODY,
                cookie
        );

        // 异步发送两个真实 HTTP 请求
        CompletableFuture<HttpResponse<String>> future1 =
                client.sendAsync(
                        request1,
                        HttpResponse.BodyHandlers.ofString()
                );

        CompletableFuture<HttpResponse<String>> future2 =
                client.sendAsync(
                        request2,
                        HttpResponse.BodyHandlers.ofString()
                );

        // 等待两个请求均处理完成后再检查结果
        CompletableFuture.allOf(future1, future2)
                .get(20, TimeUnit.SECONDS);

        HttpResponse<String> response1 = future1.get();
        HttpResponse<String> response2 = future2.get();

        List<Integer> statuses = List.of(
                response1.statusCode(),
                response2.statusCode()
        );

        assertTrue(statuses.contains(201));
        assertTrue(statuses.contains(409));

        for (HttpResponse<String> response
                : List.of(response1, response2)) {

            if (response.statusCode() == 201) {

                assertResponse(response, 201, 0);

            } else {

                assertResponse(response, 409, 2001);
            }
        }

        // 数据库中最终只能存在一条证券账户记录
        assertEquals(
                1,
                jdbcTemplate.queryForObject(
                        """
                        SELECT COUNT(*)
                        FROM trade_account
                        WHERE user_id = ?
                        """,
                        Integer.class,
                        userId
                )
        );
    }

    /**
     * 验证已销户的历史账户仍然可查询，
     * 并且不能重新开户。
     *
     * 本测试直接构造历史销户记录，
     * 用于独立验证查询与禁止重新开户的既有行为。
     */
    @Test
    void shouldPreserveClosedAccount() throws Exception {

        assertResponse(
                send("POST", ACCOUNT_URL, VALID_BODY, cookie),
                201,
                0
        );

        jdbcTemplate.update(
                """
                UPDATE trade_account
                SET status = 'CLOSED',
                    close_time = CURRENT_TIMESTAMP
                WHERE user_id = ?
                """,
                userId
        );

        JsonNode data = assertResponse(
                send("GET", ACCOUNT_URL + "/me", null, cookie),
                200,
                0
        ).get("data");

        assertEquals("CLOSED", data.get("status").asText());

        assertFalse(data.get("closeTime").isNull());

        assertEquals(
                ZoneOffset.ofHours(8),
                OffsetDateTime.parse(
                        data.get("closeTime").asText()
                ).getOffset()
        );

        assertResponse(
                send("POST", ACCOUNT_URL, VALID_BODY, cookie),
                409,
                2001
        );
    }

    // =========================================================
    // 第二批：A003 修改账户名称、A004 申请销户
    // =========================================================

    /** 构造合法的账户名称 JSON，避免手工拼接转义字符。 */
    private String renameBody(String name) {
        return jsonMapper.writeValueAsString(Map.of("accountName", name));
    }

    /** 通过真实 HTTP 接口取得当前账户快照。 */
    private JsonNode queryAccount(String sessionCookie) throws Exception {
        return assertResponse(
                send("GET", ACCOUNT_ME_URL, null, sessionCookie),
                200, 0
        ).get("data");
    }

    /** 验证 A003、A004 成功响应的完整契约。 */
    private void assertLifecycleSuccess(HttpResponse<String> response)
            throws Exception {
        JsonNode json = assertResponse(response, 200, 0);
        assertEquals("success", json.get("message").asText());
        assertTrue(json.get("data").isNull());
    }

    /** 为当前测试用户开立证券账户。 */
    private void openTestAccount() throws Exception {
        JsonNode opened = assertResponse(
                send("POST", ACCOUNT_URL, VALID_BODY, cookie), 201, 0
        );
        assertTrue(opened.get("data").isNull());
    }

    /** 验证名称规范化、正常修改和相同名称更新。 */
    @Test
    void shouldRenameAccountAndAcceptSameName() throws Exception {
        openTestAccount();
        JsonNode before = queryAccount(cookie);

        assertLifecycleSuccess(send(
                "PATCH", ACCOUNT_ME_URL,
                renameBody("  新的长期投资账户  "), cookie
        ));

        JsonNode renamed = queryAccount(cookie);
        assertEquals("新的长期投资账户", renamed.get("accountName").asText());
        assertEquals(before.get("id"), renamed.get("id"));
        assertEquals(before.get("createTime"), renamed.get("createTime"));
        assertEquals("ACTIVE", renamed.get("status").asText());
        assertTrue(renamed.get("closeTime").isNull());

        // DATETIME 精度为秒，跨过时间边界以检测无意义的时间刷新。
        Thread.sleep(1100);
        assertLifecycleSuccess(send(
                "PATCH", ACCOUNT_ME_URL, renameBody("新的长期投资账户"), cookie
        ));
        assertEquals(renamed, queryAccount(cookie));
    }

    /** 验证非法名称、错误 JSON 类型及受保护字段。 */
    @Test
    void shouldRejectInvalidRenameRequest() throws Exception {
        openTestAccount();
        JsonNode before = queryAccount(cookie);

        List<String> invalidBodies = List.of(
                "{}",
                "{\"accountName\":null}",
                "{\"accountName\":\"\"}",
                "{\"accountName\":\"   \"}",
                "{\"accountName\":\"\\t\\n\"}",
                renameBody("a".repeat(31)),
                renameBody("😀".repeat(16)),
                "{\"accountName\":\"\\u0000\"}",
                "{\"accountName\":\"新名称\",\"id\":1}",
                "{\"accountName\":\"新名称\",\"userId\":1}",
                "{\"accountName\":\"新名称\",\"status\":\"CLOSED\"}",
                "{\"accountName\":\"新名称\",\"createTime\":\"2026-01-01\"}",
                "{\"accountName\":\"新名称\",\"updateTime\":null}",
                "{\"accountName\":\"新名称\",\"closeTime\":null}"
        );

        for (String body : invalidBodies) {
            assertResponse(send("PATCH", ACCOUNT_ME_URL, body, cookie), 400, 1001);
        }

        assertResponse(send("PATCH", ACCOUNT_ME_URL, null, cookie), 400, 1001);

        for (String body : List.of(
                "{\"accountName\":123}",
                "{\"accountName\":true}",
                "{\"accountName\":[]}",
                "{\"accountName\":\"新名称\",}"
        )) {
            assertResponse(send("PATCH", ACCOUNT_ME_URL, body, cookie), 400, 1002);
        }

        // 非法请求不得改变原始账户记录。
        assertEquals(before, queryAccount(cookie));

        String maxName = "a".repeat(30);
        assertLifecycleSuccess(send(
                "PATCH", ACCOUNT_ME_URL, renameBody("  " + maxName + "  "), cookie
        ));
        assertEquals(maxName, queryAccount(cookie).get("accountName").asText());
    }

    /** 未开户时，修改名称和销户均返回 404/2002。 */
    @Test
    void shouldRejectLifecycleOperationsWithoutAccount() throws Exception {
        assertResponse(send(
                "PATCH", ACCOUNT_ME_URL, renameBody("新账户名称"), cookie
        ), 404, 2002);
        assertResponse(send("POST", ACCOUNT_CLOSE_URL, null, cookie), 404, 2002);
        assertNull(accountMapper.findByUserId(userId));
    }

    /** 验证完整销户生命周期、重复销户及历史记录保留。 */
    @Test
    void shouldCloseAccountAndPreserveHistory() throws Exception {
        openTestAccount();
        JsonNode before = queryAccount(cookie);

        assertLifecycleSuccess(send("POST", ACCOUNT_CLOSE_URL, null, cookie));
        JsonNode closed = queryAccount(cookie);

        assertEquals(before.get("id"), closed.get("id"));
        assertEquals(before.get("accountName"), closed.get("accountName"));
        assertEquals(before.get("createTime"), closed.get("createTime"));
        assertEquals("CLOSED", closed.get("status").asText());
        assertFalse(closed.get("closeTime").isNull());
        assertEquals(ZoneOffset.ofHours(8),
                OffsetDateTime.parse(closed.get("closeTime").asText()).getOffset());

        // 跨过时间精度边界，验证重复销户不覆盖首次销户时间。
        Thread.sleep(1100);
        assertLifecycleSuccess(send("POST", ACCOUNT_CLOSE_URL, null, cookie));
        assertEquals(closed, queryAccount(cookie));

        assertResponse(send(
                "PATCH", ACCOUNT_ME_URL, renameBody("销户后尝试修改"), cookie
        ), 409, 2003);

        // 已销户账户即使提交相同名称也应拒绝修改。
        assertResponse(send(
                "PATCH", ACCOUNT_ME_URL,
                renameBody(closed.get("accountName").asText()), cookie
        ), 409, 2003);

        assertResponse(send("POST", ACCOUNT_URL, VALID_BODY, cookie), 409, 2001);
        assertEquals(closed, queryAccount(cookie));
        assertEquals(1, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM trade_account WHERE user_id = ?",
                Integer.class, userId
        ));
    }

    /** 验证未登录及伪造 Session 均不能修改或销户。 */
    @Test
    void shouldRequireAuthenticationForLifecycleOperations() throws Exception {
        openTestAccount();
        JsonNode before = queryAccount(cookie);

        assertResponse(send("PATCH", ACCOUNT_ME_URL, renameBody("新名称"), null),
                401, 1006);
        assertResponse(send("POST", ACCOUNT_CLOSE_URL, null, null), 401, 1006);

        String invalidCookie = "TRADESIM_ACCESS_TOKEN=invalid-session";
        assertResponse(send(
                "PATCH", ACCOUNT_ME_URL, renameBody("新名称"), invalidCookie
        ), 401, 1007);
        assertResponse(send("POST", ACCOUNT_CLOSE_URL, null, invalidCookie), 401, 1007);
        assertEquals(before, queryAccount(cookie));
    }

    /** 独立验证停用用户调用 A003、A004，以及旧 Session 失效。 */
    @Test
    void shouldRejectDisabledUserLifecycleOperations() throws Exception {
        openTestAccount();
        JsonNode before = queryAccount(cookie);

        jdbcTemplate.update("UPDATE sys_user SET status = 'DISABLED' WHERE id = ?", userId);
        assertResponse(send(
                "PATCH", ACCOUNT_ME_URL, renameBody("非法修改"), cookie
        ), 403, 1005);
        assertResponse(send("POST", ACCOUNT_CLOSE_URL, null, cookie), 401, 1007);

        // 恢复并重新登录，再次停用，独立验证 A004 的认证行为。
        jdbcTemplate.update("UPDATE sys_user SET status = 'ACTIVE' WHERE id = ?", userId);
        String username = createdUsers.get(0).username();
        cookie = login(username);
        jdbcTemplate.update("UPDATE sys_user SET status = 'DISABLED' WHERE id = ?", userId);
        assertResponse(send("POST", ACCOUNT_CLOSE_URL, null, cookie), 403, 1005);
        assertResponse(send(
                "PATCH", ACCOUNT_ME_URL, renameBody("非法修改"), cookie
        ), 401, 1007);

        jdbcTemplate.update("UPDATE sys_user SET status = 'ACTIVE' WHERE id = ?", userId);
        assertResponse(send("GET", ACCOUNT_ME_URL, null, cookie), 401, 1007);
        cookie = login(username);
        assertEquals(before, queryAccount(cookie));
    }

    /** 用户 B 不能通过 Query 或 JSON 指定用户 A 并操作其账户。 */
    @Test
    void shouldIsolateAccountLifecycleOperations() throws Exception {
        openTestAccount();
        JsonNode accountA = queryAccount(cookie);

        TestUser userB = createUser();
        String cookieB = login(userB.username());

        assertResponse(send(
                "PATCH", ACCOUNT_ME_URL + "?userId=" + userId,
                renameBody("越权修改"), cookieB
        ), 404, 2002);
        assertResponse(send(
                "POST", ACCOUNT_CLOSE_URL + "?userId=" + userId, null, cookieB
        ), 404, 2002);

        assertResponse(send("POST", ACCOUNT_URL, renameBody("用户B账户"), cookieB),
                201, 0);
        assertResponse(send(
                "PATCH", ACCOUNT_ME_URL,
                """
                {
                    "accountName": "越权修改",
                    "userId": %d
                }
                """.formatted(userId), cookieB
        ), 400, 1001);

        // 额外 Query 参数不参与身份认证，实际操作仍然只针对 B。
        assertLifecycleSuccess(send(
                "PATCH", ACCOUNT_ME_URL + "?userId=" + userId,
                renameBody("用户B新账户名称"), cookieB
        ));
        assertEquals("用户B新账户名称", queryAccount(cookieB).get("accountName").asText());
        assertLifecycleSuccess(send(
                "POST", ACCOUNT_CLOSE_URL + "?userId=" + userId, null, cookieB
        ));
        assertEquals("CLOSED", queryAccount(cookieB).get("status").asText());
        assertEquals(accountA, queryAccount(cookie));
    }

    /** 两个并发销户请求均可成功，但只发生一次状态转换。 */
    @Test
    void shouldHandleConcurrentClosing() throws Exception {
        openTestAccount();
        JsonNode before = queryAccount(cookie);
        HttpRequest first = buildRequest("POST", ACCOUNT_CLOSE_URL, null, cookie);
        HttpRequest second = buildRequest("POST", ACCOUNT_CLOSE_URL, null, cookie);

        var future1 = client.sendAsync(first, HttpResponse.BodyHandlers.ofString());
        var future2 = client.sendAsync(second, HttpResponse.BodyHandlers.ofString());
        CompletableFuture.allOf(future1, future2).get(20, TimeUnit.SECONDS);

        assertLifecycleSuccess(future1.get());
        assertLifecycleSuccess(future2.get());
        JsonNode closed = queryAccount(cookie);
        assertEquals("CLOSED", closed.get("status").asText());
        assertFalse(closed.get("closeTime").isNull());
        assertEquals(before.get("id"), closed.get("id"));
        assertEquals(before.get("accountName"), closed.get("accountName"));
        assertEquals(before.get("createTime"), closed.get("createTime"));
        assertEquals(1, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM trade_account WHERE user_id = ?",
                Integer.class, userId
        ));

        Thread.sleep(1100);
        assertLifecycleSuccess(send("POST", ACCOUNT_CLOSE_URL, null, cookie));
        assertEquals(closed, queryAccount(cookie));
    }

    /** 并发修改与销户：根据实际响应校验合法的最终业务状态。 */
    @Test
    void shouldKeepStateConsistentDuringRenameAndClose() throws Exception {
        openTestAccount();
        JsonNode before = queryAccount(cookie);
        String oldName = before.get("accountName").asText();
        String newName = "并发修改名称";

        HttpRequest rename = buildRequest(
                "PATCH", ACCOUNT_ME_URL, renameBody(newName), cookie
        );
        HttpRequest close = buildRequest("POST", ACCOUNT_CLOSE_URL, null, cookie);
        var renameFuture = client.sendAsync(rename, HttpResponse.BodyHandlers.ofString());
        var closeFuture = client.sendAsync(close, HttpResponse.BodyHandlers.ofString());
        CompletableFuture.allOf(renameFuture, closeFuture).get(20, TimeUnit.SECONDS);

        var renameResponse = renameFuture.get();
        var closeResponse = closeFuture.get();
        assertLifecycleSuccess(closeResponse);

        JsonNode finalAccount = queryAccount(cookie);
        assertEquals("CLOSED", finalAccount.get("status").asText());
        assertFalse(finalAccount.get("closeTime").isNull());

        if (renameResponse.statusCode() == 200) {
            // 修改先完成：最终销户记录应保留新名称。
            assertLifecycleSuccess(renameResponse);
            assertEquals(newName, finalAccount.get("accountName").asText());
        } else {
            // 销户先完成：修改被拒绝，保留原名称。
            assertResponse(renameResponse, 409, 2003);
            assertEquals(oldName, finalAccount.get("accountName").asText());
        }

        assertEquals(before.get("id"), finalAccount.get("id"));
        assertEquals(before.get("createTime"), finalAccount.get("createTime"));
        assertEquals(1, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM trade_account WHERE user_id = ?",
                Integer.class, userId
        ));
        assertResponse(send(
                "PATCH", ACCOUNT_ME_URL, renameBody("销户后修改"), cookie
        ), 409, 2003);
        assertEquals(finalAccount, queryAccount(cookie));
    }

}
