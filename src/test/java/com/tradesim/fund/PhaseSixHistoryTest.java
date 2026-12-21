package com.tradesim.fund;

import com.tradesim.portfolio.SnapshotPublication;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.context.*;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataAccessException;
import org.springframework.test.util.ReflectionTestUtils;
import static org.junit.jupiter.api.Assertions.*;

@Import(OrderFixture.Config.class)
class PhaseSixHistoryTest extends SnapshotFixture {
    private void measure(String phase, LocalDate date,boolean expected){
        long before=System.nanoTime();
        assertEquals(expected,build(date));
        System.out.printf("HISTORY %s %s %.2fms rows=%d links=%d%n",phase,date,
                (System.nanoTime()-before)/1e6,count("account_asset_snapshot"),count("portfolio_snapshot_batch_item"));
    }

    @Test void longCurve(){
        var days=new ArrayList<>(List.of(DAY,TARGET,RELEASE));
        days.addAll(extra);
        for(var date=RELEASE.plusDays(5);days.size()<253;date=date.plusDays(1)){
            boolean open=date.getDayOfWeek().getValue()<=5;
            jdbc.update("insert into market_trade_calendar(market_code,calendar_date,is_trading_day) values('CN_A',?,?)",date,open);
            extra.add(date);
            if(open)days.add(date);
        }
        jdbc.update("update market_sync_log set target_end_date=? where id=?",days.get(252),logIds.get(0));
        buyFill(200);
        at("2026-12-12T10:00");
        fundService.deposit(a.userId(),"20000",key());
        at("2026-12-13T10:00");
        fundService.withdraw(a.userId(),"400000",key());
        for(int i=2;i<=250;i++){
            var day=days.get(i);
            at(day+"T10:00");
            unlock.releaseDue(day);
            if(i%20==3 || i%20==6)sell(100);
            if(i%20==9)submit(false,200,"10",key());
            if(i==249)submit(false,100,"10",key());
            String close=i%20==10 || i==250 ? "9":"11";
            market(day,close,"30");
            basis();
            at(day+"T15:05");
            matching.matchTradeDate(day);
            if(i==29 || i==89 || i==249 || i==250)measure("extend"+(i+1),day,true);
        }
        var end=days.get(250);
        assertTrue(count("trade_execution")>=35);
        assertEquals(251,count("account_asset_snapshot"));
        measure("repeat",end,false);
        if(Boolean.getBoolean("snapshot.window.benchmark")){
        var mapper=context.getBean(com.tradesim.portfolio.PortfolioMapper.class);
        for(int round=1;round<=3;round++){
            var old=new ArrayList<List<com.tradesim.portfolio.PortfolioMapper.Session>>();
            long start=System.nanoTime();
            for(int i=0;i<251;i++)old.add(mapper.calendar(days.get(i)));
            long split=System.nanoTime();
            int queries=0;
            for(var from=DAY;!from.isAfter(end);from=from.plusDays(90)){
                var until=from.plusDays(89).isAfter(end)?end:from.plusDays(89);
                var window=mapper.calendarWindow(until,209);
                queries++;
                for(int j=0;j<251;j++){
                    var date=days.get(j);
                    if(!date.isBefore(from)&&!date.isAfter(until))
                        assertEquals(old.get(j),window.stream().filter(x->!x.day().isAfter(date)).limit(120).toList());
                }
            }
            System.out.printf("WINDOW %d 251 %d %.3f %.3f%n",round,queries,(split-start)/1e6,(System.nanoTime()-split)/1e6);
        }
        }
        change(days.get(25),13);
        measure("revision",end,true);
        jdbc.update("update security_daily_bar set trade_status=0 where security_id=? and trade_date=?",security,days.get(26));
        jdbc.update("update security_daily_bar set adjustment_flag=null where security_id=? and trade_date=?",security,days.get(27));
        measure("missing",end,true);
        assertTrue(count("account_asset_snapshot where valuation_status='ESTIMATED'")>0);
        assertTrue(count("account_asset_snapshot where valuation_status='UNAVAILABLE'")>0);
        jdbc.update("update security_daily_bar set trade_status=1,adjustment_flag='3' where security_id=?",security);
        measure("repair",end,true);
        measure("stable",end,false);
    }

