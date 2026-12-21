package com.tradesim.fund;

import java.util.concurrent.*;
import java.time.LocalDate;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.Import;
import static org.junit.jupiter.api.Assertions.*;

@Import(OrderFixture.Config.class)
class PortfolioLifecycleIT extends SnapshotFixture {
    @Test void productionLifecycle() throws Exception {
        String name="life"+key().replace("-","").substring(0,9);
        probe.http.set((sql,c)->{});
        var child=new ProcessBuilder("node","scripts/performance/lifecycle.mjs",System.getenv("TS_PLAYWRIGHT"),
                ""+port,""+security,name).redirectErrorStream(true).start();
        CompletableFuture.delayedExecutor(240,TimeUnit.SECONDS).execute(()->{if(child.isAlive())child.destroyForcibly();});
        long owner=0;
        String token=null;
        try(var in=child.inputReader(java.nio.charset.StandardCharsets.UTF_8);
                var out=new java.io.PrintWriter(child.getOutputStream(),true)){
            for(String line;(line=in.readLine())!=null;){
                if(!line.startsWith("STEP ")){System.out.println(line);continue;}
                if(line.startsWith("STEP TOKEN "))token=line.substring(11);
                else switch(line.substring(5)){
                    case "OPEN" -> {
                        owner=jdbc.queryForObject("select t.id from trade_account t join sys_user u on t.user_id=u.id where username=?",Long.class,name);
                        accounts.add(owner);
                        jdbc.update("update trade_account set create_time=? where id=?",DAY.atTime(9,0),owner);
                        jdbc.update("update fund_account set create_time=? where account_id=?",DAY.atTime(9,0),owner);
                    }
                    case "BUY" -> {
                        bar("9","9",1,0);
                        success();
                        matching.matchTradeDate(TARGET);
                    }
                    case "RELEASE" -> {
                        at(RELEASE+"T10:00");
                        unlock.releaseDue(RELEASE);
                        basis();
                        publishFor(owner,TARGET);
                    }
                    case "PARTIAL" -> {
                        market(RELEASE,"10","30");
                        market(sale,"12","30");
                        basis();
                        at(sale+"T15:05");
                        matching.matchTradeDate(sale);
                        at(sale.plusDays(1)+"T10:00");
                        publishFor(owner,sale);
                    }
                    case "EXIT" -> {
                        market(sale.plusDays(1),"12","30");
                        market(sale.plusDays(2),"12","30");
                        basis();
                        at(sale.plusDays(2)+"T15:05");
                        matching.matchTradeDate(sale.plusDays(2));
                        publishFor(owner,sale.plusDays(2));
                    }
                    default -> fail("unknown event");
                }
                out.println("ok");
            }
            assertEquals(0,child.waitFor());
            assertEquals(2,count("trade_execution where account_id="+owner+" and side='SELL'"));
            assertEquals(1,count("trade_account where status='CLOSED' and id="+owner));
        }finally{
            if(child.isAlive())child.destroyForcibly();
            if(token!=null)jdbc.update("delete from auth_jwt_revocation where jti=?",token);
            if(count("sys_user where username='"+name+"'")>0){
                var user=rememberUser(name);
                jdbc.update("delete from user_watchlist_item where user_id=?",user.id());
            }
        }
    }
    void publishFor(long owner,LocalDate date){
        var t=ticket(date);
        try{assertTrue(publication.rebuild(t,owner));}
        finally{leases.finish(t,"COMPLETE",0);}
    }
}