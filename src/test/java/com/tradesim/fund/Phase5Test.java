package com.tradesim.fund;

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
class Phase5Test extends OrderFixture {
    @Autowired com.tradesim.position.service.T1ReleaseService unlock;
    final LocalDate sale=RELEASE.plusDays(1);
    final List<LocalDate> extra=new ArrayList<>();

    @BeforeEach void dates(){
        for(int i=1;i<=4;i++){
            LocalDate date=RELEASE.plusDays(i);
            jdbc.update("INSERT INTO market_trade_calendar(market_code,calendar_date,is_trading_day) VALUES('CN_A',?,1)",date);
            extra.add(date);
        }
        jdbc.update("UPDATE market_sync_log SET task_type='TRADE_CALENDAR',target_start_date=?,target_end_date=? WHERE id=?",
                DAY,RELEASE.plusDays(4),log("SUCCESS"));
    }

    @AfterEach void clearDates(){
        for(var date:extra) jdbc.update("DELETE FROM market_trade_calendar WHERE market_code='CN_A' AND calendar_date=?",date);
    }

    long submit(boolean sell,int q,String price,String k){
        return Long.parseLong(orders.submit(a.userId(),a.accountId(),k,
                OrderRules.input(""+security,price,q,sell)).order().orderId());
    }
    long sell(int q){ return submit(true,q,"10",key()); }
    void buyFill(int q){
        submit(false,q,"10",key());
        bar("9","9",1,0);
        success();
        matching.matchTradeDate(TARGET);
    }
    void held(int q){
        buyFill(q);
        at(RELEASE+"T10:00");
        unlock.releaseDue(RELEASE);
        position(q,q,0);
    }
    void position(int total,int available,int frozen){
        assertEquals(1,count("trade_position WHERE account_id="+a.accountId()+" AND total_quantity="+total+
                " AND available_quantity="+available+" AND frozen_quantity="+frozen+
                " AND t1_locked_quantity="+(total-available-frozen)));
    }
    void daily(LocalDate day,String status){
        jdbc.update("UPDATE market_sync_log SET target_start_date=?,target_end_date=? WHERE id=?",day,day,log(status));
    }
    void market(LocalDate day,String open,String high){
        at(day+"T15:01");
        jdbc.update("""
          INSERT INTO security_daily_bar(security_id,trade_date,open_price,high_price,low_price,close_price,
            volume,amount,trade_status,is_st) VALUES(?,?,?,?,?,?,10000,100000,1,0)
          """,security,day,open,high,open,open);
        daily(day,"SUCCESS");
    }
    void state(long id,String expected){assertEquals(expected,orders.detail(a.userId(),id).status());}

    List<Integer> audit() throws Exception {
        List<Integer> hits=new ArrayList<>();
        for(String name:List.of("position","trade")){
            for(String sql:Files.readString(Path.of("sql/v0.9.0-"+name+"-reconcile.sql")).split(";"))
                if(!sql.isBlank()) hits.add(jdbc.queryForList(sql).size());
        }
        return hits;
    }
    void clean()throws Exception{
        var hits=audit();
        System.out.printf("P5 positions=%d orders=%d executions=%d flows=%d hits=%s%n",count("trade_position"),
                count("trade_order"),count("trade_execution"),count("fund_flow"),hits);
        assertEquals(Collections.nCopies(9,0),hits);
    }
    String body(int q,String price){
        return JSON.writeValueAsString(Map.of("securityId",""+security,"orderQuantity",q,"orderPrice",price));
    }
    JsonNode get(String path,String cookie)throws Exception {
        return expect(request(path,cookie,null,null,null),200,0);
    }
    @Test void httpLifecycle() throws Exception {
        // Authenticate the new user before opening the trading account.
        var user=createUser();
        var loginResponse=request("/auth/login",null,JSON.writeValueAsString(Map.of(
                "username",user.username(),"password",PASSWORD)),null,null);
        assertEquals(200,loginResponse.statusCode());
        String cookie=jwtCookies.track(loginResponse.headers().firstValue("Set-Cookie").orElseThrow().split(";")[0]);
        openAccount(user);
        fundService.initializeFunds(user.id());
        a=new Fixture(user,accountId(user));
        String account=""+a.accountId(), k=key(), input=body(100,"10");
        String url="/orders/sell";
        held(100);
        var before=snapshot(a.accountId());
        var quote=expect(request(url+"/preview",cookie,input,null,null),200,0);
        assertEquals("995.00",quote.path("estimatedNetProceeds").asString());
        assertEquals("100",quote.path("availableQuantity").asString());
        position(100,100,0);
        var row=expect(request(url,cookie,input,k,account),201,0);
        assertEquals("0.00",row.path("frozenAmount").asString());
        assertEquals(row,expect(request(url,cookie,input,k,account),200,0));
        assertEquals(before,snapshot(a.accountId()));
        position(100,0,100);
        assertEquals(1,get("/orders?side=SELL&pageSize=1",cookie).path("total").asInt());
        clean();
        market(sale,"12","13");
        matching.matchTradeDate(sale);
        position(0,0,0);
        assertEquals("FILLED",expect(request(url,cookie,input,k,account),200,0).path("status").asString());
        assertEquals(1,count("trade_position WHERE cost_amount=0"));
        assertEquals(1,count("fund_flow WHERE flow_type='SELL_SETTLEMENT' AND amount=1195 AND settlement_amount=1195"));
        assertEquals(1,count("position_t1_release"));
        assertEquals(0,get("/positions",cookie).path("total").asInt());
        expect(request("/positions/"+security,cookie,null,null,null),404,1009);
        assertEquals("1195.00",jdbc.queryForObject("SELECT amount FROM fund_flow WHERE flow_type='SELL_SETTLEMENT'",String.class));
        fundService.withdraw(a.userId(),"1000290",key());
        var history=snapshot(a.accountId());
        accountService.closeAccount(a.userId());
        assertEquals("CLOSED",accountStatus(a.accountId()));
        assertEquals(history,snapshot(a.accountId()));
        assertEquals(2,count("trade_order WHERE status='FILLED' AND account_id="+account));
        assertEquals(1,count("trade_position WHERE total_quantity=0 AND account_id="+account));
        assertEquals(1,count("position_t1_release WHERE status='RELEASED' AND account_id="+account));
        assertEquals(1,get("/trades?side=SELL&pageSize=1",cookie).path("total").asInt());
        assertEquals(2,get("/trades",cookie).path("total").asInt());
        expect(request(url,cookie,input,key(),account),409,2003);
        assertEquals("FILLED",expect(request(url,cookie,input,k,account),200,0).path("status").asString());
        clean();
    }

