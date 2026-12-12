package com.tradesim.fund;

import com.tradesim.enums.ErrorCode;
import com.tradesim.testing.IsolatedDatabaseTest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Map;

import static com.tradesim.testing.TrustedOriginRequests.ORIGIN;
import static org.junit.jupiter.api.Assertions.*;

@IsolatedDatabaseTest
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "server.address=127.0.0.1",
        "tradesim.jwt.cookie-secure=false",
        "tradesim.csrf.trusted-origins=" + ORIGIN
})
class FundIntegrationTest extends FundDatabaseTestSupport {

    private static final String FUNDS = "/api/v1/funds/me";
    private static final String INIT = FUNDS + "/initialize";
    private static final String ACCOUNTS = "/api/v1/accounts";
    private static final String CLOSE = ACCOUNTS + "/me/close";
    private static final String OPEN_BODY = """
            {"accountName":"资金接口测试账户"}
            """;

    @LocalServerPort private int port;
    private final JsonMapper json = JsonMapper.builder().build();
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    private TestUser user;
    private String cookie;

    @BeforeEach
    void registerAndLogIn() throws Exception {
        user = register();
        cookie = login(user);
    }

    @Test
    void opensInitializesAndReadsExactBalanceWithoutWriting() throws Exception {
        long id = openThroughHttp(user, cookie);
        assertSuccess(post(INIT, null, cookie), 200);
        assertInitialized(id);

        LocalDateTime past = LocalDateTime.of(2020, 1, 1, 0, 0);
        assertEquals(1, jdbc.update("UPDATE fund_account SET update_time = ? WHERE account_id = ?", past, id));
        Snapshot before = snapshot(id);
        assertBalance(get(FUNDS, cookie), id, "1000000.00", "0.00", "1000000.00");
        assertEquals(before, snapshot(id));

        assertSuccess(post(INIT, null, cookie), 200);
        assertEquals(before, snapshot(id));
    }

