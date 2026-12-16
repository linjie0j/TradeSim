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
class Phase4Test extends OrderFixture {
    @Autowired com.tradesim.position.service.T1ReleaseWorker unlock;
    @Autowired com.tradesim.position.service.T1ReleaseService scan;

    final List<LocalDate> added=new ArrayList<>();
    void day(LocalDate date,int open) {
        jdbc.update("INSERT INTO market_trade_calendar(market_code,calendar_date,is_trading_day) VALUES('CN_A',?,?)",date,open);
        added.add(date);
    }
    @AfterEach void cleanupDays() {
        for(var d:added) jdbc.update("DELETE FROM market_trade_calendar WHERE market_code='CN_A' AND calendar_date=?",d);
    }
    void sync(String status,LocalDate start,LocalDate end) {
        jdbc.update("UPDATE market_sync_log SET task_type='TRADE_CALENDAR',target_start_date=?,target_end_date=? WHERE id=?",start,end,log(status));
    }
    void trusted(){ sync("SUCCESS",DAY,RELEASE.plusDays(20)); }
    long fill(){
        long order=create();
        bar("9","9",1,0);
        success();
        match(order);
        at(RELEASE+"T08:00");
        return jdbc.queryForObject("SELECT id FROM position_t1_release",Long.class);
    }
    boolean run(long id){return unlock.release(id,time.now().toLocalDate());}

    @ParameterizedTest @ValueSource(strings={"FAILED","RUNNING","PARTIAL"})
    void overlap(String status){
        long id=fill();
        trusted();
        sync(status,RELEASE,RELEASE.plusDays(3));
        assertFalse(run(id));
        trusted();
        assertTrue(run(id));
    }
    @Test void ordering(){
        long id=fill();
        trusted();
        List<String> locks=new ArrayList<>();
        probe.hook.set((sql,c)->{if(sql.contains("for update"))locks.add(sql.split(" from ")[1].split(" ")[0]);});
        assertTrue(run(id));
        assertEquals(List.of("trade_account","trade_position","position_t1_release"),locks);
    }
    @Test void orderingByStartedAt(){
        long id=fill();
        trusted();
        sync("FAILED",TARGET,RELEASE);
        jdbc.update("UPDATE market_sync_log SET started_at='2026-12-10 12:00:00' WHERE id=?",logIds.get(logIds.size()-1));
        assertTrue(run(id));
    }

