package com.tradesim.fund;

import com.tradesim.position.service.T1ReleaseService;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.TestFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import java.nio.file.*;
import java.time.LocalDate;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import static java.util.concurrent.TimeUnit.SECONDS;
import static org.junit.jupiter.api.Assertions.*;

@Import({OrderFixture.Config.class, com.tradesim.user.auth.ExpiryFixture.class})
class Phase6Test extends OrderFixture {
    @Autowired T1ReleaseService unlock;
    @Autowired com.tradesim.user.auth.ExpiryFixture expiry;

    @TestFactory List<DynamicTest> browser() {
        if (System.getenv("TS_PLAYWRIGHT")==null) return List.of();
        return List.of(DynamicTest.dynamicTest("Chrome trading", this::runBrowser));
    }

    void settle(LocalDate date,String price) {
        at(date+"T15:05");
        jdbc.update("""
            INSERT INTO security_daily_bar(security_id,trade_date,open_price,high_price,low_price,close_price,
            volume,amount,trade_status,is_st) VALUES(?,?,?,?,?,?,10000,100000,1,0)
            """,security,date,price,price,price,price);
        jdbc.update("UPDATE market_sync_log SET target_start_date=?,target_end_date=? WHERE id=?",date,date,log("SUCCESS"));
        matching.matchTradeDate(date);
    }

    void verify(String side,String uuid) {
        UUID.fromString(uuid);
        assertEquals(1,count("trade_order WHERE status='PENDING' AND side='"+side+"' AND request_id='"+uuid+"'"));
        if (side.equals("BUY")) {
            assertEquals(1,count("fund_account WHERE available_balance=998995 AND frozen_balance=1005"));
        } else {
            assertEquals(1,count("trade_position WHERE frozen_quantity=100 AND available_quantity=0"));
            assertEquals(1,count("fund_account WHERE available_balance=999095 AND frozen_balance=0"));
        }
        System.out.println("P6 COMMITTED "+side+" "+uuid);
    }

    void audit(String name) throws Exception {
        var hits=new ArrayList<Integer>();
        for(String script:List.of("position","trade")){
            for(String sql:Files.readString(Path.of("sql/v0.9.0-"+script+"-reconcile.sql")).split(";"))
                if(!sql.isBlank()) hits.add(jdbc.queryForList(sql).size());
        }
        System.out.printf("P6 accounts=%d orders=%d buys=%d sells=%d positions=%d flows=%d releases=%d hits=%s%n",
            count("trade_account"),count("trade_order"),count("trade_execution WHERE side='BUY'"),
            count("trade_execution WHERE side='SELL'"),count("trade_position"),count("fund_flow"),
            count("position_t1_release"),hits);
        assertEquals(Collections.nCopies(9,0),hits);
        assertEquals(8,count("trade_order"));
        assertEquals(2,count("position_t1_release WHERE status='RELEASED'"));
        assertEquals(2,count("trade_position"));
        assertEquals(1,count("fund_flow WHERE flow_type='ORDER_UNFREEZE' AND amount=100"));
        assertEquals(0,count("trade_position WHERE total_quantity<>0 OR cost_amount<>0"));
        assertEquals(0,count("trade_order WHERE status='PENDING'"));
        assertEquals(1,count("trade_account a JOIN sys_user u ON u.id=a.user_id JOIN fund_account f ON f.account_id=a.id WHERE u.username='"+name+"' AND a.status='CLOSED' AND f.available_balance=0 AND f.frozen_balance=0"));
        assertEquals(1,count("fund_flow WHERE flow_type='SELL_SETTLEMENT' AND amount=1195"));
        assertEquals(1,count("fund_flow WHERE flow_type='SELL_SETTLEMENT' AND amount=0.01"));
        assertEquals(1,count("fund_flow WHERE flow_type='BUY_SETTLEMENT' AND settlement_amount=905"));
        assertEquals(3,count("trade_execution WHERE side='SELL'"));
        assertEquals(2,count("trade_execution WHERE side='BUY'"));
        assertEquals(1,count("trade_order WHERE status='EXPIRED'"));
        assertEquals(2,count("trade_order WHERE status='CANCELED'"));
    }

