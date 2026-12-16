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

@Import(OrderFixture.Config.class)
class OrderIntegrationTest extends OrderFixture {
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

    private void reconcile(int fills, String cost) {
        assertFalse(TransactionSynchronizationManager.isActualTransactionActive());
        assertEquals(fills,count("trade_execution"));
        assertEquals(fills,count("position_t1_release"));
        assertEquals(fills,count("fund_flow WHERE flow_type='BUY_SETTLEMENT'"));
        assertEquals(fills,count("trade_order WHERE status='FILLED'"));
        assertEquals(fills,jdbc.queryForObject("""
            SELECT COUNT(*) FROM trade_execution e JOIN trade_order o ON o.id=e.order_id
            JOIN position_t1_release r ON r.execution_id=e.id
            JOIN fund_flow f ON f.execution_id=e.id AND f.order_id=o.id
            JOIN market_sync_log l ON l.id=e.market_sync_log_id
            WHERE o.account_id=e.account_id AND o.security_id=e.security_id AND o.order_quantity=e.quantity
              AND o.status='FILLED' AND e.side='BUY' AND e.market_trade_date=o.target_trade_date
              AND l.status='SUCCESS' AND r.status='PENDING' AND r.quantity=e.quantity AND r.release_date=?
              AND f.settlement_amount=e.amount+e.commission AND f.amount=0
              AND o.frozen_amount=f.settlement_amount+COALESCE((SELECT amount FROM fund_flow
                  WHERE order_id=o.id AND flow_type='ORDER_UNFREEZE'),0)
            """,Integer.class,RELEASE));
        assertEquals(0,count("""
            (SELECT balance_before,frozen_before,LAG(balance_after) OVER (ORDER BY id) a,
                LAG(frozen_after) OVER (ORDER BY id) b FROM fund_flow) t
            WHERE balance_before<>a OR frozen_before<>b
            """));
        assertEquals(1,jdbc.queryForObject("""
            SELECT COUNT(*) FROM trade_position p JOIN fund_account f USING(account_id)
            WHERE p.total_quantity=? AND p.t1_locked_quantity=p.total_quantity AND p.available_quantity=0
              AND p.frozen_quantity=0 AND p.cost_amount=? AND f.frozen_balance=0
              AND f.available_balance=1000000-p.cost_amount
              AND p.cost_amount=(SELECT SUM(amount+commission) FROM trade_execution)
              AND f.available_balance=(SELECT SUM(amount) FROM fund_flow)
            """,Integer.class,100*fills,cost));
        var flows=fundService.getMyFundFlows(a.userId(),1,20).getRecords();
        assertEquals(fills,flows.stream().filter(f->"BUY_SETTLEMENT".equals(f.getFlowType())
                && f.getExecutionId()!=null && !"0.00".equals(f.getSettlementAmount())).count());
        System.out.printf("BUY reconciled fills=%d cost=%s locked=%d%n",fills,cost,100*fills);
    }

    @Test void openImprovementAndUniqueLinks() {
        String k=key();
        var order=submit(k).order();
        bar("9.1234","9",1,0);
        long latest=success();
        matching.matchTradeDate(TARGET);
        matching.matchTradeDate(TARGET);
        assertEquals("FILLED",submit(k).order().status());
        assertEquals(1,orders.list(a.userId(),1,20,"FILLED",null,null).total());
        assertEquals(1,count("trade_execution WHERE price=9.1234 AND amount=912.34 AND commission=5 AND market_sync_log_id="+latest));
        assertEquals(1,count("fund_flow WHERE flow_type='ORDER_UNFREEZE' AND amount=87.66 AND frozen_before=87.66"));
        reconcile(1,"917.34");
        for(String table:List.of("trade_execution","fund_flow","position_t1_release")) {
            String columns=String.join(",",jdbc.queryForList("""
                SELECT column_name FROM information_schema.columns WHERE table_schema=DATABASE()
                AND table_name=? AND column_name<>'id' ORDER BY ordinal_position
                """,String.class,table));
            String source=table.equals("fund_flow") ? " WHERE flow_type='BUY_SETTLEMENT'" : "";
            var duplicate=assertThrows(org.springframework.dao.DuplicateKeyException.class,()->
                jdbc.update("INSERT INTO "+table+" ("+columns+") SELECT "+columns+" FROM "+table+source));
            assertEquals(1062,((SQLException)duplicate.getMostSpecificCause()).getErrorCode());
        }
        assertEquals("FILLED",release.cancel(a.userId(),Long.parseLong(order.orderId())).status());
        reconcile(1,"917.34");
    }

