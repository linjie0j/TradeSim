package com.tradesim.watchlist;

import com.auth0.jwt.JWT;
import com.tradesim.TradesimApplication;
import com.tradesim.testing.IsolatedDatabaseTest;
import com.tradesim.testing.JwtCookieFixtures;
import org.apache.ibatis.executor.statement.StatementHandler;
import org.apache.ibatis.plugin.Interceptor;
import org.apache.ibatis.plugin.Intercepts;
import org.apache.ibatis.plugin.Invocation;
import org.apache.ibatis.plugin.Signature;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static com.tradesim.testing.TrustedOriginRequests.ORIGIN;
import static org.junit.jupiter.api.Assertions.*;

@IsolatedDatabaseTest
@ExtendWith(OutputCaptureExtension.class)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "server.address=127.0.0.1", "tradesim.jwt.cookie-secure=false",
        "tradesim.csrf.trusted-origins=" + ORIGIN, "tradesim.market-data.scheduler.enabled=false"
}, classes = {TradesimApplication.class, SelfServiceHttpTest.FaultConfig.class})
class SelfServiceHttpTest {
    private static final String ITEMS = "/watchlist/me/items";
    private static final String ME = "/users/me";
    private static final String CHANGE = ME + "/password";
    private static final String OLD = "Original07!";
    private static final String NEXT = " 新密码7Test😀 ";
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private final HttpClient client = HttpClient.newHttpClient();
    private final JwtCookieFixtures tokens = new JwtCookieFixtures();
    private final List<Long> users = new ArrayList<>();
    private final List<Long> stocks = new ArrayList<>();
    @LocalServerPort int port;
    @Autowired JdbcTemplate db;
    @Autowired UpdateFault fault;

    @AfterEach
    void cleanup() {
        fault.fail.set(false);
        fault.barrier = null;
        tokens.cleanUp(db);
        for (long id : users) {
            for (long account : db.queryForList("SELECT id FROM trade_account WHERE user_id=?", Long.class, id)) {
                db.update("DELETE FROM fund_flow WHERE account_id=?", account);
                db.update("DELETE FROM fund_account WHERE account_id=?", account);
                db.update("DELETE FROM trade_account WHERE id=?", account);
            }
            db.update("DELETE FROM user_watchlist_item WHERE user_id=?", id);
            assertEquals(1, db.update("DELETE FROM sys_user WHERE id=?", id));
        }
        for (long id : stocks) {
            assertEquals(1, db.update("DELETE FROM security WHERE id=?", id));
        }
    }

    @Test
    void changesCredentialsAndInvalidatesAllDevices(CapturedOutput output) throws Exception {
        var user = register();
        String a = login(user, OLD);
        String b = login(user, OLD);
        String other = login(register(), OLD);
        String oldHash = hash(user);
        var before = data(send("GET", ME, a, null), 200, 0);
        var response = send("PATCH", CHANGE, a, change(OLD, NEXT));
        assertTrue(data(response, 200, 0).isNull());
        String header = response.headers().firstValue("Set-Cookie").orElseThrow();
        assertTrue(header.startsWith("TRADESIM_ACCESS_TOKEN=;") && header.contains("Max-Age=0")
                && header.contains("Path=/api/v1") && header.contains("HttpOnly"));
        assertEquals(1, version(user));
        assertFalse(oldHash.equals(hash(user)));
        for (String cookie : List.of(a, b)) {
            assertEquals(0, db.queryForObject("SELECT COUNT(*) FROM auth_jwt_revocation WHERE jti=?",
                    Integer.class, JWT.decode(cookie.split("=")[1]).getId()));
            data(send("GET", ME, cookie, null), 401, 1007);
        }
        data(send("GET", ME, other, null), 200, 0);
        data(signIn(user, OLD), 401, 1004);
        data(signIn(user, NEXT.strip()), 401, 1004);
        String fresh = login(user, NEXT);
        assertEquals(1, JWT.decode(fresh.split("=")[1]).getClaim("ver").asInt());
        assertEquals(before, data(send("GET", ME, fresh, null), 200, 0));
        assertNoSecrets(output, OLD, NEXT, oldHash, hash(user));
    }