    @Test void gap(){
        jdbc.update("DELETE FROM market_trade_calendar WHERE market_code='CN_A' AND calendar_date='2026-12-10'");
        assertError(MISSING_CALENDAR,this::create);
    }
    JsonNode get(String path,String cookie,int status,int code)throws Exception {
        return expect(request(path,cookie,null,null,null),status,code);
    }
    @Test void strings() throws Exception {
        fill();
        var row=get("/positions/"+security,login(a),200,0);
        assertTrue(row.path("totalQuantity").isString(),row.toString());
        assertEquals("905.0000",row.path("costAmount").asString());
        assertEquals("9.0500",row.path("averageCost").asString());
    }
    @Test void selectors()throws Exception {
        get("/trades?userId=1",login(a),400,1001);
    }
    @Test void fair(){
        fundService.deposit(a.userId(),"20000",key());
        for(int i=0;i<1000;i++) create();
        fill();
        matching.matchTradeDate(TARGET);
        trusted();
        long healthy=jdbc.queryForObject("SELECT MAX(id) FROM position_t1_release",Long.class);
        var pages=new AtomicInteger();
        var attempts=new AtomicInteger();
        var repaired=new AtomicBoolean();
        probe.hook.set((sql,c)->{
            if(sql.startsWith("select * from position_t1_release where status=")){
                assertTrue(sql.endsWith("limit 100"));
                pages.incrementAndGet();
            }
            if(sql.startsWith("update position_t1_release")){
                attempts.incrementAndGet();
                if(!repaired.get()) try(var st=c.createStatement()){
                    // The healthy row alone is allowed through while the fault is active.
                    try(var r=st.executeQuery("SELECT status FROM position_t1_release WHERE id="+healthy)){
                        assertTrue(r.next());
                        if("RELEASED".equals(r.getString(1))) return;
                    }
                    st.execute("SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='retry'");
                }
            }
        });
        scan.releaseDue(RELEASE);
        assertEquals(10,pages.get());
        assertEquals(1000,attempts.get());
        System.out.println("T1 capacity="+attempts.get()+" pending="+count("position_t1_release WHERE status='PENDING'"));
        assertEquals(1001,count("position_t1_release WHERE status='PENDING'"));
        scan.releaseDue(RELEASE);
        assertEquals(1,count("position_t1_release WHERE status='RELEASED' AND id=(SELECT MAX(id) FROM position_t1_release)"));
        assertEquals(1,count("trade_position WHERE available_quantity=100 AND t1_locked_quantity=100000"));
        assertEquals(11,pages.get());
        assertEquals(1000,count("position_t1_release WHERE id<"+healthy+" AND status='PENDING'"));
        repaired.set(true);
        scan.releaseDue(RELEASE);
        assertEquals(1001,count("position_t1_release WHERE status='RELEASED'"));
        assertEquals(1,count("trade_position WHERE available_quantity=100100 AND t1_locked_quantity=0"));
        clean();
    }
    @ParameterizedTest @ValueSource(ints={0,1,6})
    void holidays(int extra) {
        LocalDate due=RELEASE.plusDays(extra);
        if(extra>0) {
            jdbc.update("UPDATE market_trade_calendar SET is_trading_day=0 WHERE calendar_date=?",RELEASE);
            for(int i=1;i<=extra;i++) day(RELEASE.plusDays(i),i==extra?1:0);
        }
        long id=fill();
        var funds=snapshot(a.accountId());
        var fills=jdbc.queryForList("SELECT * FROM trade_execution");
        trusted();
        at(due.minusDays(1)+"T23:59");
        assertFalse(unlock.release(id,due));
        assertEquals(1,count("trade_position WHERE available_quantity=0 AND t1_locked_quantity=100"));
        at(due+"T00:00");
        assertTrue(run(id));
        at(due+"T08:00");
        for(int i=0;i<10;i++) assertFalse(run(id));
        scan.releaseDue(due);
        assertEquals(1,count("trade_position WHERE available_quantity=100 AND total_quantity=100 AND frozen_quantity=0 AND t1_locked_quantity=0 AND cost_amount=905"));
        assertEquals(1,count("position_t1_release WHERE status='RELEASED' AND released_at='"+due+" 00:00:00'"));
        assertEquals(funds,snapshot(a.accountId()));
        assertEquals(fills,jdbc.queryForList("SELECT * FROM trade_execution"));
    }

    @Test void missing(){
        long id=fill();
        assertFalse(run(id));
        sync("SUCCESS",RELEASE,RELEASE);
        assertFalse(run(id));
        trusted();
        for(int i=1;i<=3;i++){
            var d=TARGET.plusDays(i);
            jdbc.update("DELETE FROM market_trade_calendar WHERE market_code='CN_A' AND calendar_date=?",d);
            assertFalse(run(id));
            day(d,i==3?1:0);
        }
        jdbc.update("UPDATE market_trade_calendar SET is_trading_day=0 WHERE calendar_date=?",RELEASE);
        assertFalse(run(id));
        day(RELEASE.plusDays(1),1);
        jdbc.update("UPDATE position_t1_release SET release_date=? WHERE id=?",RELEASE.plusDays(1),id);
        at("2026-12-15T09:00");
        jdbc.update("DELETE FROM market_trade_calendar WHERE market_code='CN_A' AND calendar_date=?",RELEASE);
        assertFalse(run(id));
        day(RELEASE,1);
        assertFalse(run(id));
        assertEquals(1,count("position_t1_release WHERE release_date='2026-12-15' AND status='PENDING'"));
        assertEquals(1,count("trade_position WHERE t1_locked_quantity=100"));
        jdbc.update("UPDATE market_trade_calendar SET is_trading_day=0 WHERE calendar_date=?",RELEASE);
        sync("FAILED",DAY,TARGET);
        assertTrue(run(id));
    }