    @Test void strict()throws Exception{
        String c=login(a), id=""+a.accountId(), url="/orders/sell", b=body(100,"10");
        expect(request(url,null,b,key(),id),401,1006);
        expect(request(url,c,body(0,"10"),key(),id),400,4006);
        expect(request(url,c,body(100,"0"),key(),id),400,4005);
        expect(request(url,c,b,"bad",id),400,1001);
        expect(request(url,c,b.replace("}",",\"status\":\"FILLED\"}"),key(),id),400,1001);
        expect(request(url,c,b.replace("}",",\"orderQuantity\":100}"),key(),id),400,1002);
        expect(request("/orders",c,body(1,"10"),key(),id),400,4006);
        var other=openFundedAccount();
        String two=login(other);
        expect(request(url,two,b,key(),id),409,4012);
        held(100);
        expect(request(url,two,b,key(),""+other.accountId()),409,4013);
        String buyKey=key(),sellKey=key();
        expect(request("/orders",c,b,buyKey,id),201,0);
        expect(request(url,c,b,buyKey,id),409,4009);
        var order=expect(request(url,c,b,sellKey,id),201,0);
        expect(request("/orders",c,b,sellKey,id),409,4009);
        expect(request(url,c,body(100,"11"),sellKey,id),409,4009);
        String path="/orders/"+order.path("orderId").asString();
        expect(request(path,two,null,null,null),404,4007);
        expect(request(path+"/cancel",two,"",null,null),404,4007);
        assertEquals("SELL",get(path,c).path("side").asString());
        for(int i=0;i<2;i++)expect(request(path+"/cancel",c,"",null,null),200,0);
        assertEquals("CANCELED",expect(request(url,c,b,sellKey,id),200,0).path("status").asString());
        position(100,100,0);
        sell(100);
        clean();
    }

