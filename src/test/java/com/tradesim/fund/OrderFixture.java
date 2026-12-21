package com.tradesim.fund;

import com.tradesim.exception.BusinessException;
import com.tradesim.fund.service.FundLedgerService;
import com.tradesim.order.mapper.TradeOrderMapper;
import com.tradesim.order.service.*;
import com.tradesim.order.task.OrderExpiryScheduler;
import com.tradesim.order.vo.OrderViews.*;
import com.tradesim.testing.IsolatedDatabaseTest;
import org.apache.ibatis.executor.statement.StatementHandler;
import org.apache.ibatis.plugin.*;
import org.apache.ibatis.session.ResultHandler;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.aop.support.AopUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.*;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.net.http.*;
import java.nio.file.*;
import java.sql.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

import static com.tradesim.enums.ErrorCode.*;
import static com.tradesim.testing.TrustedOriginRequests.ORIGIN;
import static java.util.concurrent.TimeUnit.SECONDS;
import static org.junit.jupiter.api.Assertions.*;

@IsolatedDatabaseTest
@SpringBootTest(webEnvironment=SpringBootTest.WebEnvironment.RANDOM_PORT, properties={
        "server.address=127.0.0.1", "tradesim.jwt.cookie-secure=false",
        "tradesim.csrf.trusted-origins="+ORIGIN})
abstract class OrderFixture extends FundBatchTwoTestSupport {
    @Autowired OrderService orders;
    @Autowired BuyOrderMatchingService matching;
    @Autowired BuyMatchingWorker worker;
    static final LocalDate TARGET=LocalDate.of(2026,12,11);
    static final LocalDate RELEASE=LocalDate.of(2026,12,14);
    final List<Long> logIds=new ArrayList<>();
    @Autowired OrderReleaseService release;
    @Autowired TradeOrderMapper mapper;
    @Autowired FundLedgerService ledger;
    @Autowired OrderTime time;
    @Autowired Probe probe;
    @LocalServerPort int port;
    boolean seededDay;
    boolean seededHistory;
    long security;
    Fixture a;
    final ExecutorService pool = Executors.newFixedThreadPool(2);
    static final LocalDate DAY = LocalDate.of(2026,12,9);
    static final JsonMapper JSON = JsonMapper.builder().build();

    @TestConfiguration(proxyBeanMethods=false)
    static class Config {
        @Bean Probe orderProbe() { return new Probe(); }
        @Bean @Primary OrderTime controlledTime() { return new OrderTime(new TestClock()); }
    }

    static final class TestClock extends Clock {
        volatile Instant instant;
        public Instant instant() { return instant; }
        public ZoneId getZone() { return OrderRules.ZONE; }
        public Clock withZone(ZoneId zone) { return Clock.fixed(instant, zone); }
    }

    void at(String t) {
        var date = t.contains("T") ? LocalDateTime.parse(t) : DAY.atTime(LocalTime.parse(t));
        ((TestClock)time.clock()).instant = date.atZone(OrderRules.ZONE).toInstant();
    }

    @BeforeEach void start() {
        at("10:00");
        a = openFundedAccount();
        String code = String.format("60%04d", ThreadLocalRandom.current().nextInt(10000));
        jdbc.update("""
            INSERT INTO security(code,name,exchange,board,security_type,listing_status,current_st_status,st_status_date)
            VALUES (?,'order_fixture','SSE','MAIN','STOCK','LISTED','NORMAL',?)
            """,code,DAY);
        security = jdbc.queryForObject("SELECT id FROM security WHERE exchange='SSE' AND code=?",Long.class,code);
        jdbc.update("""
            INSERT INTO market_trade_calendar(market_code,calendar_date,is_trading_day)
            VALUES('CN_A',?,1),('CN_A','2026-12-10',0),('CN_A',?,1),('CN_A','2026-12-12',0),('CN_A','2026-12-13',0),('CN_A',?,1)
            """,DAY,TARGET,RELEASE);
        seededDay=true;
    }