    @Test void matchingGap(){
        long id=create();
        bar("9","9",1,0);
        success();
        jdbc.update("DELETE FROM market_trade_calendar WHERE market_code='CN_A' AND calendar_date='2026-12-12'");
        assertError(MISSING_CALENDAR,()->match(id));
        assertEquals(0,count("trade_execution"));
        day(TARGET.plusDays(1),0);
        match(id);
        assertEquals(1,count("trade_execution"));
    }

    @ParameterizedTest @ValueSource(strings={"same","different","buy","close"})
    void competition(String kind)throws Exception{
        long other=create();
        long id=fill();
        trusted();
        Runnable contender=switch(kind){
            case "same" -> ()->assertFalse(run(id));
            case "different" -> {
                match(other);
                long second=jdbc.queryForObject("SELECT MAX(id) FROM position_t1_release",Long.class);
                yield ()->assertTrue(run(second));
            }
            case "buy" -> ()->match(other);
            default -> ()->assertError(ACCOUNT_HAS_POSITION,()->accountService.closeAccount(a.userId()));
        };
        race(()->assertTrue(run(id)),contender);
        assertEquals(kind.equals("different")?2:1,count("position_t1_release WHERE status='RELEASED'"));
        clean();
    }

    @Test void independent()throws Exception{
        var b=openFundedAccount();
        long other=Long.parseLong(orders.submit(b.userId(),b.accountId(),key(),buy("9")).order().orderId());
        long id=fill();
        worker.match(mapper.find(b.accountId(),other));
        trusted();
        long second=jdbc.queryForObject("SELECT MAX(id) FROM position_t1_release",Long.class);
        var barrier=new CyclicBarrier(2);
        List<Future<Boolean>> jobs=new ArrayList<>();
        for(long item:List.of(id,second)) jobs.add(pool.submit(()->{
            probe.hook.set((sql,c)->{if(sql.startsWith("update trade_position")) barrier.await(4,SECONDS);});
            try{return run(item);}finally{probe.hook.remove();}
        }));
        for(var job:jobs) assertTrue(job.get(8,SECONDS));
        assertEquals(2,count("trade_position WHERE available_quantity=100"));
        clean();
    }

    @ParameterizedTest @ValueSource(strings={"update trade_position","update position_t1_release"})
    void rollback(String stage)throws Exception{
        long id=fill();
        trusted();
        AtomicBoolean injected=new AtomicBoolean();
        try(var conn=jdbc.getDataSource().getConnection();var read=conn.createStatement()){
            assertTrue(conn.getAutoCommit());
            probe.hook.set((sql,c)->{
                if(sql.startsWith(stage)){
                    rc(c);
                    try(var st=c.createStatement()){
                        try(var r=st.executeQuery("SELECT available_quantity,t1_locked_quantity,status FROM trade_position CROSS JOIN position_t1_release")){
                            assertTrue(r.next());
                            assertEquals(100,r.getInt(1));
                            assertEquals(0,r.getInt(2));
                            assertEquals(stage.endsWith("release")?"RELEASED":"PENDING",r.getString(3));
                        }
                        injected.set(true);
                        st.execute("SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='T1 rollback'");
                    }
                }
            });
            assertThrows(org.springframework.dao.DataAccessException.class,()->run(id));
            probe.hook.remove();
            assertTrue(injected.get());
            try(var r=read.executeQuery("SELECT COUNT(*) FROM trade_position CROSS JOIN position_t1_release WHERE status='PENDING' AND released_at IS NULL AND total_quantity=100 AND cost_amount=905 AND available_quantity=0 AND t1_locked_quantity=100")){
                assertTrue(r.next());
                assertEquals(1,r.getInt(1));
            }
        }
        assertTrue(run(id));
        clean();
    }

    @Test void invalid(){
        long id=fill();
        trusted();
        jdbc.update("UPDATE trade_account SET status='CLOSED',close_time=NOW() WHERE id=?",a.accountId());
        assertFalse(run(id));
        jdbc.update("UPDATE trade_account SET status='ACTIVE',close_time=NULL WHERE id=?",a.accountId());
        for(int n:List.of(90,110)){
            jdbc.update("UPDATE trade_position SET t1_locked_quantity=?,total_quantity=? WHERE security_id=?",n,n,security);
            assertThrows(IllegalStateException.class,()->run(id));
        }
        jdbc.update("UPDATE position_t1_release SET quantity=110 WHERE id=?",id);
        assertThrows(IllegalStateException.class,()->run(id));
        assertEquals(1,count("position_t1_release WHERE status='PENDING' AND released_at IS NULL"));
        assertEquals(1,count("trade_position WHERE available_quantity=0"));
    }