    @ParameterizedTest @ValueSource(strings={"open","touch","equal","miss","halt","st","unknown","missing"})
    void pricing(String scenario)throws Exception{
        held(100);
        String k=key();
        long id=submit(true,100,"10",k);
        at(sale+"T15:00");
        match(id);
        assertTrue(release.cancel(a.userId(),id).expiryPending());
        assertFalse(orders.detail(a.userId(),id).canCancel());
        market(sale,scenario.equals("open")?"12":"9",switch(scenario){case "miss"->"9";case "equal"->"10";default->"13";});
        switch(scenario){
            case "halt" -> jdbc.update("UPDATE security_daily_bar SET trade_status=0 WHERE security_id=? AND trade_date=?",security,sale);
            case "st","unknown" -> jdbc.update("UPDATE security_daily_bar SET is_st=? WHERE security_id=? AND trade_date=?",scenario.equals("st")?1:null,security,sale);
            case "missing" -> jdbc.update("DELETE FROM security_daily_bar WHERE security_id=? AND trade_date=?",security,sale);
        }
        for(String status:List.of("RUNNING","PARTIAL","FAILED")){
            daily(sale,status);
            match(id);
            state(id,"PENDING");
            position(100,0,100);
        }
        daily(sale,"SUCCESS");
        match(id);
        match(id);
        assertEquals(id,submit(true,100,"10",k));
        if(Set.of("open","touch","equal").contains(scenario)){
            state(id,"FILLED");
            assertEquals(1,count("trade_execution WHERE side='SELL' AND price="+(scenario.equals("open")?12:10)));
        }else{
            state(id,"EXPIRED");
            position(100,100,0);
            assertEquals(0,count("trade_execution WHERE side='SELL'"));
            at(sale.plusDays(1)+"T10:00");
            sell(100);
        }
        clean();
    }
    @ParameterizedTest @ValueSource(ints={1,100,199})
    void star(int odd)throws Exception{
        jdbc.update("UPDATE security SET board='STAR',code='688877' WHERE id=?",security);
        held(200+odd);
        long first=sell(200);
        assertError(INVALID_ORDER_QUANTITY,()->sell(odd));
        market(sale,"10","10");
        match(first);
        at(sale.plusDays(1)+"T10:00");
        if(odd==199) assertError(INVALID_ORDER_QUANTITY,()->sell(100));
        if(odd==1){
            for(String price:List.of("4.99","5.00")){
                var quote=orders.sellPreview(a.userId(),OrderRules.input(""+security,price,1,true));
                assertFalse(quote.canSubmit());
                assertEquals("5.00",quote.estimatedCommission());
                assertEquals(price.equals("4.99")?"-0.01":"0.00",quote.estimatedNetProceeds());
                assertError(NON_POSITIVE_PROCEEDS,()->submit(true,1,price,key()));
            }
        }
        if (odd==1) {
            var quote=orders.sellPreview(a.userId(),OrderRules.input(""+security,"5.01",1,true));
            assertTrue(quote.canSubmit());
            assertEquals("5.00",quote.estimatedCommission());
            assertEquals("0.01",quote.estimatedNetProceeds());
        }
        position(odd,odd,0);
        String k=key();
        race(()->submit(true,odd,"5.01",k),()->assertError(INVALID_ORDER_QUANTITY,()->sell(odd)));
        long last=submit(true,odd,"5.01",k);
        position(odd,0,odd);
        market(sale.plusDays(2),"5.01","6");
        match(last);
        position(0,0,0);
        assertEquals(1,count("trade_position WHERE cost_amount=0"));
        if(odd==1) assertEquals(1,count("fund_flow WHERE flow_type='SELL_SETTLEMENT' AND amount=0.01"));
        clean();
    }

    @Test void historicalMainOdd()throws Exception{
        // Historical residual: current MAIN orders cannot naturally create this quantity.
        jdbc.update("INSERT INTO trade_position(account_id,security_id,total_quantity,available_quantity,frozen_quantity,t1_locked_quantity,cost_amount) VALUES(?,?,37,0,0,37,42)",a.accountId(),security);
        assertError(INVALID_ORDER_QUANTITY,()->sell(37));
        jdbc.update("UPDATE trade_position SET available_quantity=37,t1_locked_quantity=0 WHERE security_id=?",security);
        assertError(INVALID_ORDER_QUANTITY,()->sell(36));
        long id=sell(37);
        bar("11","10",1,0);
        success();
        match(id);
        position(0,0,0);
        assertEquals(1,count("trade_position WHERE cost_amount=0"));
    }

    @Test void replayAndReopen() throws Exception {
        held(400);
        long pos=jdbc.queryForObject("SELECT id FROM trade_position",Long.class);
        long plus=submit(false,300,"12",key());
        market(sale,"11","12");
        match(plus);
        position(700,400,0);
        at(sale.plusDays(1)+"T10:00");
        assertError(INSUFFICIENT_SHARES,()->sell(500));
        long x=sell(100),y=sell(200);
        unlock.releaseDue(sale.plusDays(1));
        long z=sell(400);
        market(sale.plusDays(2),"12","12");
        var expectedCosts=List.of("5922.8571","3948.5714","0.0000").iterator();
        for(long id:List.of(x,y,z)){
            match(id);
            String cost=jdbc.queryForObject("SELECT cost_amount FROM trade_position",String.class);
            assertEquals(expectedCosts.next(),cost);
            System.out.println("cost="+cost);
            clean();
        }
        position(0,0,0);
        assertEquals(1,count("trade_position WHERE id="+pos+" AND cost_amount=0"));
    }