    @AfterEach void stop() throws Exception {
        probe.hook.remove();
        pool.shutdownNow();
        assertTrue(pool.awaitTermination(15,SECONDS));
        if (security == 0) return;
        cleanupSecurity(security);
        for(long id:logIds) jdbc.update("DELETE FROM market_sync_log WHERE id=?",id);
        if (seededHistory) jdbc.update("DELETE FROM market_trade_calendar WHERE market_code='CN_A' AND calendar_date='2026-12-08'");
        if (seededDay) jdbc.update("DELETE FROM market_trade_calendar WHERE market_code='CN_A' AND calendar_date IN (?, '2026-12-10','2026-12-12','2026-12-13', ?, ?)", DAY,TARGET,RELEASE);
    }

    void cleanupSecurity(long security) {
        jdbc.update("DELETE f FROM fund_flow f JOIN trade_order o ON o.id=f.order_id WHERE o.security_id=?",security);
        jdbc.update("DELETE FROM position_t1_release WHERE security_id=?",security);
        jdbc.update("DELETE FROM trade_position WHERE security_id=?",security);
        jdbc.update("DELETE FROM trade_execution WHERE security_id=?",security);
        jdbc.update("DELETE FROM security_daily_bar WHERE security_id=?",security);
        jdbc.update("DELETE FROM trade_order WHERE security_id=?",security);
        jdbc.update("DELETE FROM security WHERE id=? AND name='order_fixture'",security);
    }

    OrderRules.Input buy(String price) { return OrderRules.input(""+security, price, 100); }
    Submission submit(String key) { return orders.submit(a.userId(),a.accountId(),key,buy("10")); }
    long create() { return Long.parseLong(submit(key()).order().orderId()); }
    int count(String table) { return jdbc.queryForObject("SELECT COUNT(*) FROM "+table, Integer.class); }

    @FunctionalInterface interface AfterSql { void accept(String sql, Connection c) throws Exception; }

    @Intercepts({
        @Signature(type=StatementHandler.class, method="update",args={Statement.class}),
        @Signature(type=StatementHandler.class, method="query",args={Statement.class, ResultHandler.class})
    })
    static class Probe implements Interceptor {
        final AtomicReference<LocalDateTime> eventClock=new AtomicReference<>();
        final AtomicReference<AfterSql> http=new AtomicReference<>();
        final ThreadLocal<AfterSql> hook = new ThreadLocal<>();
        public Object intercept(Invocation call) throws Throwable {
            Object result = call.proceed();
            var active=hook.get()!=null ? hook.get() : http.get();
            if (active!=null) {
                var sql = ((StatementHandler)call.getTarget()).getBoundSql().getSql();
                if(eventClock.get()!=null && sql.contains("UTC_TIMESTAMP(6)")) result=List.of(eventClock.get());
                active.accept(sql.strip().replaceAll("\\s+"," ").toLowerCase(Locale.ROOT),
                        ((Statement)call.getArgs()[0]).getConnection());
            }
            return result;
        }
    }

    static void rc(Connection c) throws SQLException {
        assertTrue(TransactionSynchronizationManager.isActualTransactionActive());
        assertEquals(Connection.TRANSACTION_READ_COMMITTED,c.getTransactionIsolation());
        assertFalse(c.getAutoCommit());
    }

    void assertWaiting(long blocker, String table, Future<?> other) throws Exception {
        long end=System.nanoTime()+SECONDS.toNanos(10);
        do {
            if (other.isDone()) fail("Operation finished before lock: "+other.get());
            if (jdbc.queryForObject("""
                SELECT COUNT(*) FROM performance_schema.data_lock_waits w
                JOIN performance_schema.threads t ON t.thread_id=w.blocking_thread_id
                JOIN performance_schema.data_locks l ON l.engine=w.engine
                    AND l.engine_lock_id=w.requesting_engine_lock_id
                WHERE t.processlist_id=? AND l.object_schema=DATABASE() AND l.object_name=?
                    AND l.lock_type='RECORD' AND w.requesting_thread_id<>w.blocking_thread_id
                """,Integer.class,blocker,table)>0) {
                System.out.println("Observed record wait: "+table+" blocker="+blocker);
                return;
            }
            Thread.sleep(15);
        } while (System.nanoTime()<end);
        fail("No observed lock wait on "+table);
    }