    static class Restart {
        @Bean @Primary OrderTime later(){
            return new OrderTime(Clock.fixed(Instant.parse("2026-12-18T00:00:00Z"),OrderRules.ZONE));
        }
    }
    @Test void restart(){
        long broken=create();
        long id=fill();
        trusted();
        match(broken);
        jdbc.update("UPDATE position_t1_release SET release_date=? WHERE security_id=? AND id<>?",RELEASE.plusDays(1),security,id);
        for(boolean enabled:List.of(false,true,true)){
            var app=new org.springframework.boot.SpringApplication(com.tradesim.TradesimApplication.class,Restart.class);
            app.addInitializers(new com.tradesim.testing.TestDatabaseGuard());
            try(var fresh=app.run("--spring.profiles.active=test","--tradesim.positions.t1-release-enabled="+enabled,
                    "--tradesim.market-data.scheduler.enabled=false","--server.address=127.0.0.1","--server.port=0",
                    "--tradesim.csrf.trusted-origins="+ORIGIN,"--tradesim.jwt.cookie-secure=false")){
                assertEquals(1,count("position_t1_release WHERE id<>"+id+" AND status='PENDING'"));
                assertEquals(enabled?1:0,count("position_t1_release WHERE id="+id+" AND status='RELEASED'"));
                assertEquals(1,count("trade_position WHERE available_quantity="+(enabled?100:0)));
            }
        }
    }