    @Test void reopenSameRow() throws Exception {
        held(100);
        long pos=jdbc.queryForObject("SELECT id FROM trade_position",Long.class);
        long exit=sell(100);
        market(sale,"10","10");
        match(exit);
        at(sale.plusDays(1)+"T10:00");
        long again=create();
        market(sale.plusDays(2),"8","9");
        match(again);
        assertEquals(1,count("trade_position WHERE id="+pos+" AND cost_amount=805 AND t1_locked_quantity=100"));
        clean();
    }

    @Test void limitAndCommission()throws Exception{
        held(200);
        long high=submit(true,100,"166.67",key()), small=sell(100);
        fundService.deposit(a.userId(),"999000810",key());
        market(sale,"10","170");
        assertError(FUND_BALANCE_LIMIT_EXCEEDED,()->match(high));
        state(high,"PENDING");
        position(200,0,200);
        matching.matchTradeDate(sale);
        state(small,"FILLED");
        position(100,0,100);
        assertEquals(1,count("fund_account WHERE available_balance=1000000000"));
        clean();
        fundService.withdraw(a.userId(),"16661.99",key());
        match(high);
        assertEquals(1,count("trade_execution WHERE side='SELL' AND commission=5.01 AND amount=16667"));
        assertEquals(1,count("fund_account WHERE available_balance=1000000000"));
        clean();
    }

    @ParameterizedTest @ValueSource(strings={"oversell","two","same","direction","close","unlock","duplicate","cancel","transfer","buy"})
    void locks(String mode)throws Exception{
        String k=key();
        if(mode.equals("unlock")){
            buyFill(100);
            assertError(OUTSIDE_SESSION,()->sell(100));
            at(RELEASE+"T10:00");
            assertError(INSUFFICIENT_SHARES,()->sell(100));
            race(()->unlock.releaseDue(RELEASE),()->sell(100));
            position(100,0,100);
        }else{
            held(mode.equals("two")?200:100);
            Runnable first=()->submit(true,100,"10",k);
            switch(mode){
                case "oversell" -> race(first,()->assertError(INSUFFICIENT_SHARES,()->sell(100)));
                case "two" -> race(first,()->sell(100));
                case "same" -> race(first,first);
                case "direction" -> race(first,()->assertError(ORDER_KEY_CONFLICT,()->submit(k)));
                case "close" -> race(first,()->assertError(ACCOUNT_HAS_POSITION,()->accountService.closeAccount(a.userId())));
                default -> {
                    long id=sell(100);
                    long other=mode.equals("buy")?create():0;
                    market(sale,"10","10");
                    Runnable second=switch(mode){
                        case "duplicate" -> ()->match(id);
                        case "cancel" -> ()->assertEquals("FILLED",release.cancel(a.userId(),id).status());
                        case "transfer" -> ()->fundService.withdraw(a.userId(),"1000000",key());
                        default -> ()->match(other);
                    };
                    race(()->match(id),second);
                    state(id,"FILLED");
                    if(other!=0)state(other,"FILLED");
                    assertEquals(1,count("fund_flow WHERE flow_type='SELL_SETTLEMENT'"));
                    assertEquals(1,count("trade_execution WHERE side='SELL'"));
                }
            }
            if(mode.equals("two"))position(200,0,200);
            else if(count("trade_order WHERE side='SELL' AND status='PENDING'")>0)position(100,0,100);
        }
        clean();
    }

    @Test void independent()throws Exception{
        var b=openFundedAccount();
        var input=OrderRules.input(""+security,"10",100,true);
        orders.submit(b.userId(),b.accountId(),key(),buy("10"));
        held(100);
        var barrier=new CyclicBarrier(2);
        var jobs=new ArrayList<Future<?>>();
        for(var owner:List.of(a,b))jobs.add(pool.submit(()->{
            probe.hook.set((sql,c)->{if(sql.startsWith("update trade_position"))barrier.await(4,SECONDS);});
            try{orders.submit(owner.userId(),owner.accountId(),key(),input);}
            finally{probe.hook.remove();}
        }));
        for(var job:jobs)job.get(9,SECONDS);
        assertEquals(2,count("trade_position WHERE frozen_quantity=100"));
        clean();
    }

    List<String> readBack(Connection c)throws Exception{
        var result=new ArrayList<String>();
        assertTrue(c.getAutoCommit());
        for(String table:List.of("trade_order","trade_execution","trade_position","fund_account","fund_flow","position_t1_release")){
            try(var stmt=c.createStatement();var rs=stmt.executeQuery("SELECT * FROM "+table+" ORDER BY 1")){
                while(rs.next())for(int i=1;i<=rs.getMetaData().getColumnCount();i++)result.add(rs.getString(i));
            }
        }
        return result;
    }