    @Test void priceChangesAfterVerification() throws Exception {
        series();
        var end=sale.plusDays(1);
        change(RELEASE,13);
        var once=new AtomicBoolean();
        ApplicationListener<ApplicationEvent> listener=event->{
            if(event instanceof PayloadApplicationEvent<?> payload &&
                    payload.getPayload() instanceof SnapshotPublication.Step step &&
                    step.stage().equals("pointer") && once.compareAndSet(false,true)){
                try{
                    pool.submit(()->change(RELEASE,14)).get(10,TimeUnit.SECONDS);
                }catch(Exception e){throw new AssertionError(e);}
            }
        };
        context.addApplicationListener(listener);
        try{assertTrue(build(end));}
        finally{context.removeApplicationListener(listener);}
        assertTrue(once.get());
        String active="position_valuation_snapshot v join portfolio_snapshot_batch_item i on i.snapshot_id=v.snapshot_id "+
                "join portfolio_snapshot_pointer p on i.batch_id=p.active_batch_id where i.valuation_date='"+RELEASE+"' and v.valuation_price=";
        assertEquals(1,count(active+"13"));
        assertTrue(build(end));
        assertEquals(1,count(active+"14"));
        assertEquals(1,count("position_valuation_snapshot where valuation_price=13"));
        assertFalse(build(end));
    }

    @Test void mixedBacklog(){
        String prefix="q6"+key().substring(0,8);
        held(100);
        var fault=openFundedAccount();
        var once=new AtomicBoolean();
        ApplicationListener<ApplicationEvent> listener=e->{
            if(e instanceof PayloadApplicationEvent<?> payload &&
                    payload.getPayload() instanceof SnapshotPublication.Step s &&
                    s.account()==fault.accountId() && s.stage().equals("summary") && once.compareAndSet(false,true))
                throw new IllegalStateException("rollback one candidate");
        };
        context.addApplicationListener(listener);
        try{
            jdbc.update("""
                insert into sys_user(username,password_hash)
                with recursive seq(n) as (select 1 union all select n+1 from seq where n<999)
                select concat(?,n),'disabled-test-user' from seq
                """,prefix);
            jdbc.update("insert into trade_account(user_id,account_name) select id,'phase6-queue' from sys_user where username like ?",prefix+"%");
            var good=openFundedAccount();
            at(RELEASE+"T16:00");
            runs.add(RELEASE);
            scheduler.scan(RELEASE);
            assertTrue(once.get());
            assertEquals(1,count("portfolio_snapshot_run where cursor_account_id>0 and waiting_market_count=1 and failure_count=1"));
            scheduler.scan(RELEASE);
            assertEquals(1,count("portfolio_snapshot_pointer where account_id="+good.accountId()));
            assertEquals(1,count("portfolio_snapshot_run where candidate_account_count=1002 and skipped_count=999 and status='FAILED'"));
            market(RELEASE,"10","12");
            basis();
            scheduler.scan(RELEASE);
            scheduler.scan(RELEASE);
            assertEquals(3,count("portfolio_snapshot_pointer"));
            assertEquals(1,count("portfolio_snapshot_run where status='COMPLETE' and failure_count=0"));
        }finally{
            context.removeApplicationListener(listener);
            jdbc.update("delete a from trade_account a join sys_user u on u.id=a.user_id where u.username like ? and a.account_name='phase6-queue'",prefix+"%");
            jdbc.update("delete from sys_user where username like ? and password_hash='disabled-test-user'",prefix+"%");
        }
    }