    @Test void touchLimitCommissionRoundsUpWithoutRefund() {
        orders.submit(a.userId(),a.accountId(),key(),buy("166.67"));
        bar("180","166.67",1,0);
        success();
        matching.matchTradeDate(TARGET);
        assertEquals(1,count("trade_execution WHERE price=166.67 AND amount=16667 AND commission=5.01"));
        assertEquals(0,count("fund_flow WHERE flow_type='ORDER_UNFREEZE'"));
        reconcile(1,"16672.01");
    }

    @ParameterizedTest @ValueSource(strings={"missing","halt","st","unknown","above"})
    void expiresOnlyAfterSuccess(String reason) {
        long id=create();
        if (!reason.equals("missing")) bar("12",reason.equals("above")?"11":"9",reason.equals("halt")?0:1,
                reason.equals("unknown")?null:(reason.equals("st")?1:0));
        success();
        matching.matchTradeDate(TARGET);
        assertEquals("EXPIRED",orders.detail(a.userId(),id).status());
        assertEquals(0,count("trade_execution"));
        assertEquals(1,count("fund_flow WHERE flow_type='ORDER_UNFREEZE' AND amount=1005"));
        assertMoney();
    }

    @ParameterizedTest @ValueSource(strings={"RUNNING","FAILED","PARTIAL"})
    void latestLogWinsAndRestartRecovers(String status) {
        long id=create();
        bar("9","9",1,0);
        var before=snapshot(a.accountId());
        at(TARGET+"T15:00");
        var scanner=new OrderExpiryScheduler(mapper,matching,time);
        scanner.scan();
        assertEquals("PENDING",release.cancel(a.userId(),id).status());
        log(status);
        scanner.scan();
        assertEquals(before,snapshot(a.accountId()));
        log("SUCCESS");
        log(status);
        scanner.scan();
        matching.matchTradeDate(TARGET);
        assertEquals(before,snapshot(a.accountId()));
        assertEquals("PENDING",orders.detail(a.userId(),id).status());
        long latest=success();
        new OrderExpiryScheduler(mapper,matching,time).scan();
        scanner.scan();
        assertEquals(1,count("trade_execution WHERE market_sync_log_id="+latest));
        reconcile(1,"905");
    }

    @Test void calendarAndCutoffFailClosed() {
        jdbc.update("UPDATE market_trade_calendar SET is_trading_day=0 WHERE calendar_date IN (?,?)",TARGET,RELEASE);
        assertFalse(orders.preview(a.userId(),buy("10")).canSubmit());
        assertError(MISSING_CALENDAR,this::create);
        jdbc.update("UPDATE market_trade_calendar SET is_trading_day=1 WHERE calendar_date=?",TARGET);
        long id=create();
        var before=snapshot(a.accountId());
        bar("9","9",1,0);
        success();
        assertError(MISSING_CALENDAR,()->match(id));
        jdbc.update("UPDATE market_trade_calendar SET is_trading_day=1 WHERE calendar_date=?",RELEASE);
        at(TARGET+"T14:59:59");
        matching.matchTradeDate(TARGET);
        at(TARGET+"T15:05");
        jdbc.update("UPDATE market_trade_calendar SET is_trading_day=0 WHERE calendar_date=?",TARGET);
        matching.matchTradeDate(TARGET);
        assertEquals(before,snapshot(a.accountId()));
        assertEquals(0,count("trade_execution"));
        assertEquals("PENDING",orders.detail(a.userId(),id).status());
    }