    @ParameterizedTest @ValueSource(strings={"submit:insert into trade_order","submit:update trade_position",
            "cancel:update trade_position","insert into trade_execution","update trade_position",
            "update fund_account","insert into fund_flow","update trade_order"})
    void rollback(String stage)throws Exception{
        held(100);
        boolean submitting=stage.startsWith("submit:"),cancel=stage.startsWith("cancel:");
        String k=key();
        long id=submitting?0:sell(100);
        if(!submitting && !cancel)market(sale,"11","12");
        Runnable action=submitting?()->submit(true,100,"10",k):cancel?()->release.cancel(a.userId(),id):()->match(id);
        var fired=new AtomicBoolean();
        try(var observer=jdbc.getDataSource().getConnection()){
            var before=readBack(observer);
            probe.hook.set((sql,c)->{
                if(sql.startsWith(stage.substring(stage.indexOf(':')+1))){
                    rc(c);
                    fired.set(true);
                    try(var stmt=c.createStatement()){
                        stmt.execute("SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='phase5 rollback'");
                    }
                }
            });
            var error=assertThrows(org.springframework.dao.DataAccessException.class,action::run);
            probe.hook.remove();
            assertTrue(fired.get());
            assertEquals("45000",((SQLException)error.getMostSpecificCause()).getSQLState());
            assertEquals(before,readBack(observer));
        }
        action.run();
        if(submitting)position(100,0,100);
        else state(id,cancel?"CANCELED":"FILLED");
        clean();
    }
    @ParameterizedTest @ValueSource(booleans={true,false})
    void fairness(boolean sellFirst)throws Exception{
        fundService.deposit(a.userId(),"1100000",key());
        held(100100);
        for(int i=0;i<1000;i++)submit(sellFirst,100,"10",key());
        long good=sell(100),buyId=create();
        market(sale,"10","10");
        var task=new OrderExpiryScheduler(mapper,matching,time);
        var injected=new AtomicInteger();
        probe.hook.set((sql,c)->{
            if(sql.startsWith("update trade_order")){
                injected.incrementAndGet();
                try(var st=c.createStatement()){
                    st.execute("SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='bad batch'");
                }
            }
        });
        try{task.scan();}finally{probe.hook.remove();}
        assertEquals(1000,injected.get());
        assertEquals(1002,count("trade_order WHERE status='PENDING'"));
        task.scan();
        state(good,"FILLED");
        state(buyId,"FILLED");
        assertEquals(1000,count("trade_order WHERE status='PENDING'"));
        clean();
        task.scan();
        task.scan();
        assertEquals(0,count("trade_order WHERE status='PENDING'"));
        assertEquals(1003,count("trade_execution"));
        clean();
    }

    static class RecoveryClock {
        @Bean @Primary OrderTime recovered(){
            return new OrderTime(Clock.fixed(Instant.parse("2026-12-15T08:00:00Z"),OrderRules.ZONE));
        }
    }
    @Test void restart()throws Exception{
        held(100);
        long id=sell(100);
        market(sale,"10","12");
        for(int i=0;i<2;i++){
            var app=new org.springframework.boot.SpringApplication(com.tradesim.TradesimApplication.class,RecoveryClock.class);
            app.addInitializers(new com.tradesim.testing.TestDatabaseGuard());
            try(var context=app.run("--spring.profiles.active=test","--tradesim.orders.expiry-enabled=true",
                    "--tradesim.market-data.scheduler.enabled=false","--server.address=127.0.0.1","--server.port=0",
                    "--tradesim.csrf.trusted-origins="+ORIGIN,"--tradesim.jwt.cookie-secure=false")){
                assertNotNull(context.getBean(OrderExpiryScheduler.class));
                state(id,"FILLED");
                assertEquals(1,count("fund_flow WHERE flow_type='SELL_SETTLEMENT'"));
                clean();
            }
        }
    }

    @Test void corruption()throws Exception{
        held(300);
        long id=sell(100);
        create();
        market(sale,"10","12");
        match(id);
        clean();
        transactions.executeWithoutResult(tx->{
            tx.setRollbackOnly();
            jdbc.update("UPDATE trade_position SET cost_amount=1,available_quantity=199,frozen_quantity=1 WHERE security_id=?",security);
            jdbc.update("UPDATE fund_account SET frozen_balance=0 WHERE account_id=?",a.accountId());
            jdbc.update("DELETE FROM fund_flow WHERE flow_type='SELL_SETTLEMENT' AND account_id=?",a.accountId());
            try{
                var hits=audit();
                System.out.println("P5 injected="+hits);
                assertEquals(List.of(0,0,0,1,0,1,1,1,1),hits);
            }catch(Exception e){throw new AssertionError(e);}
        });
        clean();
    }