    @Test void publishedRevisionIsFoundByNextDiscoveryAndCanBeRetried() throws Exception {
        series();
        var end=sale.plusDays(1);
        var cookie=login(a);
        var original=get(history,cookie);
        var originalAssets=new BigDecimal(original.at("/points/4/totalAssets").asString());
        var account=a.accountId();
        int flows=count("fund_flow where account_id="+account);
        int fills=count("trade_execution where account_id="+account);
        change(end,13);
        scheduler.discover();
        assertEquals(original,get(history,cookie));

        var failed=new AtomicBoolean();
        ApplicationListener<ApplicationEvent> listener=event->{
            if(event instanceof PayloadApplicationEvent<?> payload &&
                    payload.getPayload() instanceof SnapshotPublication.Step step &&
                    step.account()==account && step.stage().equals("detail") && failed.compareAndSet(false,true))
                throw new IllegalStateException("rollback revised detail");
        };
        context.addApplicationListener(listener);
        try {
            scheduler.scan(end);
            assertTrue(failed.get());
            assertEquals(original,get(history,cookie));
        } finally {
            context.removeApplicationListener(listener);
        }

        var wasEnabled=ReflectionTestUtils.getField(scheduler,"enabled");
        ReflectionTestUtils.setField(scheduler,"enabled",true);
        try {
            scheduler.ready();
            var revised=get(history,cookie);
            var point=revised.at("/points/4");
            assertEquals(2,point.path("revision").asInt());
            var revisedAssets=originalAssets.add(new BigDecimal("200.0000"));
            assertEquals(revisedAssets,new BigDecimal(point.path("totalAssets").asString()));
            assertEquals("2600.0000",point.path("totalMarketValue").asString());
            var priorAssets=new BigDecimal(revised.at("/points/3/totalAssets").asString());
            var daily=revisedAssets.subtract(priorAssets).divide(priorAssets,12,RoundingMode.HALF_UP);
            var previous=new BigDecimal(revised.at("/points/3/cumulativeReturn").asString());
            var cumulative=BigDecimal.ONE.add(previous).multiply(BigDecimal.ONE.add(daily))
                    .subtract(BigDecimal.ONE).setScale(12,RoundingMode.HALF_UP);
            assertEquals(daily.toPlainString(),point.path("dailyReturn").asString());
            assertEquals(cumulative.toPlainString(),point.path("cumulativeReturn").asString());
            scheduler.discover();
            assertEquals(revised,get(history,cookie));
            assertEquals(1,count("portfolio_snapshot_pointer where version=2 and account_id="+account));
            assertEquals(flows,count("fund_flow where account_id="+account));
            assertEquals(fills,count("trade_execution where account_id="+account));
        } finally {
            ReflectionTestUtils.setField(scheduler,"enabled",wasEnabled);
        }
    }

    @ParameterizedTest
    @ValueSource(strings={"planned","committed"})
    void revisionDuringRebuildCannotPublishMixedInput(String stage) throws Exception {
        series();
        var end=sale.plusDays(1);
        var cookie=login(a);
        var original=get(history,cookie);
        change(end,13);
        var changed=new AtomicBoolean();
        ApplicationListener<ApplicationEvent> listener=event->{
            if(event instanceof PayloadApplicationEvent<?> payload &&
                    payload.getPayload() instanceof SnapshotPublication.Step step &&
                    step.account()==a.accountId() && step.day().equals(end) &&
                    step.stage().equals(stage) && changed.compareAndSet(false,true))
                change(end,14);
        };
        context.addApplicationListener(listener);
        try {
            assertThrows(SnapshotPublication.Conflict.class,()->build(end));
            assertTrue(changed.get());
            assertEquals(original,get(history,cookie));
        } finally {
            context.removeApplicationListener(listener);
        }
        assertTrue(build(end));
        assertEquals("2800.0000",get(history,cookie).at("/points/4/totalMarketValue").asString());
        assertFalse(build(end));
        assertEquals(1,count("portfolio_snapshot_pointer where version=2 and account_id="+a.accountId()));
    }