    @Test
    void reportsNoSecuritiesAccountAndDoesNotOpenOne() throws Exception {
        assertError(post(INIT, null, cookie), ErrorCode.ACCOUNT_NOT_FOUND);
        assertError(get(FUNDS, cookie), ErrorCode.ACCOUNT_NOT_FOUND);
        assertError(post(CLOSE, null, cookie), ErrorCode.ACCOUNT_NOT_FOUND);
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM trade_account WHERE user_id = ?",
                Integer.class, user.id()));
    }

    @Test
    void closesWithoutFundsAndRefusesInitializationAfterClose() throws Exception {
        long id = openThroughHttp(user, cookie);

        assertError(get(FUNDS, cookie), ErrorCode.FUND_ACCOUNT_NOT_INITIALIZED);
        assertSuccess(post(CLOSE, null, cookie), 200);
        assertEquals("CLOSED", accountStatus(id));
        LocalDateTime closedAt = closeTime(id);
        assertNotNull(closedAt);
        assertSuccess(post(CLOSE, null, cookie), 200);
        assertEquals(closedAt, closeTime(id));

        assertError(get(FUNDS, cookie), ErrorCode.FUND_ACCOUNT_NOT_INITIALIZED);
        assertError(post(INIT, null, cookie), ErrorCode.ACCOUNT_CLOSED);
        assertError(post(ACCOUNTS, OPEN_BODY, cookie), ErrorCode.ACCOUNT_ALREADY_EXISTS);
        assertUninitialized(id);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void refusesToCloseWithAvailableOrFrozenMoney(boolean frozen) throws Exception {
        long id = openThroughHttp(user, cookie);
        assertSuccess(post(INIT, null, cookie), 200);
        assertInitialized(id);
        if (frozen) {
            // Defensive-state fixture. Move the full balance to frozen without changing total funds.
            assertEquals(1, jdbc.update("""
                    UPDATE fund_account SET frozen_balance = ?, available_balance = 0 WHERE account_id = ?
                    """, INITIAL, id));
            assertBalance(get(FUNDS, cookie), id, "0.00", "1000000.00", "1000000.00");
        }
        Snapshot before = snapshot(id);

        assertError(post(CLOSE, null, cookie), ErrorCode.ACCOUNT_HAS_FUNDS);

        assertEquals("ACTIVE", accountStatus(id));
        assertNull(closeTime(id));
        assertEquals(before, snapshot(id));
    }

    @Test
    void zeroBalanceIsNotReissuedAndClosedAccountKeepsHistory() throws Exception {
        long id = openThroughHttp(user, cookie);
        assertSuccess(post(INIT, null, cookie), 200);
        assertInitialized(id);
        withdrawAllForTest(id);
        Snapshot history = snapshot(id);

        assertSuccess(post(INIT, null, cookie), 200);
        assertBalance(get(FUNDS, cookie), id, "0.00", "0.00", "0.00");
        assertEquals(history, snapshot(id));

        assertSuccess(post(CLOSE, null, cookie), 200);
        assertEquals("CLOSED", accountStatus(id));
        LocalDateTime firstClose = closeTime(id);
        assertNotNull(firstClose);
        assertSuccess(post(CLOSE, null, cookie), 200);
        assertEquals(firstClose, closeTime(id));
        assertBalance(get(FUNDS, cookie), id, "0.00", "0.00", "0.00");
        assertError(post(INIT, null, cookie), ErrorCode.ACCOUNT_CLOSED);
        assertError(post(ACCOUNTS, OPEN_BODY, cookie), ErrorCode.ACCOUNT_ALREADY_EXISTS);
        assertEquals(history, snapshot(id));
    }

    @Test
    void requiresSessionForBothEndpointsAndRejectsInvalidatedSession() throws Exception {
        long id = openThroughHttp(user, cookie);

        assertAuthFailure(null, ErrorCode.TOKEN_MISSING);
        assertAuthFailure("TRADESIM_ACCESS_TOKEN=invalid", ErrorCode.TOKEN_INVALID);
        assertSuccess(post("/api/v1/auth/logout", null, cookie), 200);
        assertAuthFailure(cookie, ErrorCode.TOKEN_INVALID);
        assertUninitialized(id);
    }

    @Test
    void disabledUserCannotReadOrInitializeFunds() throws Exception {
        long id = openThroughHttp(user, cookie);
        String secondSession = login(user);
        assertEquals(1, jdbc.update("UPDATE sys_user SET status = 'DISABLED' WHERE id = ?", user.id()));

        assertError(get(FUNDS, cookie), ErrorCode.USER_DISABLED);
        assertError(post(INIT, null, secondSession), ErrorCode.USER_DISABLED);
        assertAuthFailure(cookie, ErrorCode.TOKEN_INVALID);
        assertAuthFailure(secondSession, ErrorCode.TOKEN_INVALID);
        assertUninitialized(id);
    }

    @Test
    void identityAndInitialAmountOnlyComeFromServer() throws Exception {
        TestUser other = register();
        String otherCookie = login(other);
        long id = openThroughHttp(user, cookie);
        long otherId = openThroughHttp(other, otherCookie);
        String ids = "?accountId=" + otherId + "&userId=" + other.id();

        assertSuccess(post(INIT + ids, json.writeValueAsString(Map.of(
                "accountId", otherId, "userId", other.id(), "initialAmount", "1.00",
                "amount", "2.00", "availableBalance", "3.00", "frozenBalance", "4.00")), cookie), 200);
        Snapshot own = assertInitialized(id);
        assertUninitialized(otherId);
        assertError(get(FUNDS + "?accountId=" + id, otherCookie), ErrorCode.FUND_ACCOUNT_NOT_INITIALIZED);

        assertSuccess(post(INIT, null, otherCookie), 200);
        withdrawAllForTest(otherId);
        Snapshot otherState = snapshot(otherId);
        assertBalance(get(FUNDS + ids, cookie), id, "1000000.00", "0.00", "1000000.00");
        assertBalance(get(FUNDS + "?accountId=" + id + "&userId=" + user.id(), otherCookie),
                otherId, "0.00", "0.00", "0.00");
        assertEquals(own, snapshot(id));
        assertEquals(otherState, snapshot(otherId));
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"https://untrusted.example", "null"})
    void rejectsMissingOrUntrustedOriginBeforeWriting(String rejectedOrigin) throws Exception {
        long id = openThroughHttp(user, cookie);
        String[] origins = rejectedOrigin == null ? new String[0] : new String[]{rejectedOrigin};

        assertError(send("POST", INIT, null, cookie, origins), ErrorCode.ACCESS_DENIED);
        assertUninitialized(id);
        assertEquals("ACTIVE", accountStatus(id));
    }

    @Test
    void rejectsDuplicateOriginBeforeWriting() throws Exception {
        long id = openThroughHttp(user, cookie);

        assertError(send("POST", INIT, null, cookie, ORIGIN, ORIGIN), ErrorCode.ACCESS_DENIED);
        assertUninitialized(id);
    }

    private TestUser register() throws Exception {
        String username = newUsername();
        String body = json.writeValueAsString(Map.of("username", username, "password", PASSWORD));
        var response = post("/api/v1/users", body, null);
        assertEquals(201, response.statusCode());
        TestUser registered = rememberUser(username);
        assertSuccess(response, 201);
        return registered;
    }

    private String login(TestUser testUser) throws Exception {
        var response = post("/api/v1/auth/login", json.writeValueAsString(
                Map.of("username", testUser.username(), "password", PASSWORD)), null);
        assertEnvelope(response, 200, 0, "success");
        return jwtCookies.track(response.headers().allValues("Set-Cookie").stream()
                .filter(value -> value.startsWith("TRADESIM_ACCESS_TOKEN="))
                .findFirst().orElseThrow().split(";", 2)[0]);
    }

    private long openThroughHttp(TestUser testUser, String session) throws Exception {
        assertSuccess(post(ACCOUNTS, OPEN_BODY, session), 201);
        return accountId(testUser);
    }

    private void assertAuthFailure(String session, ErrorCode expected) throws Exception {
        assertError(get(FUNDS, session), expected);
        assertError(post(INIT, null, session), expected);
    }

    private void assertSuccess(HttpResponse<String> response, int status) {
        assertTrue(assertEnvelope(response, status, 0, "success").isNull());
    }

    private void assertError(HttpResponse<String> response, ErrorCode expected) {
        assertTrue(assertEnvelope(response, expected.getHttpStatus(), expected.getCode(), expected.getMessage()).isNull());
        if (expected.getHttpStatus() == 401) {
            assertEquals("Cookie realm=\"TradeSim\"", response.headers().firstValue("WWW-Authenticate").orElseThrow());
            assertTrue(response.headers().allValues("Set-Cookie").isEmpty());
        }
    }

    private void assertBalance(HttpResponse<String> response, long id, String available, String frozen, String total) {
        JsonNode body = assertEnvelope(response, 200, 0, "success");
        assertEquals(4, body.size());
        assertString(body, "accountId", Long.toString(id));
        assertString(body, "availableBalance", available);
        assertString(body, "frozenBalance", frozen);
        assertString(body, "totalBalance", total);
    }

    private JsonNode assertEnvelope(HttpResponse<String> response, int status, int code, String message) {
        assertEquals(status, response.statusCode());
        assertEquals("no-store", response.headers().firstValue("Cache-Control").orElseThrow());
        JsonNode body = json.readTree(response.body());
        assertEquals(3, body.size());
        assertTrue(body.path("code").isIntegralNumber());
        assertEquals(code, body.path("code").asInt());
        assertString(body, "message", message);
        assertTrue(body.has("data"));
        return body.get("data");
    }

    private static void assertString(JsonNode node, String field, String expected) {
        assertTrue(node.path(field).isString(), field + " must be a JSON string");
        assertEquals(expected, node.path(field).asString());
    }

    private HttpResponse<String> post(String path, String body, String session) throws Exception {
        return send("POST", path, body, session, ORIGIN);
    }

    private HttpResponse<String> get(String path, String session) throws Exception {
        return send("GET", path, null, session);
    }

    private HttpResponse<String> send(String method, String path, String body,
                                      String session, String... origins) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .timeout(Duration.ofSeconds(10))
                .header("Accept", "application/json");
        if (session != null) {
            request.header("Cookie", session);
        }
        for (String origin : origins) {
            request.header("Origin", origin);
        }
        if (body != null) {
            request.header("Content-Type", "application/json");
        }
        request.method(method, body == null ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofString(body));
        return http.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }
}
