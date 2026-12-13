package com.tradesim.fund;

import com.tradesim.enums.ErrorCode;
import com.tradesim.testing.IsolatedDatabaseTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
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
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import static com.tradesim.testing.TrustedOriginRequests.ORIGIN;
import static org.junit.jupiter.api.Assertions.*;

@IsolatedDatabaseTest
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "server.address=127.0.0.1", "tradesim.jwt.cookie-secure=false",
        "tradesim.csrf.trusted-origins=" + ORIGIN
})
class FundBatchTwoHttpTest extends FundBatchTwoTestSupport {

    private static final String FUNDS = "/api/v1/funds/me";
    private static final String DEPOSIT = FUNDS + "/deposits";
    private static final String WITHDRAW = FUNDS + "/withdrawals";
    private static final String FLOWS = FUNDS + "/flows";
    private static final String CLOSE = "/api/v1/accounts/me/close";
    private static final String VALID = "{\"amount\":\"1.00\"}";
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("uuuu-MM-dd'T'HH:mm:ssXXX");

    @LocalServerPort private int port;
    private final JsonMapper json = JsonMapper.builder().build();
    private final HttpClient client = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1)
            .connectTimeout(Duration.ofSeconds(5)).build();

    record Session(Fixture fixture, String cookie) {}

    @Test
    void fullBusinessChainAndReplayAcrossIndependentSessions() throws Exception {
        String username = newUsername();
        String credentials = json.writeValueAsString(Map.of("username", username, "password", PASSWORD));
        var registration = post("/api/v1/users", credentials, null);
        assertEquals(201, registration.statusCode());
        TestUser user = rememberUser(username);
        assertTrue(success(registration, 201).isNull());
        String cookie = login(user);
        assertTrue(success(post("/api/v1/accounts", "{\"accountName\":\"Batch two\"}", cookie), 201).isNull());
        var fixture = new Fixture(user, accountId(user));
        assertTrue(success(post(FUNDS + "/initialize", null, cookie), 200).isNull());
        assertInitialized(fixture.accountId());

        assertEquals("+08:00", jdbc.queryForObject("SELECT @@session.time_zone", String.class));
        assertEquals(480, jdbc.queryForObject(
                "SELECT TIMESTAMPDIFF(MINUTE, UTC_TIMESTAMP(), CURRENT_TIMESTAMP())", Integer.class));
        LocalDateTime beforeTransfer = jdbc.queryForObject("SELECT CURRENT_TIMESTAMP()", LocalDateTime.class);
        String debit = key();
        String credit = key();
        var firstCredit = success(transfer(DEPOSIT, "{\"amount\":\"50000\"}", cookie, credit), 200);
        var firstDebit = success(transfer(WITHDRAW, "{\"amount\":\"200000.00\"}", cookie, debit), 200);
        var ledger = snapshot(fixture.accountId());
        LocalDateTime afterTransfer = jdbc.queryForObject("SELECT CURRENT_TIMESTAMP()", LocalDateTime.class);
        assertFlowJson(ledger.flows().get(1), firstCredit);
        assertFlowJson(ledger.flows().get(2), firstDebit);
        for (Flow flow : ledger.flows().subList(1, 3)) {
            assertFalse(flow.created().isBefore(beforeTransfer));
            assertFalse(flow.created().isAfter(afterTransfer));
        }
        assertEquals("850000.00", success(get(FUNDS, cookie), 200).path("availableBalance").asString());
        var page = assertPage(get(FLOWS + "?page=2&pageSize=1", cookie), 3, 2, 1, 1);
        assertEquals(firstCredit, page.get(0));

        String finalKey = key();
        var finalDebit = success(transfer(WITHDRAW, "{\"amount\":\"850000.00\"}", cookie, finalKey), 200);
        assertEquals("0.00", finalDebit.path("balanceAfter").asString());
        assertTrue(success(post(CLOSE, null, cookie), 200).isNull());
        var state = snapshot(fixture.accountId());
        var closeTime = closeTime(fixture.accountId());
        assertNotNull(closeTime);
        assertTrue(success(post("/api/v1/auth/logout", null, cookie), 200).isNull());
        assertError(transfer(DEPOSIT, VALID, cookie, key()), ErrorCode.TOKEN_INVALID);
        String newSession = login(user);
        var history = assertPage(get(FLOWS, newSession), 4, 1, 20, 4);
        assertEquals(finalDebit, history.get(0));
        assertEquals(firstDebit, history.get(1));
        assertEquals(firstCredit, history.get(2));
        assertFlowJson(state.flows().get(0), history.get(3));

        assertEquals(firstCredit, success(transfer(DEPOSIT, "{\"amount\":\"50000.0\"}", newSession, credit), 200));
        assertEquals(firstDebit, success(transfer(WITHDRAW, "{\"amount\":\"200000\"}", newSession, debit), 200));
        assertEquals(finalDebit, success(transfer(WITHDRAW, "{\"amount\":\"850000.0\"}", newSession, finalKey), 200));
        assertError(transfer(DEPOSIT, VALID, newSession, credit), ErrorCode.IDEMPOTENCY_CONFLICT);
        assertError(transfer(WITHDRAW, VALID, newSession, finalKey), ErrorCode.IDEMPOTENCY_CONFLICT);
        assertError(transfer(DEPOSIT, VALID, newSession, key()), ErrorCode.ACCOUNT_CLOSED);
        assertError(transfer(WITHDRAW, VALID, newSession, key()), ErrorCode.ACCOUNT_CLOSED);
        assertEquals(closeTime, closeTime(fixture.accountId()));
        assertEquals("CLOSED", accountStatus(fixture.accountId()));
        assertEquals(state, snapshot(fixture.accountId()));
        assertLedger("HTTP full chain and closed replay", fixture, "0.00", 4);
    }

    @Test
    void strictJsonAndAmountRulesKeepTheOriginalSnapshot() throws Exception {
        Session session = fundedSession();
        long account = session.fixture().accountId();
        var before = snapshot(account);
        for (String amount : List.of("0", "-100", "+100", "1e3", "100.001", "00100", " 100",
                "100 ", "1,000", "1000000000.01")) {
            assertError(transfer(DEPOSIT, json.writeValueAsString(Map.of("amount", amount)), session.cookie(), key()),
                    ErrorCode.VALIDATION_FAILED);
            assertEquals(before, snapshot(account));
        }
        for (String body : List.of("{\"amount\":1000}", "{\"amount\":1000.00}", "{\"amount\":true}",
                "{\"amount\":null}", "{\"amount\":[]}", "{\"amount\":{}}", "[]",
                "{\"amount\":\"100\",\"userId\":2}", "{\"amount\":\"100\",\"accountId\":2}",
                "{\"amount\":\"100\",\"flowType\":\"INIT\",\"balanceBefore\":\"0.00\",\"balanceAfter\":\"999.00\"}",
                "{\"amount\":")) {
            assertError(transfer(DEPOSIT, body, session.cookie(), key()), ErrorCode.INVALID_JSON);
            assertEquals(before, snapshot(account));
        }
        for (String body : List.of("{}", "")) {
            assertError(transfer(DEPOSIT, body, session.cookie(), key()), ErrorCode.VALIDATION_FAILED);
            assertEquals(before, snapshot(account));
        }
        assertError(post("/api/v1/accounts", "{\"accountName\":\"Test\",\"userId\":2}", session.cookie()),
                ErrorCode.VALIDATION_FAILED);
        assertError(post("/api/v1/users", "{\"username\":\"case\",\"password\":\"Trade1234\",\"role\":\"ADMIN\"}", null),
                ErrorCode.VALIDATION_FAILED);
        assertEquals(before, snapshot(account));
        success(transfer(DEPOSIT, "{\"amount\":\"1000.00\"}", session.cookie(), key()), 200);
        assertLedger("HTTP strict validation", session.fixture(), "1001000.00", 2);
    }

    @Test
    void enforcesSingleIdempotencyHeaderAndScopesReplayToOperation() throws Exception {
        Session session = fundedSession();
        var before = snapshot(session.fixture().accountId());
        String request = "abcdef00-e29b-01d4-0716-446655440000";
        List<List<String>> badKeys = List.of(List.of(), List.of(""), List.of(request.toUpperCase(java.util.Locale.ROOT)),
                List.of(request.substring(1)), List.of(request.replace('a', 'g')), List.of(request, key()),
                List.of(request, request), List.of(request + "," + key()), List.of("INIT"));
        for (List<String> values : badKeys) {
            assertError(send("POST", DEPOSIT, VALID, session.cookie(), List.of(ORIGIN), values),
                    ErrorCode.VALIDATION_FAILED);
            assertEquals(before, snapshot(session.fixture().accountId()));
        }
        var credit = success(transfer(DEPOSIT, VALID, session.cookie(), request), 200);
        assertEquals(credit, success(transfer(DEPOSIT, "{\"amount\":\"1.0\"}", session.cookie(), request), 200));
        var saved = snapshot(session.fixture().accountId());
        assertError(transfer(DEPOSIT, "{\"amount\":\"2\"}", session.cookie(), request), ErrorCode.IDEMPOTENCY_CONFLICT);
        assertEquals(saved, snapshot(session.fixture().accountId()));
        var debit = success(transfer(WITHDRAW, VALID, session.cookie(), request), 200);
        assertEquals("-1.00", debit.path("amount").asString());
        assertNotEquals(credit.path("flowId"), debit.path("flowId"));
        assertLedger("HTTP key scope", session.fixture(), "1000000.00", 3);
    }

    @Test
    void checksBusinessRejectionsWithoutMutations() throws Exception {
        TestUser user = createUser();
        String cookie = login(user);
        for (String path : List.of(DEPOSIT, WITHDRAW)) {
            assertError(transfer(path, VALID, cookie, key()), ErrorCode.ACCOUNT_NOT_FOUND);
        }
        assertError(get(FLOWS, cookie), ErrorCode.ACCOUNT_NOT_FOUND);
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM trade_account WHERE user_id = ?", Integer.class, user.id()));
        openAccount(user);
        var fixture = new Fixture(user, accountId(user));
        for (String path : List.of(DEPOSIT, WITHDRAW)) {
            assertError(transfer(path, VALID, cookie, key()), ErrorCode.FUND_ACCOUNT_NOT_INITIALIZED);
        }
        assertError(get(FLOWS, cookie), ErrorCode.FUND_ACCOUNT_NOT_INITIALIZED);
        assertUninitialized(fixture.accountId());

        fundService.initializeFunds(user.id());
        var before = snapshot(fixture.accountId());
        assertError(transfer(WITHDRAW, "{\"amount\":\"1000000.01\"}", cookie, key()), ErrorCode.INSUFFICIENT_BALANCE);
        assertEquals(before, snapshot(fixture.accountId()));
        assertError(transfer(DEPOSIT, "{\"amount\":\"1000000000.00\"}", cookie, key()),
                ErrorCode.FUND_BALANCE_LIMIT_EXCEEDED);
        assertEquals(before, snapshot(fixture.accountId()));
        assertError(post(CLOSE, null, cookie), ErrorCode.ACCOUNT_HAS_FUNDS);
        assertEquals("ACTIVE", accountStatus(fixture.accountId()));
        assertEquals(before, snapshot(fixture.accountId()));
        assertLedger("HTTP insufficient and maximum", fixture, "1000000.00", 1);
    }

    @Test
    void sessionAndOriginProtectionAreEnforcedBeforeWrites() throws Exception {
        Session session = fundedSession();
        var fixture = session.fixture();
        var before = snapshot(fixture.accountId());
        for (String path : List.of(DEPOSIT, WITHDRAW)) {
            assertError(transfer(path, VALID, null, key()), ErrorCode.TOKEN_MISSING);
            assertError(transfer(path, VALID, "TRADESIM_ACCESS_TOKEN=invalid", key()), ErrorCode.TOKEN_INVALID);
            for (List<String> origins : List.of(List.<String>of(), List.of("null"),
                    List.of("https://untrusted.example"), List.of(ORIGIN, ORIGIN), List.of(ORIGIN + "," + ORIGIN))) {
                assertError(send("POST", path, VALID, session.cookie(), origins, List.of(key())), ErrorCode.ACCESS_DENIED);
                assertEquals(before, snapshot(fixture.accountId()));
            }
        }
        assertError(get(FLOWS, null), ErrorCode.TOKEN_MISSING);
        assertError(get(FLOWS, "TRADESIM_ACCESS_TOKEN=invalid"), ErrorCode.TOKEN_INVALID);
        assertPage(send("GET", FLOWS, null, session.cookie(), List.of("https://untrusted.example"), List.of()),
                1, 1, 20, 1);
        var depositSession = login(fixture.user());
        var withdrawalSession = login(fixture.user());
        assertEquals(1, jdbc.update("UPDATE sys_user SET status='DISABLED' WHERE id=?", fixture.userId()));
        assertError(transfer(DEPOSIT, VALID, depositSession, key()), ErrorCode.USER_DISABLED);
        assertError(transfer(WITHDRAW, VALID, withdrawalSession, key()), ErrorCode.USER_DISABLED);
        assertError(get(FLOWS, session.cookie()), ErrorCode.USER_DISABLED);
        assertError(get(FLOWS, session.cookie()), ErrorCode.TOKEN_INVALID);
        assertEquals(before, snapshot(fixture.accountId()));
    }

    @Test
    void queryParametersCannotSelectAnotherUsersLedger() throws Exception {
        Session a = fundedSession();
        Session b = fundedSession();
        long aId = a.fixture().accountId();
        long bId = b.fixture().accountId();
        String scope = "?userId=" + b.fixture().userId() + "&accountId=" + bId;
        String requestId = key();

        var own = success(transfer(DEPOSIT + scope, "{\"amount\":\"10\"}", a.cookie(), requestId), 200);
        var other = success(transfer(DEPOSIT, "{\"amount\":\"33\"}", b.cookie(), requestId), 200);
        assertEquals(Long.toString(aId), own.path("accountId").asString());
        assertEquals(Long.toString(bId), other.path("accountId").asString());
        assertNotEquals(own.path("flowId"), other.path("flowId"));
        var blocked = snapshot(bId);
        assertEquals(own, assertPage(get(FLOWS + scope, a.cookie()), 2, 1, 20, 2).get(0));
        assertEquals("1000010.00", success(get(FUNDS + scope, a.cookie()), 200).path("availableBalance").asString());
        assertEquals("1000033.00", success(get(FUNDS, b.cookie()), 200).path("availableBalance").asString());
        assertEquals(blocked, snapshot(bId));
        assertLedger("HTTP identity A", a.fixture(), "1000010.00", 2);
        assertLedger("HTTP identity B", b.fixture(), "1000033.00", 2);
    }

    @Test
    void appliesDefaultsAndRejectsInvalidPaginationWithoutSideEffects() throws Exception {
        Session session = fundedSession();
        long account = session.fixture().accountId();
        success(transfer(DEPOSIT, VALID, session.cookie(), key()), 200);
        success(transfer(WITHDRAW, VALID, session.cookie(), key()), 200);
        var before = snapshot(account);
        assertPage(get(FLOWS, session.cookie()), 3, 1, 20, 3);
        assertPage(get(FLOWS + "?page=2", session.cookie()), 3, 2, 20, 0);
        assertPage(get(FLOWS + "?pageSize=1", session.cookie()), 3, 1, 1, 1);
        assertPage(get(FLOWS + "?pageSize=100", session.cookie()), 3, 1, 100, 3);
        for (int[] request : List.of(new int[]{2147483647, 1}, new int[]{2147483647, 100},
                new int[]{1073741825, 4}, new int[]{21474837, 100})) {
            assertPage(get(FLOWS + "?page=" + request[0] + "&pageSize=" + request[1], session.cookie()),
                    3, request[0], request[1], 0);
        }
        for (String invalid : List.of("page=0", "page=-1", "page=1.5", "page=abc", "page=", "page",
                "page=2147483648", "pageSize=0", "pageSize=-1", "pageSize=101", "pageSize=1.5", "pageSize=",
                "page=1&page=1", "pageSize=1&pageSize=2", "page=1,2", "pageSize=1,2", "page=%2B1",
                "page=%201", "page=1%20", "pageSize=+1")) {
            assertError(get(FLOWS + "?" + invalid, session.cookie()), ErrorCode.VALIDATION_FAILED);
        }
        assertEquals(before, snapshot(account));
        assertLedger("HTTP pagination read only", session.fixture(), "1000000.00", 3);
    }

    @ParameterizedTest(name = "{0}, case {1}")
    @MethodSource("duplicateAmountRequests")
    void rejectsDuplicateAmountWithoutChangingLedger(String path, String description, String body) throws Exception {
        Session session = fundedSession();
        long accountId = session.fixture().accountId();
        var before = snapshot(accountId);

        var response = transfer(path, body, session.cookie(), key());

        assertAll(description,
                () -> assertError(response, ErrorCode.INVALID_JSON),
                () -> assertEquals(before, snapshot(accountId)));
    }

    static Stream<Arguments> duplicateAmountRequests() {
        return Stream.of(DEPOSIT, WITHDRAW).flatMap(path -> Stream.of(
                Arguments.of(path, "different values", "{\"amount\":\"1\",\"amount\":\"2\"}"),
                Arguments.of(path, "identical values", "{\"amount\":\"1\",\"amount\":\"1\"}"),
                Arguments.of(path, "reversed values", "{\"amount\":\"2\",\"amount\":\"1\"}"),
                Arguments.of(path, "escaped field name", "{\"\\u0061mount\":\"1\",\"amount\":\"2\"}")));
    }

    @ParameterizedTest
    @ValueSource(strings = {DEPOSIT, WITHDRAW})
    void rejectsTrailingJsonAndAcceptsSingleAmount(String path) throws Exception {
        Session session = fundedSession();
        Fixture account = session.fixture();
        var before = snapshot(account.accountId());
        String requestId = key();

        assertError(transfer(path, "{\"amount\":\"3\"} {\"amount\":\"4\"}", session.cookie(), requestId),
                ErrorCode.INVALID_JSON);
        assertEquals(before, snapshot(account.accountId()));

        var accepted = success(transfer(path, VALID, session.cookie(), requestId), 200);
        assertFlowJson(snapshot(account.accountId()).flows().get(1), accepted);
        assertLedger("HTTP valid amount after malformed JSON", account,
                path.equals(DEPOSIT) ? "1000001.00" : "999999.00", 2);
    }

    private Session fundedSession() throws Exception {
        Fixture fixture = openFundedAccount();
        return new Session(fixture, login(fixture.user()));
    }

    private String login(TestUser user) throws Exception {
        String credentials = json.writeValueAsString(Map.of("username", user.username(), "password", PASSWORD));
        var response = post("/api/v1/auth/login", credentials, null);
        success(response, 200);
        return jwtCookies.track(response.headers().allValues("Set-Cookie").stream()
                .filter(header -> header.startsWith("TRADESIM_ACCESS_TOKEN=")).findFirst().orElseThrow().split(";", 2)[0]);
    }

    private HttpResponse<String> post(String path, String body, String cookie) throws Exception {
        return send("POST", path, body, cookie, List.of(ORIGIN), List.of());
    }

    private HttpResponse<String> transfer(String path, String body, String cookie, String requestId) throws Exception {
        return send("POST", path, body, cookie, List.of(ORIGIN), List.of(requestId));
    }

    private HttpResponse<String> get(String path, String cookie) throws Exception {
        return send("GET", path, null, cookie, List.of(), List.of());
    }

    private HttpResponse<String> send(String method, String path, String body, String cookie,
                                      List<String> origins, List<String> keys) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .header("Accept", "application/json").timeout(Duration.ofSeconds(10));
        if (cookie != null) {
            request.header("Cookie", cookie);
        }
        for (String origin : origins) {
            request.header("Origin", origin);
        }
        for (String id : keys) {
            request.header("Idempotency-Key", id);
        }
        if (body != null) {
            request.header("Content-Type", "application/json");
        }
        request.method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body));
        return client.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private JsonNode success(HttpResponse<String> response, int status) {
        return envelope(response, status, 0, "success");
    }

    private void assertError(HttpResponse<String> response, ErrorCode error) {
        assertTrue(envelope(response, error.getHttpStatus(), error.getCode(), error.getMessage()).isNull());
        if (error.getHttpStatus() == 401) {
            assertEquals("Cookie realm=\"TradeSim\"", response.headers().firstValue("WWW-Authenticate").orElseThrow());
            assertTrue(response.headers().allValues("Set-Cookie").isEmpty());
        }
    }

    private JsonNode envelope(HttpResponse<String> response, int status, int code, String message) {
        assertEquals(status, response.statusCode(), () -> response.request().method() + " " + response.request().uri().getPath());
        assertEquals("no-store", response.headers().firstValue("Cache-Control").orElseThrow());
        JsonNode payload = json.readTree(response.body());
        assertEquals(3, payload.size());
        assertTrue(payload.path("code").isIntegralNumber());
        assertEquals(code, payload.path("code").asInt());
        assertEquals(message, payload.path("message").asString());
        assertTrue(payload.has("data"));
        return payload.get("data");
    }

    private JsonNode assertPage(HttpResponse<String> response, long total, int page, int pageSize, int count) {
        var data = success(response, 200);
        assertEquals(4, data.size());
        assertTrue(data.path("total").isIntegralNumber());
        assertTrue(data.path("page").isIntegralNumber());
        assertTrue(data.path("pageSize").isIntegralNumber());
        assertEquals(total, data.path("total").asLong());
        assertEquals(page, data.path("page").asInt());
        assertEquals(pageSize, data.path("pageSize").asInt());
        var records = data.path("records");
        assertTrue(records.isArray());
        assertEquals(count, records.size());
        return records;
    }

    private static void assertFlowJson(Flow flow, JsonNode actual) {
        assertEquals(11, actual.size());
        assertTrue(actual.path("orderId").isNull());
        assertEquals("0.00", actual.path("frozenBefore").asString());
        assertEquals("0.00", actual.path("frozenAfter").asString());
        Map.of("flowId", Long.toString(flow.id()), "accountId", Long.toString(flow.accountId()),
                "flowType", flow.type(), "requestId", flow.requestId(), "amount", flow.amount().toPlainString(),
                "balanceBefore", flow.before().toPlainString(), "balanceAfter", flow.after().toPlainString(),
                "createTime", flow.created().atOffset(ZoneOffset.ofHours(8)).format(TIME))
                .forEach((name, value) -> {
                    assertTrue(actual.path(name).isString(), name);
                    assertEquals(value, actual.path(name).asString(), name);
                });
    }
}