    @Test void returnReasonsAllowOnlyApprovedCombinationsAndPreserveHistory() throws Exception {
        series();
        var end=sale.plusDays(1);
        var cookie=login(a);
        var original=get(history,cookie);
        long snapshot=jdbc.queryForObject("""
            select i.snapshot_id from portfolio_snapshot_pointer p
            join portfolio_snapshot_batch_item i on i.batch_id=p.active_batch_id and i.account_id=p.account_id
            where p.account_id=? and i.valuation_date=?
            """,Long.class,a.accountId(),end);
        long basis=jdbc.queryForObject("select id from account_asset_snapshot where account_id=? and valuation_date<? order by valuation_date desc limit 1",
                Long.class,a.accountId(),end);
        var saved=jdbc.queryForMap("select daily_return,cumulative_return,daily_estimated,cumulative_estimated,basis_snapshot_id from account_asset_snapshot where id=?",snapshot);
        var overflow=assertThrows(DataAccessException.class,()->jdbc.update(
                "update account_asset_snapshot set daily_return=? where id=?",
                new BigDecimal("1000000000000.000000000000"),snapshot));
        assertEquals(1264,assertInstanceOf(SQLException.class,overflow.getMostSpecificCause()).getErrorCode());
        jdbc.update("""
            update account_asset_snapshot set daily_return=null,cumulative_return=null,
              daily_return_reason='RETURN_OUT_OF_RANGE',cumulative_return_reason='RETURN_OUT_OF_RANGE',
              daily_estimated=0,cumulative_estimated=0,basis_snapshot_id=? where id=?
            """,basis,snapshot);
        var bothUnavailable=get(history,cookie).at("/points/4");
        assertEquals("RETURN_OUT_OF_RANGE",bothUnavailable.path("dailyReturnReason").asString());
        assertEquals("RETURN_OUT_OF_RANGE",bothUnavailable.path("cumulativeReturnReason").asString());
        jdbc.update("""
            update account_asset_snapshot set daily_return=?,daily_return_reason=null,
              cumulative_return=null,cumulative_return_reason='RETURN_OUT_OF_RANGE',
              daily_estimated=1,cumulative_estimated=0,basis_snapshot_id=? where id=?
            """,new BigDecimal("0.012345678901"),basis,snapshot);
        assertEquals(1,count("account_asset_snapshot where id="+snapshot+" and daily_return_reason is null and cumulative_return_reason='RETURN_OUT_OF_RANGE' and daily_estimated=1 and cumulative_estimated=0"));
        var conflict=assertThrows(DataAccessException.class,()->jdbc.update(
                "update account_asset_snapshot set daily_return=?,daily_return_reason='RETURN_OUT_OF_RANGE' where id=?",
                new BigDecimal("0.1"),snapshot));
        assertEquals(3819,assertInstanceOf(SQLException.class,conflict.getMostSpecificCause()).getErrorCode());
        var missingDailyReason=assertThrows(DataAccessException.class,()->jdbc.update("""
            update account_asset_snapshot set daily_return=null,daily_return_reason=null,cumulative_return=null,
              cumulative_return_reason='RETURN_OUT_OF_RANGE',daily_estimated=0,cumulative_estimated=0 where id=?
            """,snapshot));
        assertEquals(3819,assertInstanceOf(SQLException.class,missingDailyReason.getMostSpecificCause()).getErrorCode());
        var estimatedNoReason=assertThrows(DataAccessException.class,()->jdbc.update("""
            update account_asset_snapshot set daily_return=null,daily_return_reason=null,cumulative_return=null,
              cumulative_return_reason=null,daily_estimated=1,cumulative_estimated=0 where id=?
            """,snapshot));
        assertEquals(3819,assertInstanceOf(SQLException.class,estimatedNoReason.getMostSpecificCause()).getErrorCode());
        var cumulativeOnly=get(history,cookie).at("/points/4");
        assertEquals("0.012345678901",cumulativeOnly.path("dailyReturn").asString());
        assertEquals("RETURN_OUT_OF_RANGE",cumulativeOnly.path("cumulativeReturnReason").asString());
        jdbc.update("""
            update account_asset_snapshot set daily_return=?,cumulative_return=?,daily_return_reason=null,
              cumulative_return_reason=null,daily_estimated=?,cumulative_estimated=?,basis_snapshot_id=? where id=?
            """,saved.get("daily_return"),saved.get("cumulative_return"),saved.get("daily_estimated"),
                saved.get("cumulative_estimated"),saved.get("basis_snapshot_id"),snapshot);
        assertEquals(original,get(history,cookie));
    }

