package com.tradesim.market.controller;

import com.tradesim.TradesimApplication;
import com.tradesim.enums.ErrorCode;
import com.tradesim.market.entity.Security;
import com.tradesim.market.vo.SecurityVO;
import com.tradesim.testing.IsolatedDatabaseTest;
import org.apache.ibatis.executor.statement.StatementHandler;
import org.apache.ibatis.plugin.Interceptor;
import org.apache.ibatis.plugin.Intercepts;
import org.apache.ibatis.plugin.Invocation;
import org.apache.ibatis.plugin.Signature;
import org.apache.ibatis.session.ResultHandler;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.simple.JdbcClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.sql.SQLNonTransientConnectionException;
import java.sql.Statement;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.StreamSupport;

import static com.tradesim.enums.ErrorCode.*;
import static com.tradesim.testing.TrustedOriginRequests.ORIGIN;
import static org.junit.jupiter.api.Assertions.*;

@IsolatedDatabaseTest
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "server.address=127.0.0.1", "tradesim.jwt.cookie-secure=false",
        "tradesim.csrf.trusted-origins=" + ORIGIN, "tradesim.market-data.scheduler.enabled=false"
}, classes = {TradesimApplication.class, SecurityQueryHttpTest.FaultConfiguration.class})
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class SecurityQueryHttpTest {

    private static final String SECURITIES = "/api/v1/securities";
    private static final String PASSWORD = "Trade1234";
    private static final long ABSENT_ID = Long.MAX_VALUE;
    private static final String AMOUNT = "9999999999999999.0123";
    private static final String VOLUME = "9007199254740993";
    private static final String PRE_CLOSE = "12345678.0001";
    private static final String PRICE = "12345678.0123";

    @LocalServerPort private int port;
    @Autowired private JdbcClient jdbc;
    @Autowired private QueryFailure queryFailure;

    private final JsonMapper json = JsonMapper.builder().build();
    private final HttpClient client = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1)
            .connectTimeout(Duration.ofSeconds(5)).build();
    private final String marker = "B6" + UUID.randomUUID().toString().substring(0, 8);
    private final String username = "batch6" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
    private final List<Long> ownedIds = new ArrayList<>();
    private String credentials;
    private String cookie;
    private boolean registered;
    private long shMain;
    private long shStar;
    private long szMain;
    private long szGrowth;
    private long st;
    private long unknown;
    private long delisted;

    @BeforeAll
    void createFixtures() throws Exception {
        assertEquals("trade_sim_test", jdbc.sql("SELECT DATABASE()").query(String.class).single());
        shMain = stock("600987", "浦江主板", "SSE", "MAIN", "LISTED", "NORMAL");
        shStar = stock("688987", "浦江科创", "SSE", "STAR", "LISTED", "NORMAL");
        szMain = stock("000987", "深城主板", "SZSE", "MAIN", "LISTED", "NORMAL");
        szGrowth = stock("302987", "深城创业", "SZSE", "CHINEXT", "LISTED", "NORMAL");
        st = stock("601987", "特殊处理", "SSE", "MAIN", "LISTED", "ST");
        unknown = stock("001987", "状态未知", "SZSE", "MAIN", "LISTED", "UNKNOWN");
        delisted = stock("002987", "历史退市", "SZSE", "MAIN", "DELISTED", "NORMAL");

        bar(shMain, "2023-12-31", 1, 0);
        bar(shMain, "2024-01-02", 1, 0);
        bar(shMain, "2024-12-31", 1, 0);
        bar(shMain, "2025-01-02", 1, 1);
        bar(shMain, "2025-01-03", 0, null);
        bar(shStar, "2025-01-06", 1, 0);
        bar(delisted, "2024-12-31", 1, 0);

        credentials = json.writeValueAsString(Map.of("username", username, "password", PASSWORD));
        var register = send("POST", "/api/v1/users", credentials, null);
        registered = register.statusCode() == 201;
        envelope(register, 201, 0, "success");
        cookie = login();
    }

    @AfterAll
    void deleteOwnedFixtures() {
        for (long id : ownedIds) {
            jdbc.sql("DELETE FROM security_daily_bar WHERE security_id = ?").param(id).update();
            assertEquals(1, jdbc.sql("DELETE FROM security WHERE id = ? AND name LIKE ?")
                    .params(id, marker + "%").update());
        }
        assertEquals(0, jdbc.sql("SELECT COUNT(*) FROM security WHERE name LIKE ?")
                .param(marker + "%").query(Integer.class).single());
        if (registered) {
            assertEquals(1, jdbc.sql("DELETE FROM sys_user WHERE BINARY username = ?").param(username).update());
        }
    }

    @Test
    void listSearchesCodeAndChineseNameAndTreatsWildcardsAsLiteral() throws Exception {
        assertEquals(List.of("600987"), codes("keyword=600987&exchange=SSE"));
        assertEquals(List.of("600987", "688987"), codes("keyword=" + encode(marker + "浦江")));
        assertEquals(List.of(), codes("keyword=" + encode(marker + "%")));
        assertEquals(List.of(), codes("keyword=" + encode("' OR 1=1 --")));
        assertEquals(List.of(), codes("keyword=" + encode(marker + "无匹配")));
    }

    @Test
    void listSupportsExchangeBoardAndCombinedFilters() throws Exception {
        assertEquals(List.of("000987", "302987"), codes("keyword=" + marker + "&exchange=SZSE"));
        assertEquals(List.of("688987"), codes("keyword=" + marker + "&board=STAR"));
        assertEquals(List.of("600987"), codes("keyword=" + marker + "&exchange=SSE&board=MAIN"));
        assertEquals(List.of("302987"), codes("keyword=" + marker + "&exchange=SZSE&board=CHINEXT"));
        assertEquals(List.of(), codes("keyword=" + marker + "&exchange=SZSE&board=STAR"));
    }

    @Test
    void listUsesDatabasePaginationStableOrderAndExcludesNonordinaryStatuses() throws Exception {
        String query = "?keyword=" + marker;
        var filtered = list(query);
        assertPage(filtered, 4, 1, 20, "600987", "688987", "000987", "302987");
        assertPage(list(query + "&pageNum=1&pageSize=2"), 4, 1, 2, "600987", "688987");
        var secondResponse = get(SECURITIES + query + "&pageNum=2&pageSize=2");
        var second = success(secondResponse);
        assertPage(second, 4, 2, 2, "000987", "302987");
        assertEquals(second, list(query + "&pageNum=2&pageSize=2"));
        assertPage(list(query + "&pageNum=3&pageSize=2"), 4, 3, 2);
        assertPage(list(query + "&pageNum=2147483647&pageSize=100"), 4, Integer.MAX_VALUE, 100);
        System.out.println("BATCH6 HTTP S001 " + secondResponse.statusCode() + " "
                + secondResponse.body().replace(marker, "B6-fixture "));
    }

    @Test
    void listRejectsInvalidPagingAndFilters() throws Exception {
        for (String query : List.of("pageNum=0", "pageNum=-1", "pageNum=2147483648",
                "pageNum=", "pageSize=101", "pageSize=abc", "pageSize=1&pageSize=2")) {
            assertError(get(SECURITIES + "?" + query), INVALID_SECURITY_PAGINATION);
        }
        for (String query : List.of("exchange=SH", "board=star", "exchange=",
                "board=MAIN&board=STAR", "keyword=a&keyword=b", "keyword=" + "x".repeat(65))) {
            assertError(get(SECURITIES + "?" + query), INVALID_SECURITY_FILTER);
        }
    }

    @Test
    void detailReturnsStoredStatesAndStringId() throws Exception {
        var response = get(detail(shMain));
        JsonNode main = success(response);
        assertDetail(main, shMain, "600987", marker + "浦江主板", "SSE", "MAIN", "LISTED", "NORMAL");
        assertEquals("2001-01-02", main.path("listDate").asString());
        assertEquals("2025-01-02", main.path("stStatusDate").asString());
        assertEquals("2025-01-06T09:08:07+08:00", main.path("lastSyncTime").asString());
        assertTrue(main.path("delistDate").isNull());

        assertEquals("ST", success(get(detail(st))).path("currentStStatus").asString());
        JsonNode uncertain = success(get(detail(unknown)));
        assertEquals("UNKNOWN", uncertain.path("currentStStatus").asString());
        assertTrue(uncertain.path("stStatusDate").isNull());
        JsonNode past = success(get(detail(delisted)));
        assertEquals("DELISTED", past.path("listingStatus").asString());
        assertEquals("2025-01-03", past.path("delistDate").asString());
        System.out.println("BATCH6 HTTP S002 " + response.statusCode() + " "
                + response.body().replace(marker, "B6-fixture "));
    }

    @Test
    void detailHandlesInvalidIdsAndMissingSecurity() throws Exception {
        for (String invalid : List.of("0", "-1", "%2B1", "abc", "1.0", "9223372036854775808")) {
            assertError(get(SECURITIES + "/" + invalid), INVALID_SECURITY_ID);
        }
        assertError(get(detail(ABSENT_ID)), SECURITY_NOT_FOUND);
    }

    @Test
    void securityIdAboveJavaScriptSafeLimitSerializesAsText() {
        var security = new Security();
        security.setId(Long.parseLong(VOLUME));
        security.setLastSyncTime(LocalDateTime.parse("2025-01-06T09:08:07"));
        JsonNode node = json.readTree(json.writeValueAsString(SecurityVO.from(security)));
        assertTrue(node.path("securityId").isString());
        assertEquals(VOLUME, node.path("securityId").asString());
    }

    @Test
    void latestUsesSecurityActualLastDateAndReturnsSuspensionAndDecimals() throws Exception {
        var response = get(bars(shMain) + "/latest");
        JsonNode suspended = success(response);
        assertEquals("2025-01-03", suspended.path("tradeDate").asString());
        assertBar(suspended, shMain, "2025-01-03");
        assertEquals(0, suspended.path("tradeStatus").asInt());
        assertEquals("0", suspended.path("volume").asString());
        assertEquals("0.0000", suspended.path("amount").asString());
        for (String key : List.of("preClosePrice", "changeAmount", "changePercent", "turnoverRate", "isSt")) {
            assertTrue(suspended.path(key).isNull(), key);
        }

        JsonNode normal = success(get(bars(shStar) + "/latest"));
        assertBar(normal, shStar, "2025-01-06");
        assertNormalBar(normal);
        assertEquals("2024-12-31", success(get(bars(delisted) + "/latest")).path("tradeDate").asString());
        System.out.println("BATCH6 HTTP S003 " + response.statusCode() + " " + response.body());
    }

    @Test
    void latestDistinguishesMissingSecurityFromNoBars() throws Exception {
        assertError(get(bars(unknown) + "/latest"), DAILY_BAR_NOT_FOUND);
        assertError(get(bars(ABSENT_ID) + "/latest"), SECURITY_NOT_FOUND);
        assertError(get(SECURITIES + "/x/daily-bars/latest"), INVALID_SECURITY_ID);
    }

    @Test
    void historyReturnsInclusiveOrderedActualRowsWithExactPrecision() throws Exception {
        var response = get(bars(shMain) + "?startDate=2024-12-31&endDate=2025-01-02");
        JsonNode crossYear = success(response);
        assertEquals(List.of("2024-12-31", "2025-01-02"), dates(crossYear));
        assertBar(crossYear.get(0), shMain, "2024-12-31");
        assertBar(crossYear.get(1), shMain, "2025-01-02");
        assertNormalBar(crossYear.get(0));
        assertTrue(crossYear.get(1).path("isSt").asBoolean());
        assertEquals(List.of("2024-12-31"), dates(history(shMain, "?startDate=2024-12-31&endDate=2024-12-31")));
        assertEquals(List.of("2023-12-31", "2024-01-02"),
                dates(history(shMain, "?startDate=2023-12-31&endDate=2024-02-01")));
        assertEquals(List.of("2024-12-31", "2025-01-02", "2025-01-03"),
                dates(history(shMain, "?startDate=2024-12-01&endDate=2025-01-31")));
        System.out.println("BATCH6 HTTP S004 " + response.statusCode() + " " + response.body());
    }

    @Test
    void historyHandlesEmptyRangesAndAppliesDefaultAndMaximumWindow() throws Exception {
        assertEquals(List.of(), dates(history(shMain, "?startDate=2025-01-04&endDate=2025-01-05")));
        assertEquals(List.of(), dates(history(shMain, "?startDate=2026-01-04&endDate=2026-01-05")));
        assertEquals(List.of(), dates(history(unknown, "")));
        assertEquals(List.of("2024-12-31", "2025-01-02", "2025-01-03"), dates(history(shMain, "")));
        assertEquals(List.of("2023-12-31", "2024-01-02"),
                dates(history(shMain, "?startDate=2023-12-31&endDate=2024-12-30")));
        assertEquals(List.of("2023-12-31", "2024-01-02"), dates(history(shMain, "?startDate=2023-12-31")));
        assertEquals(List.of("2024-12-31", "2025-01-02", "2025-01-03"),
                dates(history(shMain, "?endDate=2025-01-03")));
        assertEquals(List.of(), dates(history(shMain, "?startDate=9999-12-31")));
        assertEquals(List.of(), dates(history(shMain, "?endDate=1000-01-01")));
    }

    @Test
    void historyValidatesSecurityBeforeDatesAndRejectsInvalidRanges() throws Exception {
        assertError(get(bars(ABSENT_ID) + "?startDate=nope&startDate=also"), SECURITY_NOT_FOUND);
        assertError(get(SECURITIES + "/0/daily-bars"), INVALID_SECURITY_ID);
        for (String invalid : List.of("startDate=2025-1-02", "endDate=2025-02-29", "endDate=0999-12-31",
                "endDate=2025-01-03T00:00:00", "startDate=", "startDate=2024-01-02&startDate=2024-01-02")) {
            assertError(get(bars(shMain) + "?" + invalid), INVALID_MARKET_DATE);
        }
        assertError(get(bars(shMain) + "?startDate=2025-01-03&endDate=2025-01-02"), INVALID_MARKET_DATE_RANGE);
        assertError(get(bars(shMain) + "?startDate=2023-12-31&endDate=2024-12-31"), MARKET_DATE_RANGE_TOO_WIDE);
    }

    @Test
    void allEndpointsRequireExistingSession() throws Exception {
        for (String path : List.of(SECURITIES, detail(shMain), bars(shMain), bars(shMain) + "/latest")) {
            assertError(send("GET", path, null, null), TOKEN_MISSING);
            assertError(send("GET", path, null, "TRADESIM_ACCESS_TOKEN=expired-batch6-cookie"), TOKEN_INVALID);
        }
    }

    @Test
    void databaseFailuresReturnSafeSharedCodesAndDoNotPoisonNextQuery() throws Exception {
        queryFailure.next.set(new SQLNonTransientConnectionException("batch6-private-sql-detail", "08006"));
        assertError(get(SECURITIES + "?keyword=" + marker), SERVICE_UNAVAILABLE);
        queryFailure.next.set(new SQLException("batch6-private-sql-detail", "42000"));
        assertError(get(detail(shMain)), INTERNAL_SERVER_ERROR);
        assertPage(list("?keyword=" + marker), 4, 1, 20, "600987", "688987", "000987", "302987");
    }

    private long stock(String code, String name, String exchange, String board, String listing, String currentSt) {
        assertEquals(1, jdbc.sql("""
                INSERT INTO security (code, name, exchange, board, security_type, listing_status,
                    current_st_status, list_date, delist_date, st_status_date, last_sync_time)
                VALUES (?, ?, ?, ?, 'STOCK', ?, ?, '2001-01-02',
                    CASE WHEN ? = 'DELISTED' THEN CAST('2025-01-03' AS DATE) END,
                    CASE WHEN ? <> 'UNKNOWN' THEN CAST('2025-01-02' AS DATE) END, '2025-01-06 09:08:07')
                """).params(code, marker + name, exchange, board, listing, currentSt, listing, currentSt).update());
        long id = jdbc.sql("SELECT id FROM security WHERE exchange = ? AND code = ? AND name = ?")
                .params(exchange, code, marker + name).query(Long.class).single();
        ownedIds.add(id);
        return id;
    }

    private void bar(long securityId, String date, int tradeStatus, Integer isSt) {
        assertEquals(1, jdbc.sql("""
                INSERT INTO security_daily_bar (security_id, trade_date, open_price, high_price, low_price,
                    close_price, pre_close_price, volume, amount, change_percent, trade_status, is_st)
                VALUES (?, ?, ?, ?, ?, ?, CASE WHEN ? = 1 THEN ? END, ?, ?,
                    CASE WHEN ? = 1 THEN '1.234567' END, ?, CASE WHEN ? = 1 THEN ? END)
                """).params(securityId, date, PRICE, PRICE, PRICE, PRICE, tradeStatus, PRE_CLOSE,
                tradeStatus == 1 ? Long.parseLong(VOLUME) : 0, tradeStatus == 1 ? AMOUNT : "0.0000",
                tradeStatus, tradeStatus, isSt == null ? 0 : 1, isSt == null ? 0 : isSt).update());
    }

    private JsonNode list(String suffix) throws Exception {
        return success(get(SECURITIES + suffix));
    }

    private List<String> codes(String query) throws Exception {
        return fieldValues(list("?" + query).path("records"), "code");
    }

    private JsonNode history(long id, String suffix) throws Exception {
        return success(get(bars(id) + suffix));
    }

    private static List<String> dates(JsonNode bars) {
        return fieldValues(bars, "tradeDate");
    }

    private static List<String> fieldValues(JsonNode array, String field) {
        assertTrue(array.isArray());
        return StreamSupport.stream(array.spliterator(), false).map(item -> item.path(field).asString()).toList();
    }

    private static void assertPage(JsonNode page, int count, int number, int size, String... codes) {
        assertEquals(4, page.size());
        assertEquals(count, page.path("total").asInt());
        assertEquals(number, page.path("page").asInt());
        assertEquals(size, page.path("pageSize").asInt());
        assertEquals(List.of(codes), fieldValues(page.path("records"), "code"));
    }

    private static void assertDetail(JsonNode actual, long id, String code, String name, String exchange,
                                     String board, String listing, String currentSt) {
        assertEquals(11, actual.size());
        assertTrue(actual.path("securityId").isString());
        assertEquals(Long.toString(id), actual.path("securityId").asString());
        assertEquals(code, actual.path("code").asString());
        assertEquals(name, actual.path("name").asString());
        assertEquals(exchange, actual.path("exchange").asString());
        assertEquals(board, actual.path("board").asString());
        assertEquals(listing, actual.path("listingStatus").asString());
        assertEquals(currentSt, actual.path("currentStStatus").asString());
    }

    private void assertBar(JsonNode actual, long id, String date) {
        assertEquals(14, actual.size());
        assertTrue(actual.path("securityId").isString());
        assertEquals(Long.toString(id), actual.path("securityId").asString());
        assertEquals(date, actual.path("tradeDate").asString());
        var stored = jdbc.sql("SELECT * FROM security_daily_bar WHERE security_id = ? AND trade_date = ?")
                .params(id, date).query().singleRow();
        for (String[] field : List.of(new String[]{"openPrice", "open_price"}, new String[]{"highPrice", "high_price"},
                new String[]{"lowPrice", "low_price"}, new String[]{"closePrice", "close_price"},
                new String[]{"amount", "amount"}, new String[]{"volume", "volume"})) {
            assertTrue(actual.path(field[0]).isString(), field[0]);
            assertEquals(stored.get(field[1]).toString(), actual.path(field[0]).asString());
        }
    }

    private static void assertNormalBar(JsonNode bar) {
        assertEquals(1, bar.path("tradeStatus").asInt());
        assertTrue(bar.path("isSt").isBoolean());
        assertEquals(AMOUNT, bar.path("amount").asString());
        assertEquals(VOLUME, bar.path("volume").asString());
        assertEquals(PRE_CLOSE, bar.path("preClosePrice").asString());
        assertEquals("0.0122", bar.path("changeAmount").asString());
        assertEquals("1.234567", bar.path("changePercent").asString());
        assertTrue(bar.path("turnoverRate").isNull());
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }

    private static String detail(long id) {
        return SECURITIES + "/" + id;
    }

    private static String bars(long id) {
        return detail(id) + "/daily-bars";
    }

    private String login() throws Exception {
        var response = send("POST", "/api/v1/auth/login", credentials, null);
        success(response);
        return response.headers().allValues("Set-Cookie").stream().filter(value -> value.startsWith("TRADESIM_ACCESS_TOKEN="))
                .findFirst().orElseThrow().split(";", 2)[0];
    }

    private HttpResponse<String> get(String path) throws Exception {
        return send("GET", path, null, cookie);
    }

    private HttpResponse<String> send(String method, String path, String body, String sessionCookie) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .header("Accept", "application/json").timeout(Duration.ofSeconds(10));
        if (sessionCookie != null) {
            request.header("Cookie", sessionCookie);
        }
        if (body != null) {
            request.header("Origin", ORIGIN).header("Content-Type", "application/json");
        }
        request.method(method, body == null ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofString(body));
        return client.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private JsonNode success(HttpResponse<String> response) {
        return envelope(response, 200, 0, "success");
    }

    private void assertError(HttpResponse<String> response, ErrorCode error) {
        assertTrue(envelope(response, error.getHttpStatus(), error.getCode(), error.getMessage()).isNull());
        if (error.getHttpStatus() == 401) {
            assertEquals("Cookie realm=\"TradeSim\"", response.headers().firstValue("WWW-Authenticate").orElseThrow());
        }
    }

    private JsonNode envelope(HttpResponse<String> response, int status, int code, String message) {
        assertEquals(status, response.statusCode(), () -> response.request().uri() + " " + response.body());
        assertTrue(response.headers().firstValue("Content-Type").orElseThrow().startsWith("application/json"));
        assertEquals("no-store", response.headers().firstValue("Cache-Control").orElseThrow());
        JsonNode body = json.readTree(response.body());
        assertEquals(3, body.size());
        assertEquals(code, body.path("code").asInt());
        assertEquals(message, body.path("message").asString());
        assertTrue(body.has("data"));
        return body.path("data");
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class FaultConfiguration {
        @Bean
        QueryFailure queryFailure() {
            return new QueryFailure();
        }
    }

    @Intercepts(@Signature(type = StatementHandler.class, method = "query",
            args = {Statement.class, ResultHandler.class}))
    static final class QueryFailure implements Interceptor {
        private final AtomicReference<SQLException> next = new AtomicReference<>();

        @Override
        public Object intercept(Invocation invocation) throws Throwable {
            var handler = (StatementHandler) invocation.getTarget();
            if (handler.getBoundSql().getSql().matches("(?is).*\\bFROM\\s+security\\b.*")) {
                SQLException failure = next.getAndSet(null);
                if (failure != null) {
                    throw failure;
                }
            }
            return invocation.proceed();
        }
    }
}