    List<Integer> audit(){
        try {
            return Arrays.stream(Files.readString(Path.of("sql/v0.9.0-position-reconcile.sql")).split(";"))
                    .filter(s->!s.isBlank()).map(s->jdbc.queryForList(s).size()).toList();
        }catch(Exception e){throw new AssertionError(e);}
    }
    void clean(){
        var hits=audit();
        System.out.printf("T1 accounts=%d positions=%d fills=%d pending=%d released=%d hits=%s%n",
            count("trade_account"),count("trade_position"),count("trade_execution"),
            count("position_t1_release WHERE status='PENDING'"),count("position_t1_release WHERE status='RELEASED'"),hits);
        assertEquals(List.of(0,0,0,0,0),hits);
    }
    @Test void corruption(){
        long other=create();
        long id=fill();
        trusted();
        assertTrue(run(id));
        match(other);
        clean();
        transactions.executeWithoutResult(tx->{
            tx.setRollbackOnly();
            jdbc.update("UPDATE trade_position SET available_quantity=101,total_quantity=201,cost_amount=1 WHERE security_id=?",security);
            jdbc.update("UPDATE position_t1_release SET quantity=90 WHERE status='PENDING' AND security_id=?",security);
            assertEquals(List.of(0,1,1,1,1),audit());
            jdbc.update("DELETE FROM position_t1_release WHERE security_id=?",security);
            jdbc.update("DELETE FROM trade_position WHERE security_id=?",security);
            assertEquals(List.of(0,0,1,1,2),audit());
        });
        for(String sql:List.of("UPDATE trade_position SET total_quantity=0 WHERE security_id="+security,
                "UPDATE position_t1_release SET released_at=NULL WHERE id="+id,
                "UPDATE position_t1_release SET execution_id=-1 WHERE id="+id,
                "INSERT INTO position_t1_release(execution_id,account_id,security_id,quantity,release_date) SELECT execution_id,account_id,security_id,quantity,release_date FROM position_t1_release WHERE id="+id)){
            var e=assertThrows(org.springframework.dao.DataAccessException.class,()->jdbc.update(sql));
            assertTrue(Set.of(3819,1452,1062).contains(((SQLException)e.getMostSpecificCause()).getErrorCode()));
        }
        clean();
    }
    @Test void http()throws Exception{
        String one=login(a);
        var b=openFundedAccount();
        String two=login(b);
        String none=login(new Fixture(createUser(),0));
        for(String path:List.of("/positions","/trades")){
            get(path,null,401,1006);
            get(path,none,404,2002);
            for(String bad:List.of("page=0","page=2147483648","pageSize=101","pageSize=0","page=-1","page=1&page=2","accountId=2","securityId=0"))
                get(path+"?"+bad,one,400,1001);
            assertEquals(0,get(path,one,200,0).path("total").asInt());
        }
        long earlier=create();
        long releaseId=fill();
        at(TARGET+"T15:05");
        match(earlier);
        assertEquals(2,count("trade_execution WHERE confirmed_at='2026-12-11 15:05:00'"));
        var detail=get("/positions/"+security,one,200,0);
        assertTrue(detail.path("positionId").isString());
        assertEquals("200",detail.path("totalQuantity").asString());
        get("/positions/"+security,two,404,1009);
        get("/positions/9223372036854775807",one,404,1009);
        get("/positions/0",one,400,1001);
        for(String path:List.of("/positions","/trades")){
            var result=get(path,one,200,0);
            assertEquals(20,result.path("pageSize").asInt());
            assertEquals(1,result.path("page").asInt());
            assertEquals(0,get(path,two,200,0).path("total").asInt());
            assertEquals(0,get(path+"?page=2147483647&pageSize=100",one,200,0).path("records").size());
            assertEquals(0,get(path+"?securityId=9223372036854775807",one,200,0).path("total").asInt());
            assertEquals(result,get(path+"?securityId="+security,one,200,0));
        }
        var trades=get("/trades?side=BUY&startDate="+TARGET+"&endDate="+TARGET+"&pageSize=1",one,200,0);
        assertEquals(2,trades.path("total").asInt());
        var first=trades.path("records").get(0);
        assertEquals(""+earlier,first.path("orderId").asString());
        assertEquals("2026-12-11T15:05:00+08:00",first.path("confirmedAt").asString());
        assertEquals("900.00",first.path("amount").asString());
        assertEquals("9.0000",first.path("price").asString());
        assertEquals("5.00",first.path("commission").asString());
        assertEquals(""+releaseExecution(releaseId),get("/trades?pageSize=1&page=2",one,200,0).path("records").get(0).path("executionId").asString());
        for(String filter:List.of("side=SELL","startDate="+RELEASE,"endDate="+DAY))
            assertEquals(0,get("/trades?"+filter,one,200,0).path("total").asInt());
        get("/trades?side=bad",one,400,1001);
        get("/trades?startDate=2026-02-29",one,400,3004);
        get("/trades?startDate="+TARGET+"&endDate="+DAY,one,400,3005);
        fundService.withdraw(b.userId(),"1000000",key());
        accountService.closeAccount(b.userId());
        assertEquals(0,get("/positions",two,200,0).path("total").asInt());
        assertEquals(0,get("/trades",two,200,0).path("total").asInt());
        // DDL-compatible historical fixture only, not a sell/closure workflow.
        jdbc.update("DELETE FROM position_t1_release WHERE account_id=?",a.accountId());
        jdbc.update("DELETE FROM trade_position WHERE account_id=?",a.accountId());
        jdbc.update("UPDATE trade_account SET status='CLOSED',close_time=NOW() WHERE id=?",a.accountId());
        assertEquals(0,get("/positions",one,200,0).path("total").asInt());
        assertEquals(2,get("/trades",one,200,0).path("total").asInt());
    }
    long releaseExecution(long id){
        return jdbc.queryForObject("SELECT execution_id FROM position_t1_release WHERE id=?",Long.class,id);
    }

    @Test void twoDates(){
        long other=create();
        long first=fill();
        match(other);
        trusted();
        day(RELEASE.plusDays(1),1);
        jdbc.update("UPDATE trade_execution SET market_trade_date=? WHERE order_id=?",RELEASE,other);
        jdbc.update("UPDATE position_t1_release SET release_date=? WHERE security_id=? AND id<>?",RELEASE.plusDays(1),security,first);
        scan.releaseDue(RELEASE);
        assertEquals(1,count("trade_position WHERE available_quantity=100 AND t1_locked_quantity=100"));
        clean();
        at("2026-12-15T08:00");
        scan.releaseDue(RELEASE.plusDays(1));
        assertEquals(1,count("trade_position WHERE available_quantity=200"));
        clean();
    }

