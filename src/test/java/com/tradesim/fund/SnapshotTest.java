package com.tradesim.fund;

import com.tradesim.portfolio.*;
import com.tradesim.order.service.OrderRules;
import com.tradesim.order.service.OrderTime;
import com.tradesim.order.task.OrderExpiryScheduler;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.*;
import tools.jackson.databind.JsonNode;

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
class SnapshotTest extends SnapshotFixture {
    @ParameterizedTest @ValueSource(strings={"summary","allocation","history"}) void portfolioAuthorization(String ep) throws Exception {
        var user=createUser();
        String cookie=login(new Fixture(user,0));
        String path=ep.equals("history")?history:"/portfolio/"+ep;
        expect(request(path,null,null,null,null),401,1006);
        for(String param:List.of("accountId","userId"))
            expect(request(path+(path.contains("?")?"&":"?")+param+"=2",cookie,null,null,null),400,1001);
        String expired=cookie.substring(0,cookie.indexOf('=')+1)+
                com.tradesim.user.auth.ExpiredPortfolioToken.issue(testEnvironment,user.id());
        expect(request(path,expired,null,null,null),401,1007);
        expect(request(path,cookie,null,null,null),404,2002);
        openAccount(user);
        expect(request(path,cookie,null,null,null),409,2004);
        expect(request("/auth/logout",cookie,"{}",null,null),200,0);
        expect(request(path,cookie,null,null,null),401,1007);
        var active=login(a);
        jdbc.update("UPDATE sys_user SET status='DISABLED' WHERE id=?",a.userId());
        expect(request(path,active,null,null,null),403,1005);
    }
    @Test void atomicHistory() throws Exception{
        var cookie=login(a);
        assertTrue(get(history,cookie).path("points").isEmpty());
        series();
        var end=sale.plusDays(1);
        var old=get(history,cookie);
        assertEquals(5,old.path("points").size());
        assertEquals("1000000.0000",old.at("/points/1/totalAssets").asString());
        assertEquals("1000195.0000",old.at("/points/2/totalAssets").asString());
        assertEquals(old.at("/points/4/dailyReturn"),get(summary,cookie).path("dailyReturn"));
        assertEquals("2400.0000",get(allocation,cookie).at("/items/0/marketValue").asString());
        assertFalse(build(end));
        change(RELEASE,13);
        var fail=new AtomicBoolean(true);
        var pause=new AtomicBoolean(false);
        var entered=new CountDownLatch(1);
        var release=new CountDownLatch(1);
        org.springframework.context.ApplicationListener<org.springframework.context.ApplicationEvent> listener=e->{
            if(e instanceof org.springframework.context.PayloadApplicationEvent<?> event &&
                    event.getPayload() instanceof SnapshotPublication.Step step && step.day().equals(end)){
                if(step.stage().equals("detail") && fail.getAndSet(false))throw new IllegalStateException("D3");
                if(step.stage().equals("pointer") && pause.get()){
                    entered.countDown();
                    try{assertTrue(release.await(10,SECONDS));}catch(Exception ex){throw new AssertionError(ex);}
                }
            }
        };
        context.addApplicationListener(listener);
        try{
            assertThrows(IllegalStateException.class,()->build(end));
            assertEquals(old,get(history,cookie));
            assertEquals(7,count("account_asset_snapshot"));
            pause.set(true);
            var t=ticket(end);
            var job=pool.submit(()->publication.rebuild(t,a.accountId()));
            assertTrue(entered.await(10,SECONDS));
            assertEquals(old,get(history,cookie));
            var read=new CountDownLatch(1);
            var finishRead=new CountDownLatch(1);
            probe.http.set((sql,c)->{
                if(sql.contains("from fund_account")){
                    read.countDown();
                    assertTrue(finishRead.await(10,SECONDS));
                }
            });
            var reader=pool.submit(()->get(history,cookie));
            assertTrue(read.await(10,SECONDS));
            release.countDown();
            assertTrue(job.get(10,SECONDS));
            finishRead.countDown();
            assertEquals(old,reader.get(10,SECONDS));
            probe.http.set(null);
            leases.finish(t,"COMPLETE",0);
            var newer=get(history,cookie);
            for(int i=0;i<5;i++)assertEquals(i<2?1:2,newer.at("/points/"+i+"/revision").asInt());
            assertFalse(build(end));
            assertEquals(8,count("account_asset_snapshot"));
            assertEquals(0,count("position_valuation_snapshot where sellable_quantity is not null"));
            assertEquals("0.000000000000",newer.at("/points/1/dailyReturn").asString());
            at(end.plusDays(1)+"T16:00");
            assertTrue(get(history,cookie).at("/points/5/dataGap").asBoolean());
            assertTrue(get(summary,cookie).path("dailyReturn").isNull());
            assertTrue(get(history,login(openFundedAccount())).path("points").isEmpty());
        }finally{release.countDown();context.removeApplicationListener(listener);}
    }
    @Test void boundary() throws Exception{
        at("14:59:59.999999");
        var t=ticket(DAY);
        race(()->fundService.deposit(a.userId(),"100",key()),()->publication.rebuild(t,a.accountId()),
                "trade_account",()->at("15:00:01"));
        leases.finish(t,"COMPLETE",0);
        assertEquals("1000100.00",get(history,login(a)).at("/points/0/cashAssets").asString());
        at("15:00");
        fundService.deposit(a.userId(),"7",key());
        fundService.deposit(a.userId(),"3",key());
        at("15:00:00.000001");
        fundService.withdraw(a.userId(),"1",key());
        at(TARGET+"T16:00");
        assertTrue(build(TARGET));
        var points=get(history,login(a)).path("points");
        assertEquals("1000110.00",points.at("/0/cashAssets").asString());
        assertEquals("1000109.00",points.at("/1/cashAssets").asString());
    }
    @Test void lifecycle() throws Exception{
        var original=a;
        var cookie=login(a);
        var first=security;
        var second=openFundedAccount();
        var third=openFundedAccount();
        a=second;
        for(int i=0;i<3;i++){
            String code="68"+String.format("%04d",ThreadLocalRandom.current().nextInt(10000));
            jdbc.update("""
                insert into security(code,name,exchange,board,security_type,listing_status,current_st_status,st_status_date)
                values (?,'order_fixture','SSE','MAIN','STOCK','LISTED','NORMAL',?)
                """,code,DAY);
            security=jdbc.queryForObject("select id from security where exchange='SSE' and code=?",Long.class,code);
            stocks.add(security);
            submit(false,100,"10",key());
            bar("9","9",1,0);
            basis();
        }
        a=original;
        security=first;
        buyFill(200);
        basis();
        assertTrue(build(TARGET));
        at("2026-12-12T09:00");
        fundService.deposit(a.userId(),"20000",key());
        at(RELEASE+"T10:00");
        unlock.releaseDue(RELEASE);
        sell(100);
        position(200,100,100);
        market(RELEASE,"10","20");
        basis();
        assertTrue(build(RELEASE));
        market(sale,"12","13");
        matching.matchTradeDate(sale);
        position(100,100,0);
        at(sale.plusDays(1)+"T10:00");
        sell(100);
        market(sale.plusDays(1),"12","13");
        market(sale.plusDays(2),"12","13");
        matching.matchTradeDate(sale.plusDays(2));
        basis();
        position(0,0,0);
        fundService.withdraw(a.userId(),"1020585",key());
        at(sale.plusDays(3)+"T16:00");
        assertTrue(build(sale.plusDays(3)));
        accountService.closeAccount(a.userId());
        var result=get(history,cookie);
        assertEquals("0.0000",result.at("/points/6/totalAssets").asString());
        assertEquals("-585.00",result.at("/points/6/netCapital").asString());
        assertEquals("585.0000",result.at("/points/6/realizedPnl").asString());
        assertTrue(get(allocation,cookie).path("cashRatio").isNull());
        assertFalse(build(sale.plusDays(3)));
        a=second;
        security=stocks.iterator().next();
        market(RELEASE,"10","12");
        basis();
        assertTrue(build(RELEASE));
        var other=login(a);
        assertEquals("PARTIAL",get(allocation,other).path("valuationStatus").asString());
        assertEquals("PARTIAL",get(history,other).at("/points/2/valuationStatus").asString());
        a=third;
        assertTrue(build(RELEASE));
        assertEquals("1.000000000000",get(allocation,login(a)).path("cashRatio").asString());
        a=original;
        security=first;
        if(Boolean.getBoolean("snapshot.audit")){
            var process=new ProcessBuilder(System.getenv("TRADESIM_PYTHON_EXECUTABLE"),"scripts/phase4_audit.py",""+a.accountId())
                    .redirectErrorStream(true).start();
            try(var stream=process.inputReader()){stream.lines().forEach(System.out::println);}
            assertEquals(0,process.waitFor());
        }
    }
    @Test void estimateAndMissing()throws Exception{
        series();
        var cookie=login(a);
        var end=sale.plusDays(1);
        jdbc.update("update security_daily_bar set trade_status=0 where security_id=? and trade_date=?",security,sale);
        assertTrue(build(end));
        var historyResult=get(history,cookie);
        assertEquals("ESTIMATED",historyResult.at("/points/3/valuationStatus").asString());
        assertTrue(historyResult.at("/points/4/cumulativeEstimated").asBoolean());
        assertTrue(historyResult.at("/points/4/dailyEstimated").asBoolean());
        jdbc.update("update security_daily_bar set adjustment_flag=null where security_id=? and trade_date=?",security,sale);
        assertTrue(build(end));
        assertTrue(get(history,cookie).at("/points/4/dailyReturn").isNull());
        daily(end,"RUNNING");
        assertThrows(RuntimeException.class,()->build(end));
        assertTrue(get(allocation,cookie).path("cashRatio").isNull());
        daily(end,"SUCCESS");
        basis();
        assertTrue(build(end));
    }
    @Test void rejectionAndFault()throws Exception{
        String cookie=login(a);
        for(String q:List.of("","?startDate=bad&endDate=2026-01-01","?startDate=2024-01-01&endDate=2026-01-02",
            "?startDate=2026-01-02&endDate=2026-01-01"))
            expect(request("/portfolio/history"+q,cookie,null,null,null),400,1001);
        probe.http.set((sql,c)->{
            if(sql.contains("from trade_account"))try(var st=c.createStatement()){
                st.execute("signal sqlstate '45000' set message_text='fixture'");
            }
        });
        for(String url:List.of(history,allocation,summary))expect(request(url,cookie,null,null,null),500,1099);
    }
    @Test void staleTokenAndConflict()throws Exception{
        series();
        var end=sale.plusDays(1);
        var stale=ticket(end);
        leases.renew(stale);
        jdbc.update("update portfolio_snapshot_run set lease_expires_at=now()-interval 1 second where id=?",stale.id());
        var fresh=ticket(end);
        assertThrows(SnapshotLease.Lost.class,()->leases.renew(stale));
        change(RELEASE,14);
        assertThrows(SnapshotLease.Lost.class,()->publication.rebuild(stale,a.accountId()));
        var planned=new CountDownLatch(1);
        var go=new CountDownLatch(1);
        org.springframework.context.ApplicationListener<org.springframework.context.ApplicationEvent> listener=e->{
            if(e instanceof org.springframework.context.PayloadApplicationEvent<?> ev &&
                    ev.getPayload() instanceof SnapshotPublication.Step step && step.stage().equals("planned") && step.day().equals(end)){
                planned.countDown();
                try{assertTrue(go.await(10,SECONDS));}catch(Exception x){throw new AssertionError(x);}
            }
        };
        context.addApplicationListener(listener);
        try{
            var job=pool.submit(()->publication.rebuild(fresh,a.accountId()));
            assertTrue(planned.await(10,SECONDS));
            market(end.plusDays(1),"12","20");
            basis();
            assertTrue(build(end.plusDays(1)));
            go.countDown();
            assertInstanceOf(SnapshotPublication.Conflict.class,assertThrows(ExecutionException.class,()->job.get(10,SECONDS)).getCause());
            leases.finish(fresh,"COMPLETE",0);
        }finally{go.countDown();context.removeApplicationListener(listener);}
    }
    @Test void cursorBeyondThousand(){
        String prefix="p4"+key().substring(0,8);
        jdbc.update("update fund_flow set accounting_event_at=? where account_id=?",TARGET.atTime(10,0),a.accountId());
        try{
            jdbc.update("""
                insert into sys_user(username,password_hash)
                with recursive seq(n) as (select 1 union all select n+1 from seq where n<999)
                select concat(?,n),'disabled-test-user' from seq
                """,prefix);
            jdbc.update("""
                insert into trade_account(user_id,account_name)
                select id,'snapshot-fixture' from sys_user where username like ?
                """,prefix+"%");
            var good=openFundedAccount();
            at("16:00");
            runs.add(DAY);
            scheduler.scan(DAY);
            assertEquals(1,count("portfolio_snapshot_run where cursor_account_id>0 and skipped_count=1000 and status='READY'"));
            assertEquals(0,count("portfolio_snapshot_pointer"));
            scheduler.scan(DAY);
            assertEquals(1,count("portfolio_snapshot_pointer where account_id="+good.accountId()));
            assertEquals(1,count("portfolio_snapshot_run where cursor_account_id=0 and success_count=1"));
            jdbc.update("update fund_flow set accounting_event_at=? where account_id=?",DAY.atTime(10,0),a.accountId());
            scheduler.scan(DAY);
            assertEquals(1,count("portfolio_snapshot_pointer where account_id="+a.accountId()));
        }finally{
            jdbc.update("delete a from trade_account a join sys_user u on u.id=a.user_id where u.username like ? and a.account_name='snapshot-fixture'",prefix+"%");
            jdbc.update("delete from sys_user where username like ? and password_hash='disabled-test-user'",prefix+"%");
        }
    }
    @Test void allSecuritiesAndHistoricalEvidence()throws Exception{
        series();
        var cookie=login(a);
        var end=sale.plusDays(1);
        fundService.withdraw(a.userId(),"998195",key());
        assertEquals("1.000000000000",get(allocation,cookie).at("/items/0/ratio").asString());
        jdbc.update("update security set listing_status='DELISTED',delist_date=? where id=?",end.plusDays(1),security);
        assertFalse(build(end));
        jdbc.update("update security set delist_date=? where id=?",sale,security);
        assertTrue(build(end));
        assertEquals("UNAVAILABLE",get(history,cookie).at("/points/3/valuationStatus").asString());
        assertEquals(2,count("position_valuation_snapshot where valuation_reason='DELISTED'"));
    }
    @Test void ledgerAnomalyBlocksPublication(){
        series();
        var end=sale.plusDays(1);
        jdbc.update("update fund_flow set accounting_event_at=? where account_id=? and flow_type='ORDER_FREEZE'",end.atTime(19,0),a.accountId());
        assertThrows(IllegalStateException.class,()->build(end));
        assertEquals(1,count("portfolio_snapshot_pointer where version=1"));
    }
    @Test void waitAndRetry(){
        held(100);
        at(RELEASE+"T16:00");
        runs.add(RELEASE);
        scheduler.scan(RELEASE);
        assertEquals(1,count("portfolio_snapshot_run where status='WAITING_DATA'"));
        at(RELEASE.plusDays(2)+"T16:00");
        scheduler.scan(RELEASE);
        assertEquals(1,count("portfolio_snapshot_run where status='FAILED'"));
        market(RELEASE,"10","12");
        basis();
        scheduler.scan(RELEASE);
        assertEquals(1,count("portfolio_snapshot_run where status='COMPLETE' and failure_count=0"));
    }
}