    @Test
    void preservesAccountsFundsHistoryAndWatchlist() throws Exception {
        String name = register();
        String a = login(name, OLD);
        data(send("POST", "/accounts", a, "{\"accountName\":\"自选验收\"}"), 201, 0);
        ok("POST", "/funds/me/initialize", a);
        ok("PUT", ITEMS + "/" + stock("600761"), a);
        var account = ok("GET", "/accounts/me", a);
        var funds = ok("GET", "/funds/me", a);
        var history = ok("GET", "/funds/me/flows", a);
        var items = ok("GET", ITEMS, a);
        data(send("PATCH", CHANGE, a, change(OLD, NEXT)), 200, 0);
        String next = login(name, NEXT);
        assertEquals(account, ok("GET", "/accounts/me", next));
        assertEquals(funds, ok("GET", "/funds/me", next));
        assertEquals(history, ok("GET", "/funds/me/flows", next));
        assertEquals(items, ok("GET", ITEMS, next));
    }

    @Test
    void rejectsInvalidPasswordRequestsWithoutLogout(CapturedOutput output) throws Exception {
        String name = register();
        String cookie = login(name, OLD);
        String hash = hash(name);
        data(send("PATCH", CHANGE, null, change(OLD, NEXT)), 401, 1006);
        data(send("PATCH", CHANGE, cookie, change("wrong", NEXT)), 400, 1013);
        for (String invalid : List.of(OLD, "test1", "abcdefgh", "12345678", "abcde123\0",
                "a1" + "汉".repeat(24), "a1" + "b".repeat(63), "a1😀😀😀😀😀")) {
            data(send("PATCH", CHANGE, cookie, change(OLD, invalid)), 400, 1001);
        }
        String body = change(OLD, NEXT);
        for (String invalid : List.of("{}", "{\"currentPassword\":\"x\"}", "{\"newPassword\":\"x\"}",
                "{\"userId\":\"1\"," + body.substring(1), "{\"confirmPassword\":\"x\"," + body.substring(1))) {
            data(send("PATCH", CHANGE, cookie, invalid), 400, 1001);
        }
        for (String invalid : List.of("{", body + "{}", "{\"newPassword\":\"x\"," + body.substring(1),
                "{\"currentPassword\":\"x\"," + body.substring(1), "{\"newPassword\":123}")) {
            data(send("PATCH", CHANGE, cookie, invalid), 400, 1002);
        }
        data(send("PATCH", CHANGE, cookie, "{\"currentPassword\":\"" + OLD
                + "\",\"newPassword\":\"abcd1234\\ud800\"}"), 400, 1001);
        data(send("PATCH", CHANGE + "?userId=1", cookie, body), 400, 1001);
        data(send("PATCH", CHANGE, cookie, body, "https://invalid.example"), 403, 1008);
        data(send("GET", ME, cookie, null), 200, 0);
        assertEquals(0, version(name));
        assertTrue(hash.equals(hash(name)));
        assertNoSecrets(output, OLD, NEXT, hash);
    }

    @Test
    void rollsBackEvenWhenFailureOccursAfterSqlUpdate(CapturedOutput output) throws Exception {
        String name = register();
        String cookie = login(name, OLD);
        String hash = hash(name);
        fault.fail.set(true);
        data(send("PATCH", CHANGE, cookie, change(OLD, NEXT)), 500, 1099);
        assertFalse(fault.fail.get());
        assertEquals(0, version(name));
        assertTrue(hash.equals(hash(name)));
        data(send("GET", ME, cookie, null), 200, 0);
        login(name, OLD);
        assertNoSecrets(output, OLD, NEXT, hash);
    }