    @Test void missingCalendar()throws Exception{
        held(100);
        long id=sell(100);
        market(sale,"10","10");
        jdbc.update("UPDATE market_sync_log SET status='FAILED' WHERE id=?",logIds.get(0));
        match(id);
        state(id,"PENDING");
        position(100,0,100);
        jdbc.update("UPDATE market_sync_log SET status='SUCCESS' WHERE id=?",logIds.get(0));
        match(id);
        state(id,"FILLED");
        clean();
    }

    @Autowired com.tradesim.portfolio.PortfolioQueryService portfolio;

    @Test void portfolioHttp() throws Exception {
        String cookie=login(a), path="/portfolio/";
        for (String ep:List.of("summary","positions","realized-pnl")) {
            expect(request(path+ep,null,null,null,null),401,1006);
            for (var arg:List.of("accountId=1","userId=1","sort=invalid"))
                expect(request(path+ep+"?"+arg,cookie,null,null,null),400,1001);
        }
        expect(request(path+"realized-pnl?startDate=2026-01-02&endDate=2026-01-01",cookie,null,null,null),400,1001);
        expect(request(path+"positions?page=99999999999",cookie,null,null,null),400,1001);
        assertEquals("1000000.0000",get(path+"summary",cookie).path("totalAssets").asString());
        submit(false,200,"10",key());
        assertEquals("2005.00",get(path+"summary",cookie).path("frozenBalance").asString());
        bar("9","9",1,0);
        success();
        matching.matchTradeDate(TARGET);
        assertEquals("UNAVAILABLE",get(path+"summary",cookie).path("valuationStatus").asString());
        jdbc.update("UPDATE security_daily_bar SET adjustment_flag='3' WHERE security_id=?",security);
        var summary=get(path+"summary",cookie);
        var positions=get(path+"positions?securityId="+security,cookie);
        System.out.println("P001 "+summary);
        System.out.println("P002 "+positions);
        assertEquals("999995.0000",summary.path("totalAssets").asString());
        // Independent check against raw ledger, fill and bar. No production calculation helper.
        var cash=jdbc.queryForObject("""
            SELECT SUM(CASE WHEN flow_type IN ('INIT','DEPOSIT','WITHDRAW') THEN amount
                WHEN flow_type='BUY_SETTLEMENT' THEN -settlement_amount
                WHEN flow_type='SELL_SETTLEMENT' THEN settlement_amount ELSE 0 END)
            FROM fund_flow WHERE account_id=?
            """,java.math.BigDecimal.class,a.accountId());
        var value=jdbc.queryForObject("""
            SELECT p.total_quantity*b.close_price FROM trade_position p JOIN security_daily_bar b
              ON p.security_id=b.security_id WHERE p.account_id=? AND b.trade_date=? AND b.adjustment_flag='3'
            """,java.math.BigDecimal.class,a.accountId(),TARGET);
        var rawCost=jdbc.queryForObject("SELECT SUM(amount+commission) FROM trade_execution WHERE account_id=? AND side='BUY'",
                java.math.BigDecimal.class,a.accountId());
        assertEquals(cash.add(value).setScale(4).toPlainString(),summary.path("totalAssets").asString());
        assertEquals(value.subtract(rawCost).setScale(4).toPlainString(),summary.path("unrealizedPnl").asString());
        assertEquals(value.toPlainString(),positions.at("/page/items/0/marketValue").asString());
        assertTrue(summary.path("dailyReturn").isNull());
        assertEquals("200",positions.at("/page/items/0/lockedQuantity").asString());
        assertEquals("-5.0000",positions.at("/page/items/0/unrealizedPnl").asString());
        assertEquals(0,get(path+"positions?page=2147483647",cookie).at("/page/items").size());
        for (var state:List.of("RUNNING","FAILED","PARTIAL")) {
            log(state);
            assertEquals("SYNC_INCOMPLETE",get(path+"positions",cookie).at("/page/items/0/valuationReason").asString());
        }
        success();
        at(RELEASE+"T10:00");
        unlock.releaseDue(RELEASE);
        sell(100);
        assertEquals("100",get(path+"positions",cookie).at("/page/items/0/frozenQuantity").asString());
        market(sale,"12","13");
        matching.matchTradeDate(sale);
        assertEquals("292.5000",get(path+"summary",cookie).path("realizedPnl").asString());
        at(sale.plusDays(1)+"T10:00");
        sell(100);
        market(sale.plusDays(2),"12","12");
        matching.matchTradeDate(sale.plusDays(2));
        var sales=get(path+"realized-pnl?pageSize=1&startDate="+sale.plusDays(1),cookie);
        System.out.println("P004 "+sales);
        assertEquals(1,sales.path("total").asInt());
        assertEquals("902.5000",sales.at("/items/0/allocatedSellCost").asString());
        assertEquals(0,get(path+"positions",cookie).at("/page/total").asInt());
        var other=login(openFundedAccount());
        assertEquals(0,get(path+"realized-pnl?securityId="+security,other).path("total").asInt());
        assertEquals(0,count("fund_flow WHERE accounting_event_at IS NULL"));
        assertEquals(0,count("trade_execution e JOIN fund_flow f ON e.order_id=f.order_id WHERE f.flow_type<>'ORDER_FREEZE' AND (e.accounting_event_at IS NULL OR e.accounting_event_at<>f.accounting_event_at)"));
        fundService.withdraw(a.userId(),"1000585",key());
        accountService.closeAccount(a.userId());
        assertEquals("-585.00",get(path+"summary",cookie).path("netCapital").asString());
        assertEquals(2,get(path+"realized-pnl",cookie).path("total").asInt());
        clean();
        jdbc.update("UPDATE trade_execution SET allocated_sell_cost=NULL WHERE account_id=? AND side='SELL'",a.accountId());
        expect(request(path+"summary",cookie,null,null,null),500,1099);
    }

