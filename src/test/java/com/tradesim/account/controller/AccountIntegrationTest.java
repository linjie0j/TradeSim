package com.tradesim.account.controller;

import com.tradesim.account.mapper.AccountMapper;
import com.tradesim.user.dto.RegisterRequest;
import com.tradesim.user.entity.SysUser;
import com.tradesim.user.mapper.UserMapper;
import com.tradesim.user.service.UserService;
import com.tradesim.testing.IsolatedDatabaseTest;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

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

import static org.junit.jupiter.api.Assertions.*;

/**
 * 模拟证券账户真实 HTTP 集成测试。
 *
 * 仅允许在本地开发数据库运行。
 * 使用独立的随机测试用户，测试结束后主动清理数据。
 */
@IsolatedDatabaseTest
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "server.servlet.session.cookie.secure=false"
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

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private TransactionTemplate transactionTemplate;

    private static final String ACCOUNT_URL =
            "/api/v1/accounts";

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
     * 使用真实登录接口获取 JSESSIONID。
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

        return response.headers()
                .allValues("Set-Cookie")
                .stream()
                .filter(value ->
                        value.startsWith("JSESSIONID="))
                .findFirst()
                .orElseThrow()
                .split(";", 2)[0];
    }

    /**
     * 构建真实 HTTP 请求。
     */
    private HttpRequest buildRequest(
            String method,
            String path,
            String body,
            String sessionCookie) {

        HttpRequest.Builder builder =
                HttpRequest.newBuilder()
                        .uri(
                                URI.create(
                                        "http://localhost:"
                                                + port
                                                + path
                                )
                        )
                        .timeout(Duration.ofSeconds(15))
                        .header("Accept", "application/json");

        if (sessionCookie != null) {

            builder.header("Cookie", sessionCookie);
        }

        if ("POST".equals(method)) {

            builder.header(
                    "Content-Type",
                    "application/json"
            );

            builder.POST(
                    body == null
                            ? HttpRequest.BodyPublishers.noBody()
                            : HttpRequest.BodyPublishers.ofString(
                            body
                    )
            );

        } else {

            builder.GET();
        }

        return builder.build();
    }

    /**
     * 发送 HTTP 请求。
     */
    private HttpResponse<String> send(
            String method,
            String path,
            String body,
            String sessionCookie) throws Exception {

        return client.send(
                buildRequest(
                        method,
                        path,
                        body,
                        sessionCookie
                ),
                HttpResponse.BodyHandlers.ofString()
        );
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

        String invalidCookie = "JSESSIONID=invalid-session";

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
     * 本测试直接修改数据库状态，
     * 不代表已经实现销户接口。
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
}