    @Test
    void simultaneousChangesOnlyCommitOnce() throws Exception {
        String name = register();
        String cookie = login(name, OLD);
        String alternative = "differentPwd8";
        var pool = Executors.newFixedThreadPool(2);
        fault.barrier = new CyclicBarrier(2);
        try {
            var a = pool.submit(() -> send("PATCH", CHANGE, cookie, change(OLD, NEXT)));
            var b = pool.submit(() -> send("PATCH", CHANGE, cookie, change(OLD, alternative)));
            boolean first = a.get().statusCode() == 200;
            data(first ? a.get() : b.get(), 200, 0);
            data(first ? b.get() : a.get(), 401, 1007);
            assertEquals(1, version(name));
            login(name, first ? NEXT : alternative);
            data(signIn(name, first ? alternative : NEXT), 401, 1004);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void scopesReadsAndWritesAndRejectsSpoofing() throws Exception {
        String a = login(register(), OLD);
        String b = login(register(), OLD);
        String path = ITEMS + "/" + stock("600761");
        data(send("GET", ITEMS, null, null), 401, 1006);
        data(send("PUT", path, null, null), 401, 1006);
        data(send("PUT", path, a, null, "https://invalid.example"), 403, 1008);
        data(send("GET", ITEMS + "?userId=1", a, null), 400, 1001);
        data(send("PUT", path, a, "{\"userId\":1}"), 400, 1001);
        data(send("DELETE", path + "?userId=1", b, null), 400, 1001);
        assertFalse(ok("GET", path, a).asBoolean());
        assertTrue(ok("PUT", path, a).isNull());
        ok("PUT", path, a);
        assertEquals(1, ok("GET", ITEMS, a).path("total").asInt());
        assertEquals(0, ok("GET", ITEMS, b).path("total").asInt());
        assertFalse(ok("GET", path, b).asBoolean());
        ok("DELETE", path, b);
        assertTrue(ok("GET", path, a).asBoolean());
        ok("PUT", path, b);
        ok("DELETE", path, a);
        ok("DELETE", path, a);
        assertFalse(ok("GET", path, a).asBoolean());
        assertTrue(ok("GET", path, b).asBoolean());
    }

    @Test
    void listsStablePagesWithStringIds() throws Exception {
        String a = login(register(), OLD);
        long first = stock("600761");
        long second = stock("600762");
        for (long id : List.of(first, second, first)) {
            ok("PUT", ITEMS + "/" + id, a);
        }
        for (int page : List.of(1, 2, 1)) {
            JsonNode result = ok("GET", ITEMS + "?pageSize=1&pageNum=" + page, a);
            assertEquals(2, result.path("total").asInt());
            assertEquals(page, result.path("page").asInt());
            assertEquals(1, result.path("records").size());
            JsonNode row = result.path("records").get(0);
            assertTrue(row.path("securityId").isString());
            assertEquals(Long.toString(page == 1 ? second : first), row.path("securityId").asString());
            assertFalse(row.has("userId") || row.has("passwordHash"));
        }
        assertTrue(ok("GET", ITEMS + "?pageNum=2147483647", a).path("records").isEmpty());
        for (String q : List.of("pageNum=0", "pageNum=1&pageNum=2", "pageSize=101", "pageSize=-1")) {
            data(send("GET", ITEMS + "?" + q, a, null), 400, 3006);
        }
    }

    @Test
    void keepsChangedSecuritiesButRejectsNewMemberships() throws Exception {
        String a = login(register(), OLD);
        String b = login(register(), OLD);
        data(send("PUT", ITEMS + "/0", a, null), 400, 3001);
        data(send("PUT", ITEMS + "/" + Long.MAX_VALUE, a, null), 404, 3002);
        long id = stock("600761");
        String path = ITEMS + "/" + id;
        ok("PUT", path, a);
        for (String status : List.of("ST", "UNKNOWN", "DELISTED")) {
            String st = status.equals("DELISTED") ? "NORMAL" : status;
            String listing = status.equals("DELISTED") ? status : "LISTED";
            db.update("""
                    UPDATE security SET current_st_status=?, listing_status=?,
                      st_status_date=IF(?='UNKNOWN', NULL, '2025-01-02'),
                      delist_date=IF(?='DELISTED', '2025-01-03', NULL) WHERE id=?
                    """, st, listing, st, listing, id);
            data(send("PUT", path, b, null), 409, 3009);
            assertFalse(ok("GET", path, b).asBoolean());
            var row = ok("GET", ITEMS, a).path("records").get(0);
            assertEquals(st, row.path("currentStStatus").asString());
            assertEquals(listing, row.path("listingStatus").asString());
            assertTrue(ok("GET", path, a).asBoolean());
        }
        ok("DELETE", path, a);
        assertFalse(ok("GET", path, a).asBoolean());
    }

    @Test
    void databaseEnforcesUniqueKeyAndRestrictsBothParents() throws Exception {
        String cookie = login(register(), OLD);
        long id = stock("600761");
        ok("PUT", ITEMS + "/" + id, cookie);
        assertThrows(DuplicateKeyException.class, () -> db.update(
                "INSERT INTO user_watchlist_item(user_id,security_id) VALUES(?,?)", users.get(0), id));
        for (String table : List.of("sys_user", "security")) {
            long key = table.equals("security") ? id : users.get(0);
            assertThrows(DataIntegrityViolationException.class,
                    () -> db.update("DELETE FROM " + table + " WHERE id=?", key));
            assertThrows(DataIntegrityViolationException.class,
                    () -> db.update("UPDATE " + table + " SET id=-id WHERE id=?", key));
        }
    }

    private String register() throws Exception {
        String name = "v07" + UUID.randomUUID().toString().substring(0, 8);
        data(send("POST", "/users", null, credentials(name, OLD)), 201, 0);
        users.add(db.queryForObject("SELECT id FROM sys_user WHERE username=?", Long.class, name));
        return name;
    }

    private long stock(String code) {
        db.update("""
                INSERT INTO security (code,name,exchange,board,security_type,listing_status,current_st_status,st_status_date)
                VALUES (?,'自选测试','SSE','MAIN','STOCK','LISTED','NORMAL','2025-01-02')
                """, code);
        long id = db.queryForObject("SELECT id FROM security WHERE exchange='SSE' AND code=?", Long.class, code);
        stocks.add(id);
        return id;
    }

    private int version(String name) {
        return db.queryForObject("SELECT token_version FROM sys_user WHERE username=?", Integer.class, name);
    }

    private String hash(String name) {
        return db.queryForObject("SELECT password_hash FROM sys_user WHERE username=?", String.class, name);
    }

    private static void assertNoSecrets(CapturedOutput output, String... values) {
        for (String value : values) {
            assertFalse(output.getAll().contains(value));
        }
        assertFalse(output.getAll().contains("$2a$"));
    }

    private String credentials(String name, String password) {
        return JSON.writeValueAsString(Map.of("username", name, "password", password));
    }

    private String change(String old, String next) {
        return JSON.writeValueAsString(Map.of("currentPassword", old, "newPassword", next));
    }

    private HttpResponse<String> signIn(String name, String password) throws Exception {
        return send("POST", "/auth/login", null, credentials(name, password));
    }

    private String login(String name, String password) throws Exception {
        var response = signIn(name, password);
        data(response, 200, 0);
        return tokens.track(response.headers().firstValue("Set-Cookie").orElseThrow().split(";")[0]);
    }

    private JsonNode ok(String method, String path, String cookie) throws Exception {
        return data(send(method, path, cookie, null), 200, 0);
    }

    private JsonNode data(HttpResponse<String> response, int status, int code) {
        assertEquals(status, response.statusCode());
        assertEquals("no-store", response.headers().firstValue("Cache-Control").orElseThrow());
        var result = JSON.readTree(response.body());
        assertEquals(code, result.path("code").asInt());
        assertTrue(result.has("data"));
        if (code == 0) {
            assertEquals("success", result.path("message").asString());
        } else {
            assertTrue(result.path("data").isNull());
        }
        return result.path("data");
    }

    private HttpResponse<String> send(String method, String path, String cookie, String body) throws Exception {
        return send(method, path, cookie, body, ORIGIN);
    }

    private HttpResponse<String> send(String method, String path, String cookie, String body, String origin)
            throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/v1" + path))
                .timeout(Duration.ofSeconds(20)).header("Origin", origin);
        if (cookie != null) request.header("Cookie", cookie);
        if (body != null) request.header("Content-Type", "application/json");
        request.method(method, body == null ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofString(body));
        return client.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class FaultConfig {
        @Bean
        UpdateFault updateFault() {
            return new UpdateFault();
        }
    }

    @Intercepts(@Signature(type = StatementHandler.class, method = "update", args = Statement.class))
    static class UpdateFault implements Interceptor {
        final AtomicBoolean fail = new AtomicBoolean();
        volatile CyclicBarrier barrier;

        @Override
        public Object intercept(Invocation invocation) throws Throwable {
            var handler = (StatementHandler) invocation.getTarget();
            if (!handler.getBoundSql().getSql().contains("token_version = token_version + 1")) {
                return invocation.proceed();
            }
            if (barrier != null) barrier.await(10, TimeUnit.SECONDS);
            Object result = invocation.proceed();
            if (fail.getAndSet(false)) throw new SQLException("test failure after password update");
            return result;
        }
    }
}