    @ParameterizedTest @ValueSource(strings={"deposit","withdraw","buy","sell","price","unlock"})
    void portfolioConsistentRead(String op) throws Exception {
        if (op.equals("sell")) {
            held(100);
            sell(100);
            market(sale,"12","12");
        } else if (op.equals("buy")) {
            create();
            bar("9","9",1,0);
            success();
        } else {
            buyFill(100);
            if (op.equals("unlock")) at(RELEASE+"T10:00");
        }
        jdbc.update("UPDATE security_daily_bar SET adjustment_flag='3' WHERE security_id=?",security);
        assertTrue(org.springframework.aop.support.AopUtils.isAopProxy(portfolio));
        java.util.function.Supplier<Object> read=()->op.equals("unlock")?
                portfolio.positions(a.userId(),new com.tradesim.pojo.PortfolioQuery(1,20,null)):portfolio.summary(a.userId());
        var initial=read.get();
        var entered=new CountDownLatch(1);
        var resume=new CountDownLatch(1);
        var pending=pool.submit(()->{
            var connection=new AtomicReference<Connection>();
            probe.hook.set((sql,c)->{
                if(connection.compareAndSet(null,c)){
                    assertEquals(Connection.TRANSACTION_REPEATABLE_READ,c.getTransactionIsolation());
                    assertTrue(c.isReadOnly());
                    assertFalse(c.getAutoCommit());
                    entered.countDown();
                    assertTrue(resume.await(12,SECONDS));
                }
                assertSame(connection.get(),c);
            });
            try{return read.get();} finally{probe.hook.remove();}
        });
        try {
            assertTrue(entered.await(6,SECONDS));
            switch(op) {
                case "deposit" -> fundService.deposit(a.userId(),"100",key());
                case "withdraw" -> fundService.withdraw(a.userId(),"100",key());
                case "buy" -> matching.matchTradeDate(TARGET);
                case "sell" -> matching.matchTradeDate(sale);
                case "unlock" -> unlock.releaseDue(RELEASE);
                case "price" -> {
                    var revised=barMapper.findByKey(security,TARGET);
                    revised.setClosePrice(java.math.BigDecimal.TEN);
                    revised.setHighPrice(java.math.BigDecimal.TEN);
                    barMapper.upsert(revised);
                }
            }
        } finally {resume.countDown();}
        assertEquals(initial,pending.get(15,SECONDS));
        assertNotEquals(initial,read.get());
        clean();
    }

    @Autowired org.springframework.core.env.Environment testEnvironment;
    @Autowired com.tradesim.market.mapper.SecurityDailyBarMapper barMapper;