    // Hold the actual writer immediately after SQL and before its transaction commits.
    void race(Runnable first, Runnable second, String table, Runnable locked) throws Exception {
        var reached=new CompletableFuture<Long>();
        var resume=new CountDownLatch(1);
        Future<?> holder=pool.submit(()->{
            probe.hook.set((sql,c)->{
                if (!reached.isDone() && (sql.startsWith("insert into fund_flow") || sql.startsWith("update trade_account") || sql.startsWith("update trade_position"))) {
                    rc(c);
                    try (var st=c.createStatement(); var r=st.executeQuery("SELECT CONNECTION_ID()")) {
                        r.next();
                        reached.complete(r.getLong(1));
                    }
                    assertTrue(resume.await(15,SECONDS));
                }
            });
            try { first.run(); } catch (Throwable e) { reached.completeExceptionally(e); throw e; }
            finally { probe.hook.remove(); }
        });
        long blocker=reached.get(12,SECONDS);
        var waiter=pool.submit(second);
        try {
            assertWaiting(blocker,table,waiter);
            locked.run();
        } finally { resume.countDown(); }
        holder.get(15,SECONDS);
        waiter.get(15,SECONDS);
    }

    void race(Runnable first, Runnable second) throws Exception {
        race(first,second,"trade_account",()->{});
    }

    void match(long id) { worker.match(mapper.find(a.accountId(),id)); }

    long log(String status) {
        long id=transactions.execute(tx->{
            jdbc.update("""
            INSERT INTO market_sync_log(task_type,trigger_type,target_start_date,target_end_date,status,started_at,finished_at)
            VALUES('DAILY_BAR','MANUAL',?,?,?,'2026-12-11 15:01:00',IF(?='RUNNING',NULL,'2026-12-11 15:02:00'))
            """,TARGET,TARGET,status,status);
            return jdbc.queryForObject("SELECT LAST_INSERT_ID()",Long.class);
        });
        logIds.add(id);
        return id;
    }

    long success() { at(TARGET+"T15:05"); return log("SUCCESS"); }

    void bar(String open,String low,int trading,Integer st) {
        jdbc.update("""
            INSERT INTO security_daily_bar(security_id,trade_date,open_price,high_price,low_price,close_price,
                volume,amount,trade_status,is_st) VALUES(?,?,?,250,?,?,10000,100000,?,?)
            """,security,TARGET,open,low,open,trading,st);
    }

    final HttpClient client=HttpClient.newHttpClient();

    HttpResponse<String> request(String path,String cookie,String body,String key,String expected) throws Exception {
        var req=HttpRequest.newBuilder(URI.create("http://127.0.0.1:"+port+"/api/v1"+path)).timeout(Duration.ofSeconds(10));
        if (body!=null) req.header("Origin",ORIGIN).header("Content-Type","application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body));
        if (cookie!=null) req.header("Cookie",cookie);
        if (key!=null) req.header("Idempotency-Key",key);
        if (expected!=null) req.header("X-Expected-Account-Id",expected);
        return client.send(req.build(),HttpResponse.BodyHandlers.ofString());
    }

    String login(Fixture f)throws Exception {
        var res=request("/auth/login",null,JSON.writeValueAsString(Map.of(
                "username",f.user().username(),"password",PASSWORD)),null,null);
        assertEquals(200,res.statusCode(),res.body());
        return jwtCookies.track(res.headers().firstValue("Set-Cookie").orElseThrow().split(";")[0]);
    }

    JsonNode expect(HttpResponse<String> r,int status,int code) {
        assertEquals(status,r.statusCode(),r.body());
        var result=JSON.readTree(r.body());
        assertEquals(code,result.path("code").asInt(),r.body());
        assertEquals("no-store",r.headers().firstValue("Cache-Control").orElseThrow());
        return result.path("data");
    }
}