    @Test void ledgerReplayPublishesOverflowRepairsChainAndKeepsAssets() throws Exception {
        at("10:01");
        fundService.withdraw(a.userId(),"1000000",key());
        at("10:02");
        fundService.deposit(a.userId(),"3000",key());
        buyFill(200);
        market(RELEASE,"10","12");
        basis();
        // Place real fixture postings at controlled microsecond boundaries after exercising
        // the normal fund and settlement services. No production endpoint can do this.
        jdbc.update("""
            update fund_flow set accounting_event_at=if(flow_type='WITHDRAW',?,?)
            where account_id=? and flow_type<>'INIT'
            """,DAY.atTime(15,0).plusNanos(1000),TARGET.atTime(15,0),a.accountId());
        jdbc.update("update trade_execution set accounting_event_at=? where account_id=?",TARGET.atTime(15,0),a.accountId());
        jdbc.update("update security_daily_bar set close_price=50000000,high_price=50000000 where security_id=? and trade_date=?",
                security,TARGET);
        var cookie=login(a);
        assertTrue(build(RELEASE));
        assertFalse(build(RELEASE));
        var points=get(history,cookie).path("points");
        var overflow=points.get(1);
        assertEquals("RETURN_OUT_OF_RANGE",overflow.path("dailyReturnReason").asString());
        assertEquals("RETURN_OUT_OF_RANGE",overflow.path("cumulativeReturnReason").asString());
        assertTrue(overflow.path("cumulativeReturn").isNull());
        assertEquals("10000000000.0000",overflow.path("totalMarketValue").asString());
        assertEquals(TARGET.toString(),points.get(2).path("returnStartDate").asString());
        assertEquals(points.get(2).path("dailyReturn"),points.get(2).path("cumulativeReturn"));
        if(Boolean.getBoolean("phase62.browser"))verifyOverflowInChrome();
        var reconcile=java.nio.file.Files.readString(java.nio.file.Path.of("sql/v0.10.0-phase62-return-reconcile.sql"))
                .replaceAll("(?m)^--.*$","");
        for(var sql:reconcile.split(";"))if(!sql.isBlank())assertTrue(jdbc.queryForList(sql).isEmpty());

        // CHECK allows structural states. This separately proves the arithmetic audit catches a plausible wrong reason.
        long overflowId=jdbc.queryForObject("select id from account_asset_snapshot where account_id=? and valuation_date=?",
                Long.class,a.accountId(),TARGET);
        assertThrows(IllegalStateException.class,()->transactions.execute(status->{
            jdbc.update("update account_asset_snapshot set daily_return=0,daily_return_reason=null where id=?",overflowId);
            var arithmetic=reconcile.split(";")[1];
            assertEquals(overflowId,((Number)jdbc.queryForList(arithmetic).get(0).get("id")).longValue());
            throw new IllegalStateException("rollback injected discrepancy");
        }));
        for(var sql:reconcile.split(";"))if(!sql.isBlank())assertTrue(jdbc.queryForList(sql).isEmpty());

        change(TARGET,9);
        assertTrue(build(RELEASE));
        var repaired=get(history,cookie).path("points");
        assertTrue(repaired.get(1).path("dailyReturnReason").isNull());
        assertFalse(repaired.get(1).path("dailyReturn").isNull());
        assertTrue(repaired.get(2).path("cumulativeReturnReason").isNull());
        assertFalse(build(RELEASE));

        jdbc.update("update security_daily_bar set close_price=100,high_price=100 where security_id=? and trade_date=?",
                security,TARGET);
        jdbc.update("update security_daily_bar set close_price=100000,high_price=100000 where security_id=? and trade_date=?",
                security,RELEASE);
        market(sale,"10","12");
        basis();
        assertTrue(build(sale));
        var chained=get(history,cookie).path("points");
        var cumulativeOnly=chained.get(2);
        assertFalse(cumulativeOnly.path("dailyReturn").isNull());
        assertTrue(cumulativeOnly.path("dailyReturnReason").isNull());
        assertEquals("RETURN_OUT_OF_RANGE",cumulativeOnly.path("cumulativeReturnReason").asString());
        assertEquals(RELEASE.toString(),chained.get(3).path("returnStartDate").asString());
        assertEquals(chained.get(3).path("dailyReturn"),chained.get(3).path("cumulativeReturn"));
        for(var sql:reconcile.split(";"))if(!sql.isBlank())assertTrue(jdbc.queryForList(sql).isEmpty());
        assertFalse(build(sale));
    }

    private void verifyOverflowInChrome() throws Exception {
        var evidence=java.nio.file.Path.of(System.getenv("P5_DIR"),"phase62-overflow-chrome.log");
        var child=new ProcessBuilder("node","scripts/portfolio-phase62-browser.mjs",Integer.toString(port))
                .redirectErrorStream(true).redirectOutput(evidence.toFile()).start();
        try {
            try(var out=child.outputWriter(java.nio.charset.StandardCharsets.UTF_8)){
                out.write(JSON.writeValueAsString(Map.of("user",a.user().username(),"password",PASSWORD)));
            }
            assertTrue(child.waitFor(90,TimeUnit.SECONDS),"Chrome check exceeded 90 seconds");
            assertEquals(0,child.exitValue(),()->evidence.toString());
        } finally {
            if(child.isAlive())child.destroyForcibly().waitFor(10,TimeUnit.SECONDS);
        }
    }
}