    @Test void portfolioAuthorization() throws Exception {
        var user=createUser();
        String cookie=login(new Fixture(user,0));
        String path="/portfolio/summary";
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

    @Test void portfolioCutoff() throws Exception {
        var early=DAY.atTime(14,59,59,900000000);
        var late=DAY.atTime(15,0,1);
        var id=key();
        probe.eventClock.set(early);
        try {
            race(()->fundService.deposit(a.userId(),"10",id),()->{
                probe.hook.set((sql,c)->{});
                try{fundService.withdraw(a.userId(),"1",key());}finally{probe.hook.remove();}
            },"trade_account",()->probe.eventClock.set(late));
            probe.hook.set((sql,c)->{});
            fundService.deposit(a.userId(),"10",id);
            fundService.deposit(a.userId(),"2",key());
            var times=jdbc.queryForList("SELECT accounting_event_at FROM fund_flow WHERE account_id=? AND flow_type<>'INIT' ORDER BY id",LocalDateTime.class,a.accountId());
            assertEquals(List.of(early,late,late),times);
            assertEquals("1000011.00",portfolio.summary(a.userId()).cashAssets());
            clean();
        } finally {probe.eventClock.set(null);probe.hook.remove();}
    }

    @ParameterizedTest @ValueSource(ints={1,2})
    void portfolioRefundRollback(int stage)throws Exception {
        long order=create();
        bar("9","9",1,0);
        success();
        var inserted=new AtomicInteger();
        try(var observer=jdbc.getDataSource().getConnection()){
            var before=readBack(observer);
            probe.hook.set((sql,c)->{
                if(sql.startsWith("insert into fund_flow") && inserted.incrementAndGet()==stage)
                    try(var st=c.createStatement()){st.execute("SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='posting'");}
            });
            assertThrows(org.springframework.dao.DataAccessException.class,()->match(order));
            probe.hook.remove();
            assertEquals(stage,inserted.get());
            assertEquals(before,readBack(observer));
        }
        var early=DAY.atTime(14,59,59,999999000);
        probe.eventClock.set(early);
        probe.hook.set((sql,c)->{if(sql.startsWith("insert into trade_execution"))probe.eventClock.set(DAY.atTime(15,0,1));});
        try {match(order);match(order);} finally{probe.hook.remove();probe.eventClock.set(null);}
        assertEquals(List.of(early,early),jdbc.queryForList("SELECT accounting_event_at FROM fund_flow WHERE order_id=? AND flow_type<>'ORDER_FREEZE'",LocalDateTime.class,order));
        assertEquals(early,jdbc.queryForObject("SELECT accounting_event_at FROM trade_execution WHERE order_id=?",LocalDateTime.class,order));
        clean();
    }

    @Test void portfolioParallelSecurities() throws Exception {
        String code="601"+String.format("%03d",ThreadLocalRandom.current().nextInt(1000));
        if(count("security WHERE code='"+code+"'")>0)code="602000";
        jdbc.update("INSERT INTO security(code,name,exchange,board,security_type,listing_status,current_st_status,st_status_date) VALUES (?,'order_fixture','SSE','MAIN','STOCK','LISTED','NORMAL',?)",code,DAY);
        long other=jdbc.queryForObject("SELECT id FROM security WHERE code=?",Long.class,code);
        try {
            long one=create();
            long two=Long.parseLong(orders.submit(a.userId(),a.accountId(),key(),OrderRules.input(""+other,"10",100)).order().orderId());
            bar("9","9",1,0);
            jdbc.update("INSERT INTO security_daily_bar(security_id,trade_date,open_price,high_price,low_price,close_price,volume,amount,trade_status,is_st,adjustment_flag) VALUES(?,?,10,10,10,10,100,1000,1,1,'3')",other,TARGET);
            jdbc.update("UPDATE security_daily_bar SET is_st=0 WHERE security_id=?",other);
            success();
            race(()->match(one),()->match(two));
            var result=portfolio.summary(a.userId());
            assertEquals("PARTIAL",result.valuationStatus());
            assertNull(result.totalAssets());
            assertEquals("1000.0000",result.knownMarketValue());
            jdbc.update("UPDATE security_daily_bar SET adjustment_flag='3',is_st=1 WHERE security_id=?",security);
            assertEquals("999990.0000",portfolio.summary(a.userId()).totalAssets());
            assertEquals(2,portfolio.positions(a.userId(),new com.tradesim.pojo.PortfolioQuery(1,1,null)).page().total());
            clean();
        } finally {cleanupSecurity(other);}
    }

    @Test void portfolioMatchAgainstClose() throws Exception {
        held(100);
        long order=sell(100);
        market(sale,"12","12");
        race(()->match(order),()->assertNotNull(error(()->accountService.closeAccount(a.userId()))));
        assertEquals("ACTIVE",accountStatus(a.accountId()));
        state(order,"FILLED");
        assertEquals("290.0000",portfolio.summary(a.userId()).realizedPnl());
        clean();
    }

    @Test void portfolioDatabaseFailure() throws Exception {
        var cookie=login(a);
        var fired=new AtomicBoolean();
        probe.http.set((sql,c)->{
            if(sql.contains("from portfolio_legacy_sell_cost_watermark")){
                fired.set(true);
                try(var st=c.createStatement()){st.execute("SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='portfolio read'");}
            }
        });
        try{expect(request("/portfolio/summary",cookie,null,null,null),500,1099);}
        finally{probe.http.set(null);}
        assertTrue(fired.get());
        assertEquals("1000000.0000",get("/portfolio/summary",cookie).path("totalAssets").asString());
    }
}