    @Test void concurrentMatchingClosureAndAccumulation() throws Exception {
        long one=create(),two=create(),three=create();
        bar("9","9",1,0);
        success();
        race(()->match(one),()->match(one));
        assertEquals(1,count("trade_execution"));
        race(()->match(two),()->match(three));
        reconcile(3,"2715");
    }

    @Test void closureWaitsForFill() throws Exception {
        long id=create();
        bar("9","9",1,0);
        success();
        race(()->match(id),()->assertError(ACCOUNT_HAS_POSITION,()->accountService.closeAccount(a.userId())));
        reconcile(1,"905");
        fundService.withdraw(a.userId(),"999095",key());
        assertError(ACCOUNT_HAS_POSITION,()->accountService.closeAccount(a.userId()));
        assertEquals(1,count("trade_account WHERE status='ACTIVE'"));
    }

    @ParameterizedTest @ValueSource(strings={"insert into trade_execution","insert into trade_position",
            "insert into position_t1_release","insert into fund_flow","update trade_order"})
    void mysqlFaultRollsBackAndNextOrderCommits(String stage) throws Exception {
        long id=create(),second=create();
        bar("9","9",1,0);
        success();
        assertTrue(AopUtils.isAopProxy(worker));
        var before=snapshot(a.accountId());
        var injected=new AtomicBoolean();
        try(var observer=Objects.requireNonNull(jdbc.getDataSource()).getConnection(); var read=observer.createStatement()) {
            assertTrue(observer.getAutoCommit());
            probe.hook.set((sql,c)->{
                if(sql.startsWith(stage) && injected.compareAndSet(false,true)) {
                    rc(c);
                    try(var st=c.createStatement()) {
                        st.execute("SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='buy rollback probe'");
                    }
                }
            });
            try {
                var failure=assertThrows(RuntimeException.class,()->match(id));
                Throwable cause=failure;
                while(cause.getCause()!=null) cause=cause.getCause();
                assertEquals("45000",((SQLException)cause).getSQLState());
            } finally { probe.hook.remove(); }
            assertTrue(injected.get());
            assertFalse(TransactionSynchronizationManager.isActualTransactionActive());
            try(var rows=read.executeQuery("""
                SELECT (SELECT COUNT(*) FROM trade_execution)+(SELECT COUNT(*) FROM trade_position)
                    +(SELECT COUNT(*) FROM position_t1_release)+(SELECT COUNT(*) FROM fund_flow WHERE flow_type='BUY_SETTLEMENT')
                    +(SELECT COUNT(*) FROM trade_order WHERE status<>'PENDING')
                """)) { assertTrue(rows.next()); assertEquals(0,rows.getInt(1)); }
            assertEquals(before,snapshot(a.accountId()));
            System.out.println("MySQL 45000 rollback verified after "+stage);
        }
        match(second);
        matching.matchTradeDate(TARGET);
        reconcile(2,"1810");
    }

    static class RestartClock {
        @Bean @Primary OrderTime restartTime() {
            return new OrderTime(Clock.fixed(Instant.parse("2026-12-09T10:30:00Z"),OrderRules.ZONE));
        }
    }

