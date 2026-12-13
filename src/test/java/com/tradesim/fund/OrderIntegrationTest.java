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
class OrderIntegrationTest extends FundBatchTwoTestSupport {
    @Autowired OrderService orders;
    @Autowired OrderReleaseService release;
    @Autowired TradeOrderMapper mapper;
    @Autowired FundLedgerService ledger;
    @Autowired OrderTime time;
    @Autowired Probe probe;
    @LocalServerPort int port;
    private boolean seededDay;
    private long security;
    private Fixture a;
    private final ExecutorService pool = Executors.newFixedThreadPool(2);
    private static final LocalDate DAY = LocalDate.of(2026,12,9);
    private static final JsonMapper JSON = JsonMapper.builder().build();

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
        jdbc.update("INSERT INTO market_trade_calendar(market_code,calendar_date,is_trading_day) VALUES('CN_A',?,1)", DAY);
        seededDay=true;
    }

    @AfterEach void stop() throws Exception {
        probe.hook.remove();
        pool.shutdownNow();
        assertTrue(pool.awaitTermination(15,SECONDS));
        if (security == 0) return;
        jdbc.update("DELETE f FROM fund_flow f JOIN trade_order o ON o.id=f.order_id WHERE o.security_id=?",security);
        jdbc.update("DELETE FROM trade_order WHERE security_id=?",security);
        jdbc.update("DELETE FROM security WHERE id=? AND name='order_fixture'",security);
        if (seededDay) jdbc.update("DELETE FROM market_trade_calendar WHERE market_code='CN_A' AND calendar_date=?", DAY);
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
        final ThreadLocal<AfterSql> hook = new ThreadLocal<>();
        public Object intercept(Invocation call) throws Throwable {
            Object result = call.proceed();
            if (hook.get()!=null) {
                var sql = ((StatementHandler)call.getTarget()).getBoundSql().getSql();
                hook.get().accept(sql.strip().replaceAll("\\s+"," ").toLowerCase(Locale.ROOT),
                        ((Statement)call.getArgs()[0]).getConnection());
            }
            return result;
        }
    }

    private static void rc(Connection c) throws SQLException {
        assertTrue(TransactionSynchronizationManager.isActualTransactionActive());
        assertEquals(Connection.TRANSACTION_READ_COMMITTED,c.getTransactionIsolation());
        assertFalse(c.getAutoCommit());
    }

    private void assertWaiting(long blocker, String table, Future<?> other) throws Exception {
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
    private void race(Runnable first, Runnable second, String table, Runnable locked) throws Exception {
        var reached=new CompletableFuture<Long>();
        var resume=new CountDownLatch(1);
        Future<?> holder=pool.submit(()->{
            probe.hook.set((sql,c)->{
                if (!reached.isDone() && (sql.startsWith("insert into fund_flow") || sql.startsWith("update trade_account"))) {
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

    private void race(Runnable first, Runnable second) throws Exception {
        race(first,second,"trade_account",()->{});
    }

    @Test void serializesFundsAndSemanticReplays() throws Exception {
        leaveBalance(a,"1005.00");
        String k=key();
        race(()->assertTrue(submit(k).created()),()->assertError(INSUFFICIENT_BALANCE,this::create));
        assertEquals(1,count("trade_order"));
        long id=Long.parseLong(submit(k).order().orderId());
        race(()->release.cancel(a.userId(),id),()->release.cancel(a.userId(),id));
        kSame();
        assertEquals(2,count("trade_order"));
        assertMoney();
    }

    void kSame() throws Exception {
        String k=key();
        race(()->submit(k),()->assertFalse(orders.submit(a.userId(),a.accountId(),k,buy("10.00")).created()));
    }

    @Test void differentIntentAndTransferRaces() throws Exception {
        String k=key();
        race(()->submit(k),()->assertError(ORDER_KEY_CONFLICT,
                ()->orders.submit(a.userId(),a.accountId(),k,buy("11"))));
        race(this::create,()->assertError(INSUFFICIENT_BALANCE,()->fundService.withdraw(a.userId(),"999000",key())));
        race(this::create,()->assertError(FUND_BALANCE_LIMIT_EXCEEDED,
                ()->fundService.deposit(a.userId(),"999000001",key())));
        race(()->fundService.deposit(a.userId(),"999000000",key()),this::create);
        race(()->fundService.withdraw(a.userId(),"999995980",key()),()->assertError(INSUFFICIENT_BALANCE,this::create));
        assertMoney();
    }

    @Test void closureAndHistoricalReplays() throws Exception {
        String k=key();
        race(()->submit(k),()->assertError(PENDING_ORDERS,()->accountService.closeAccount(a.userId())));
        long id=Long.parseLong(submit(k).order().orderId());
        release.cancel(a.userId(),id);
        leaveBalance(a,"0.00");
        race(()->accountService.closeAccount(a.userId()),()->assertError(ACCOUNT_CLOSED,this::create));
        at("2026-12-10T10:00");
        jdbc.update("UPDATE security SET listing_status='DELISTED' WHERE id=?",security);
        assertEquals("CANCELED",submit(k).order().status());
        assertEquals("CANCELED",orders.detail(a.userId(),id).status());
        assertEquals(1,orders.list(a.userId(),1,20,null,null,null).total());
        assertMoney();
    }

    @Test void cancelAndDuplicateWorkers() throws Exception {
        long id=create(), id2=create();
        at("15:00");
        assertError(PENDING_ORDERS,()->accountService.closeAccount(a.userId()));
        race(()->release.expire(a.accountId(),id),()->release.expire(a.accountId(),id));
        race(()->release.cancel(a.userId(),id2),()->release.expire(a.accountId(),id2));
        assertEquals("EXPIRED",orders.detail(a.userId(),id2).status());
        assertEquals(5,count("fund_flow"));
        assertMoney();
    }

    @Test void independentUsersDoNotShareKeysOrBalances() throws Exception {
        var b=openFundedAccount();
        String k=key();
        var reached=new CyclicBarrier(2);
        Callable<Submission> first=()->{ reached.await(8,SECONDS); return submit(k); };
        Callable<Submission> second=()->{ reached.await(8,SECONDS); return orders.submit(b.userId(),b.accountId(),k,buy("2")); };
        var x=pool.submit(first);
        var y=pool.submit(second);
        long own=Long.parseLong(x.get(12,SECONDS).order().orderId());
        long other=Long.parseLong(y.get(12,SECONDS).order().orderId());
        assertNotEquals(own,other);
        assertError(ORDER_NOT_FOUND,()->release.cancel(a.userId(),other));
        assertError(ORDER_NOT_FOUND,()->orders.detail(b.userId(),own));
        assertMoney();
    }

    @Test void admissionReadLocks() throws Exception {
        race(this::create,()->jdbc.update("UPDATE security SET current_st_status='ST' WHERE id=?",security),
                "security",()->{});
        assertError(ORDER_INELIGIBLE,this::create);
        jdbc.update("UPDATE security SET current_st_status='NORMAL' WHERE id=?",security);
        race(this::create,()->jdbc.update("UPDATE market_trade_calendar SET is_trading_day=0 WHERE calendar_date=?",DAY),
                "market_trade_calendar",()->{});
        assertError(NOT_TRADING_DAY,this::create);
        assertMoney();
    }

    @Test void beforeAndAfterCloseWhileWaiting() throws Exception {
        at("14:59:59");
        race(this::create,()->assertError(OUTSIDE_SESSION,this::create),"trade_account",()->at("15:00"));
        var row=orders.list(a.userId(),1,20,null,null,null).records().get(0);
        assertTrue(row.expiryPending());
        assertFalse(row.canCancel());
        assertEquals(1,count("trade_order"));
        assertMoney();
    }

    @Test void dateChangesWhileCalendarLocked() throws Exception {
        try (var c=Objects.requireNonNull(jdbc.getDataSource()).getConnection();var st=c.createStatement()) {
            c.setAutoCommit(false);
            var r=st.executeQuery("SELECT CONNECTION_ID()");
            r.next();
            long blocker=r.getLong(1);
            st.executeQuery("SELECT * FROM market_trade_calendar WHERE calendar_date='2026-12-09' FOR UPDATE").close();
            var waiting=pool.submit(()->assertError(OUTSIDE_SESSION,this::create));
            try {
                assertWaiting(blocker,"market_trade_calendar",waiting);
                at("2026-12-10T10:00");
            } finally { c.rollback(); }
            waiting.get(10,SECONDS);
        }
        assertError(MISSING_CALENDAR,this::create);
        assertEquals(0,count("trade_order"));
    }

    @ParameterizedTest
    @ValueSource(strings={"insert into trade_order","update fund_account","insert into fund_flow",
            "release:update trade_order","release:update fund_account","release:insert into fund_flow"})
    void rollsBackAfterRealWrites(String stage) {
        boolean cancel=stage.startsWith("release:");
        long id=cancel ? create() : 0;
        String k=key();
        var before=snapshot(a.accountId());
        var injected=new AtomicBoolean();
        assertTrue(AopUtils.isAopProxy(orders) && AopUtils.isAopProxy(release) && AopUtils.isAopProxy(ledger));
        assertThrows(IllegalTransactionStateException.class,()->ledger.initialize(null));
        probe.hook.set((sql,c)->{
            if (sql.startsWith(stage.replace("release:",""))) {
                rc(c);
                injected.set(true);
                throw new SQLException("Injected after physical write");
            }
        });
        try {
            assertThrows(RuntimeException.class,()->{
                if (cancel) release.cancel(a.userId(),id);
                else submit(k);
            });
        } finally { probe.hook.remove(); }
        assertTrue(injected.get());
        assertFalse(TransactionSynchronizationManager.isActualTransactionActive());
        assertEquals(before,snapshot(a.accountId()));
        assertEquals(cancel?1:0,count("trade_order"));
        if (cancel) {
            assertEquals("PENDING",orders.detail(a.userId(),id).status());
            release.cancel(a.userId(),id);
        } else assertTrue(submit(k).created());
        assertMoney();
    }

    @Test void repeatableReadAcrossConcurrentCommit() throws Exception {
        create();
        var counted=new CountDownLatch(1);
        var resume=new CountDownLatch(1);
        var seen=new AtomicInteger();
        var reader=pool.submit(()->{
            AtomicReference<Connection> conn = new AtomicReference<>();
            probe.hook.set((sql,c)->{
                if (!sql.contains("from trade_order")) return;
                assertEquals(Connection.TRANSACTION_REPEATABLE_READ,c.getTransactionIsolation());
                assertTrue(c.isReadOnly());
                seen.incrementAndGet();
                if (sql.startsWith("select count(")) {
                    conn.set(c);
                    counted.countDown();
                    assertTrue(resume.await(12,SECONDS));
                } else assertSame(conn.get(),c);
            });
            try { return orders.list(a.userId(),1,20,"PENDING",DAY,DAY); }
            finally { probe.hook.remove(); }
        });
        try {
            assertTrue(counted.await(10,SECONDS));
            create();
        } finally { resume.countDown(); }
        var old=reader.get(10,SECONDS);
        assertEquals(2,seen.get());
        assertEquals(1,old.total());
        assertEquals(1,old.records().size());
        var fresh=orders.list(a.userId(),Integer.MAX_VALUE,100,null,null,null);
        assertEquals(2,fresh.total());
        assertTrue(fresh.records().isEmpty());
    }

    @Test void thousandFailingCandidatesCannotStarveNextOrder() {
        long last=0;
        for (int i=0;i<1001;i++)
            last=Long.parseLong(orders.submit(a.userId(),a.accountId(),key(),buy("0.01")).order().orderId());
        at("2026-12-10T09:00");
        jdbc.update("UPDATE sys_user SET status='DISABLED' WHERE id=?",a.userId());
        jdbc.update("UPDATE security SET listing_status='DELISTED' WHERE id=?",security);
        var task=new OrderExpiryScheduler(mapper,release,time);
        var failures=new AtomicInteger();
        probe.hook.set((sql,c)->{
            if(sql.startsWith("update trade_order")) {
                rc(c);
                failures.incrementAndGet();
                throw new SQLException("Synthetic expiry failure");
            }
        });
        try { task.scan(); } finally { probe.hook.remove(); }
        assertEquals(1000,failures.get());
        assertEquals(1001,orders.list(a.userId(),1,1,"PENDING",null,null).total());
        task.scan();
        assertEquals("EXPIRED",mapper.find(a.accountId(),last).getStatus());
        assertEquals(1000,orders.list(a.userId(),1,1,"PENDING",null,null).total());
        assertMoney();
        // A fresh scanner starts at the beginning and must retry the failed rows.
        new OrderExpiryScheduler(mapper,release,time).scan();
        assertEquals(0,orders.list(a.userId(),1,1,"PENDING",null,null).total());
        assertMoney();
    }

    @Test void workerCommitsIndependentlyOfCallerAndAuditDetectsCorruption() {
        long id=create();
        var b=openFundedAccount();
        orders.submit(b.userId(),b.accountId(),key(),buy("1"));
        create();
        fundService.deposit(a.userId(),"3",key());
        fundService.withdraw(a.userId(),"2",key());
        at("15:10");
        transactions.executeWithoutResult(outer->{
            release.expire(a.accountId(),id);
            outer.setRollbackOnly();
        });
        assertEquals("EXPIRED",orders.detail(a.userId(),id).status());
        assertMoney();
        transactions.executeWithoutResult(tx->{
            jdbc.update("UPDATE fund_account SET frozen_balance=frozen_balance+1 WHERE account_id=?",a.accountId());
            assertEquals(List.of(1,0,1,0),audit());
            tx.setRollbackOnly();
        });
        assertMoney();
    }

    private List<Integer> audit() {
        try {
            var text=Files.readString(Path.of("sql/v0.8.0-order-reconcile.sql"));
            return Arrays.stream(text.split(";")).filter(s->!s.isBlank())
                    .map(s->jdbc.queryForList(s).size()).toList();
        } catch(java.io.IOException e) { throw new AssertionError(e); }
    }

    private void assertMoney() {
        transactions.executeWithoutResult(tx->{
            var hits=audit();
            System.out.printf("R1-R4 accounts=%d orders=%d flows=%d hits=%s%n",
                    count("fund_account"),count("trade_order"),count("fund_flow"),hits);
            assertEquals(List.of(0,0,0,0),hits);
            assertEquals(0,jdbc.queryForObject("""
                SELECT COUNT(*) FROM trade_order o LEFT JOIN trade_account a ON a.id=o.account_id
                LEFT JOIN security s ON s.id=o.security_id WHERE s.id IS NULL OR a.id IS NULL
                """,Integer.class));
        });
    }

    @Test void boardAndFeeBoundaries() {
        var stock=new com.tradesim.market.entity.Security();
        stock.setExchange("SSE");
        stock.setBoard("STAR");
        for(int q:List.of(200,201,100000))
            assertNotNull(OrderRules.calculate(OrderRules.input("1","1",q),stock));
        for(int q:List.of(199,100001))
            assertError(INVALID_ORDER_QUANTITY,()->OrderRules.calculate(OrderRules.input("1","1",q),stock));
        stock.setExchange("SZSE");
        stock.setBoard("CHINEXT");
        assertError(INVALID_ORDER_QUANTITY,()->OrderRules.calculate(OrderRules.input("1","1",300100),stock));
        assertEquals("5.01",OrderRules.calculate(buy("166.67"),stock).fee().toPlainString());
        assertEquals("999999999.03",OrderRules.calculate(buy("9997000.89"),stock).reserve().toPlainString());
        assertError(RESERVE_LIMIT,()->OrderRules.calculate(OrderRules.input("1","9997000.89",200),stock));
        assertError(INVALID_ORDER_PRICE,()->buy("9997000.90"));
        assertError(INVALID_ORDER_QUANTITY,()->OrderRules.calculate(OrderRules.input("1","1",201),stock));
        assertNotNull(OrderRules.calculate(OrderRules.input("1","1",300000),stock));
    }

    @Test void sessions() {
        for(String t:List.of("09:29:59","11:30","12:59:59","15:00")) {
            at(t);
            assertEquals(4002,orders.preview(a.userId(),buy("10")).reasonCode());
            assertError(OUTSIDE_SESSION,this::create);
        }
        for(String t:List.of("09:30","11:29:59","13:00","14:59:59")) {
            at(t);
            assertTrue(orders.preview(a.userId(),buy("10")).canSubmit());
        }
        assertEquals(0,count("trade_order"));
        assertEquals(1,count("fund_flow"));
    }

    private final HttpClient client=HttpClient.newHttpClient();

    private HttpResponse<String> request(String path,String cookie,String body,String key,String expected) throws Exception {
        var req=HttpRequest.newBuilder(URI.create("http://127.0.0.1:"+port+"/api/v1"+path)).timeout(Duration.ofSeconds(10));
        if (body!=null) req.header("Origin",ORIGIN).header("Content-Type","application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body));
        if (cookie!=null) req.header("Cookie",cookie);
        if (key!=null) req.header("Idempotency-Key",key);
        if (expected!=null) req.header("X-Expected-Account-Id",expected);
        return client.send(req.build(),HttpResponse.BodyHandlers.ofString());
    }

    private String login(Fixture f)throws Exception {
        var res=request("/auth/login",null,JSON.writeValueAsString(Map.of(
                "username",f.user().username(),"password",PASSWORD)),null,null);
        assertEquals(200,res.statusCode(),res.body());
        return jwtCookies.track(res.headers().firstValue("Set-Cookie").orElseThrow().split(";")[0]);
    }

    private JsonNode expect(HttpResponse<String> r,int status,int code) {
        assertEquals(status,r.statusCode(),r.body());
        var result=JSON.readTree(r.body());
        assertEquals(code,result.path("code").asInt(),r.body());
        assertEquals("no-store",r.headers().firstValue("Cache-Control").orElseThrow());
        return result.path("data");
    }

    @Test void httpContractAndLostResponseIdentityChange() throws Exception {
        var b=openFundedAccount();
        String one=login(a),two=login(b),key=key(),expected=""+a.accountId();
        String body="{\"securityId\":\""+security+"\",\"orderPrice\":\"10.0\",\"orderQuantity\":100}";
        String url="/orders";
        expect(request(url,null,null,null,null),401,1006);
        var noOrigin=HttpRequest.newBuilder(URI.create("http://127.0.0.1:"+port+"/api/v1/orders"))
                .header("Cookie",one).header("Content-Type","application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body)).build();
        expect(client.send(noOrigin,HttpResponse.BodyHandlers.ofString()),403,1008);
        expect(request(url,one,body,key,null),400,1001);
        expect(request(url,one,body,key.toUpperCase(Locale.ROOT),expected),400,1001);
        for(String malformed:List.of(body+"{}",body.replace("100}","100.0}"),body.replace("100}","\"100\"}"),
                body.replace("100}","1e2}"),body.replace("\"10.0\"","10"),body.replace("100}","100,\"orderQuantity\":100}")))
            expect(request(url,one,malformed,key,expected),400,1002);
        expect(request(url,one,body.replace("100}","100,\"userId\":1}"),key,expected),400,1001);
        expect(request(url,one,body.replace("10.0","10.001"),key,expected),400,4005);
        expect(request(url,one,body.replace("100}","101}"),key,expected),400,4006);
        assertTrue(expect(request(url+"/preview",one,body,null,null),200,0).path("canSubmit").asBoolean());
        assertEquals(0,count("trade_order"));
        expect(request(url,one,body,key,expected),201,0);
        expect(request(url,two,body,key,expected),409,4012);
        var replay=expect(request(url,one,body.replace("10.0","10.00"),key,expected),200,0);
        assertEquals("1005.00",replay.path("frozenAmount").asString());
        String detail=url+"/"+replay.path("orderId").asString();
        assertEquals(1,count("trade_order"));
        expect(request(url,one,body.replace("10.0","11"),key,expected),409,4009);
        expect(request(detail,one,null,null,null),200,0);
        var other=request(detail,two,null,null,null);
        expect(other,404,4007);
        assertEquals(other.body(),request(url+"/9223372036854775807",two,null,null,null).body());
        expect(request(detail+"/cancel",two,"",null,null),404,4007);
        for(String q:List.of("?page=1&page=2","?startDate=2026-02-30","?page=2147483648","?status=bad"))
            expect(request(url+q,one,null,null,null),400,1001);
        assertEquals(1,expect(request(url+"?status=PENDING&startDate="+DAY,one,null,null,null),200,0)
                .path("records").size());
        at("12:00");
        assertEquals("CANCELED",expect(request(detail+"/cancel",one,"",null,null),200,0).path("status").asString());
        expect(request(detail+"/cancel",one,"",null,null),200,0);
        at("2026-12-10T10:00");
        assertEquals("CANCELED",expect(request(url,one,body,key,expected),200,0).path("status").asString());
        jdbc.update("UPDATE sys_user SET token_version=token_version+1 WHERE id=?",a.userId());
        expect(request(url,one,body,key,expected),401,1007);
        assertMoney();
    }
}