    void runBrowser() throws Exception {
        String name="p6"+key().replace("-","").substring(0,10);
        var days=new ArrayList<LocalDate>();
        var tokens=new ArrayList<String>();
        Process child=null;
        try {
            for(int i=1;i<=11;i++){
                LocalDate d=RELEASE.plusDays(i);
                jdbc.update("INSERT INTO market_trade_calendar(market_code,calendar_date,is_trading_day) VALUES('CN_A',?,?)",d,i==5||i==6?0:1);
                days.add(d);
            }
            jdbc.update("UPDATE market_sync_log SET task_type='TRADE_CALENDAR',target_start_date=?,target_end_date=? WHERE id=?",
                    DAY,days.get(10),log("SUCCESS"));
            jdbc.update("""
                INSERT INTO security(code,name,exchange,board,security_type,listing_status,current_st_status,st_status_date)
                VALUES ('688976','order_fixture','SSE','STAR','STOCK','LISTED','NORMAL',?)
                """,DAY);
            long star=jdbc.queryForObject("SELECT id FROM security WHERE code='688976' AND exchange='SSE'",Long.class);
            try {
                var process=new ProcessBuilder("node","scripts/phase6-browser.mjs",System.getenv("TS_PLAYWRIGHT"),
                    ""+port,""+security,name,""+star).redirectErrorStream(true).start();
                child=process;
                CompletableFuture.delayedExecutor(300,SECONDS).execute(()->{if(process.isAlive())process.destroyForcibly();});
                boolean done=false;
                try(var in=child.inputReader(java.nio.charset.StandardCharsets.UTF_8);
                    var out=new java.io.PrintWriter(child.getOutputStream(),true)){
                    for(String line;(line=in.readLine())!=null;){
                        if(!line.startsWith("STEP ")){
                            System.out.println(line);
                            if(line.startsWith("CHROME6 PASS"))done=true;
                            continue;
                        }
                        var args=line.split(" ");
                        switch(args[1]){
                            case "EXPIRE" -> expiry.expire();
                            case "TOKEN" -> tokens.add(UUID.fromString(args[2]).toString());
                            case "BUY","SELL" -> verify(args[1],args[2]);
                            case "BUY_FILL" -> {
                                settle(TARGET,"9");
                                assertEquals(1,count("trade_position WHERE t1_locked_quantity=100"));
                            }
                            case "UNLOCK" -> {
                                at(RELEASE+"T10:00");
                                unlock.releaseDue(RELEASE);
                            }
                            case "CUTOFF" -> at(days.get(0)+"T15:00");
                            case "MISS" -> {
                                settle(days.get(0),"9");
                                at(days.get(1)+"T10:00");
                            }
                            case "SELL_FILL" -> {
                                settle(days.get(2),"12");
                                assertEquals(1,count("fund_account WHERE available_balance=1000290"));
                                at(days.get(3)+"T10:00");
                            }
                            case "STAR_BUY","STAR_SELL","TAIL" -> {
                                long main=security;
                                try {
                                    security=star;
                                    // Separate symbol, same global calendar. Match only after its bar is present.
                                    if(args[1].equals("STAR_BUY")){
                                        settle(days.get(6),"9");
                                        at(days.get(7)+"T10:00");
                                        unlock.releaseDue(days.get(7));
                                    } else if(args[1].equals("STAR_SELL")){
                                        settle(days.get(8),"10");
                                        at(days.get(9)+"T10:00");
                                        assertEquals(1,count("trade_position WHERE total_quantity=1 AND cost_amount=9.0249"));
                                    } else settle(days.get(10),"5.01");
                                } finally { security=main; }
                            }
                            default -> fail(line);
                        }
                        out.println("ok");
                    }
                }
                assertEquals(0,child.waitFor());
                assertTrue(done);
                audit(name);
            } finally {
                if(child!=null && child.isAlive())child.destroyForcibly();
                cleanupSecurity(star);
            }
        } finally {
            for(var token:tokens)jdbc.update("DELETE FROM auth_jwt_revocation WHERE jti=?",token);
            for(String n:List.of(name,name+"b"))
                if(jdbc.queryForObject("SELECT COUNT(*) FROM sys_user WHERE BINARY username=?",Integer.class,n)>0)rememberUser(n);
            for(var d:days)jdbc.update("DELETE FROM market_trade_calendar WHERE market_code='CN_A' AND calendar_date=?",d);
        }
    }
}