    @Test void snapshotAndSorting()throws Exception{
        var one=login(a);
        long original=security;
        String code=jdbc.queryForObject("SELECT code FROM security WHERE id=?",String.class,original);
        String second=code.equals("600000")?"600001":"600000";
        jdbc.update("INSERT INTO security(code,name,exchange,board,security_type,listing_status,current_st_status,st_status_date) "+
            "SELECT ?,name,exchange,board,security_type,listing_status,current_st_status,st_status_date FROM security WHERE id=?",second,original);
        long next=jdbc.queryForObject("SELECT id FROM security WHERE exchange='SSE' AND code=?",Long.class,second);
        try {
            security=next;
            long other=create();
            bar("9","9",1,0);
            security=original;
            fill();
            get("/positions/"+next,one,404,1009);
            var reads=new AtomicInteger();
            probe.http.set((sql,c)->{
                if(!sql.contains("from trade_position") || !sql.contains("join security"))return;
                assertTrue(c.isReadOnly());
                assertEquals(Connection.TRANSACTION_REPEATABLE_READ,c.getTransactionIsolation());
                if(reads.incrementAndGet()==1){
                    assertTrue(sql.startsWith("select count"));
                    pool.submit(()->match(other)).get(8,SECONDS);
                }
            });
            var old=get("/positions",one,200,0);
            probe.http.set(null);
            assertEquals(2,reads.get());
            assertEquals(1,old.path("total").asInt());
            assertEquals(1,old.path("records").size());
            var current=get("/positions",one,200,0);
            assertEquals(2,current.path("total").asInt());
            assertEquals(""+original,current.path("records").get(0).path("securityId").asString());
            assertEquals(""+next,current.path("records").get(1).path("securityId").asString());
            clean();
        } finally {
            probe.http.set(null);
            security=original;
            cleanupSecurity(next);
        }
    }
    // Optional local browser run; not a skipped test in the regular Maven suite.
    @org.junit.jupiter.api.TestFactory
    List<DynamicTest> chrome(){
        if(System.getenv("TS_PLAYWRIGHT")==null) return List.of();
        return List.of(DynamicTest.dynamicTest("Chrome",this::browser));
    }
    void browser()throws Exception{
        String name="p4"+key().replace("-","").substring(0,10);
        var child=new ProcessBuilder("node","scripts/phase4-browser.mjs",System.getenv("TS_PLAYWRIGHT"),
                ""+port,""+security,name).redirectErrorStream(true).start();
        var timeout=CompletableFuture.delayedExecutor(150,SECONDS);
        timeout.execute(()->{if(child.isAlive())child.destroyForcibly();});
        boolean done=false;
        String jti=null;
        try(var in=child.inputReader(java.nio.charset.StandardCharsets.UTF_8);
            var out=new java.io.PrintWriter(child.getOutputStream(),true)){
            for(String line;(line=in.readLine())!=null;){
                if(line.startsWith("MATCH ")){
                    jti=UUID.fromString(line.substring(6)).toString();
                    bar("9","9",1,0);
                    success();
                    matching.matchTradeDate(TARGET);
                    trusted();
                    out.println(jdbc.queryForObject("SELECT order_id FROM trade_execution WHERE security_id=?",Long.class,security));
                }else if(line.equals("RELEASE")){
                    at(RELEASE+"T08:00");
                    scan.releaseDue(RELEASE);
                    out.println("ok");
                }else{
                    System.out.println(line);
                    if(line.startsWith("CHROME PASS")) done=true;
                }
            }
            assertEquals(0,child.waitFor());
            assertTrue(done);
            clean();
        }finally{
            if(child.isAlive()) child.destroyForcibly();
            for(String n:List.of(name,name+"b")){
                if(jdbc.queryForObject("SELECT COUNT(*) FROM sys_user WHERE BINARY username=?",Integer.class,n)>0){
                    rememberUser(n);
                    if(jti!=null) jdbc.update("DELETE FROM auth_jwt_revocation WHERE jti=?",jti);
                }
            }
        }
    }
}