    @Test void archivedDailyBarRecoveredOnApplicationReady() {
        // docs/testing/v0.5.0-development-database-backfill-acceptance.md, lines 99–100.
        jdbc.update("INSERT INTO market_trade_calendar(market_code,calendar_date,is_trading_day) VALUES('CN_A','2026-12-08',1)");
        seededHistory=true;
        jdbc.update("UPDATE security SET code='600000',st_status_date='2026-12-08' WHERE id=?",security);
        at("2026-12-08T10:00");
        var order=orders.submit(a.userId(),a.accountId(),key(),buy("10.40")).order();
        assertEquals("2026-12-09",order.targetTradeDate());
        jdbc.update("""
            INSERT INTO security_daily_bar(security_id,trade_date,open_price,high_price,low_price,close_price,
                pre_close_price,volume,amount,change_percent,trade_status,is_st)
            VALUES(?,'2026-12-09',10.3200,10.3400,10.1200,10.3200,10.2700,46473748,477143021.5800,0.486900,1,0)
            """,security);
        long id=log("SUCCESS");
        jdbc.update("""
            UPDATE market_sync_log SET target_start_date='2026-12-09',target_end_date='2026-12-09',
            started_at='2026-12-09 18:00:00',finished_at='2026-12-09 18:01:00' WHERE id=?
            """,id);
        for(int run=0;run<2;run++) {
            var app=new org.springframework.boot.SpringApplication(com.tradesim.TradesimApplication.class,RestartClock.class);
            app.addInitializers(new com.tradesim.testing.TestDatabaseGuard());
            try(var fresh=app.run("--spring.profiles.active=test","--tradesim.orders.expiry-enabled=true",
                    "--tradesim.market-data.scheduler.enabled=false","--server.address=127.0.0.1","--server.port=0",
                    "--tradesim.csrf.trusted-origins="+ORIGIN,"--tradesim.jwt.cookie-secure=false")) {
                assertNotNull(fresh.getBean(OrderExpiryScheduler.class));
                assertEquals(1,count("trade_execution WHERE price=10.32 AND amount=1032 AND commission=5"));
                assertEquals(1,count("trade_position WHERE cost_amount=1037 AND t1_locked_quantity=100"));
                assertEquals(1,count("position_t1_release WHERE release_date='2026-12-11'"));
                assertEquals(1,count("fund_account WHERE available_balance=998963 AND frozen_balance=0"));
                assertEquals(1,count("fund_flow WHERE flow_type='ORDER_UNFREEZE' AND amount=8"));
                System.out.println("ApplicationReady archived 600000 pass="+(run+1)+" fills=1 cost=1037 refund=8");
            }
        }
    }

    @Test void existingPositionRollbackDoesNotStopBatch() {
        long one=create(),two=create(),three=create();
        bar("9","9",1,0);
        success();
        match(one);
        var failed=new AtomicBoolean();
        probe.hook.set((sql,c)->{
            if(sql.startsWith("update trade_position") && failed.compareAndSet(false,true)) {
                rc(c);
                try(var st=c.createStatement()) {
                    st.execute("SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='existing position rollback'");
                }
            }
        });
        try { matching.matchTradeDate(TARGET); } finally { probe.hook.remove(); }
        assertTrue(failed.get());
        assertEquals("PENDING",orders.detail(a.userId(),two).status());
        assertEquals("FILLED",orders.detail(a.userId(),three).status());
        assertEquals(2,count("trade_execution"));
        assertEquals(2,count("position_t1_release"));
        assertEquals(1,count("fund_account WHERE frozen_balance=1005"));
        assertEquals(1,count("trade_position WHERE total_quantity=200 AND cost_amount=1810"));
        matching.matchTradeDate(TARGET);
        reconcile(3,"2715");
    }

    @Test void cancelAndDuplicateWorkers() throws Exception {
        long id=create(), id2=create();
        success();
        assertError(PENDING_ORDERS,()->accountService.closeAccount(a.userId()));
        race(()->match(id),()->match(id));
        race(()->match(id2),()->release.cancel(a.userId(),id2));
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
        assertFalse(row.expiryPending());
        assertTrue(row.canCancel());
        assertEquals(TARGET.toString(),row.targetTradeDate());
        assertEquals(TARGET+"T15:00:00+08:00",row.expireTime());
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
        assertError(NOT_TRADING_DAY,this::create);
        at("2026-12-08T10:00");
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
        success();
        jdbc.update("UPDATE sys_user SET status='DISABLED' WHERE id=?",a.userId());
        jdbc.update("UPDATE security SET listing_status='DELISTED' WHERE id=?",security);
        var task=new OrderExpiryScheduler(mapper,matching,time);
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
        new OrderExpiryScheduler(mapper,matching,time).scan();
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
        success();
        transactions.executeWithoutResult(outer->{
            match(id);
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
        assertEquals(TARGET.toString(),expect(request(url+"/preview",one,body,null,null),200,0).path("targetTradeDate").asString());
        for(String field:List.of("executionPrice","commission"))
            expect(request(url,one,body.replace("100}","100,\""+field+"\":1}"),key,expected),400,1001);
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
