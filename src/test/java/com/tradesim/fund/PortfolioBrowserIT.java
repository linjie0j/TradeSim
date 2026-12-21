package com.tradesim.fund;

import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.Import;
import java.nio.file.*;
import java.time.LocalDate;
import java.util.*;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;

@Import(OrderFixture.Config.class)
class PortfolioBrowserIT extends SnapshotFixture {
    final LocalDate end=RELEASE.plusDays(4);
    final List<Long> ids=new ArrayList<>();
    long stock(int i){
        String code="60391"+i;
        jdbc.update("""
            insert into security(code,name,exchange,board,security_type,listing_status,current_st_status,st_status_date)
            values (?,?,'SSE','MAIN','STOCK','LISTED','NORMAL',?)
            """,code,"模拟证券"+(i+1),DAY);
        long id=jdbc.queryForObject("select id from security where exchange='SSE' and code=?",Long.class,code);
        stocks.add(id);
        return id;
    }
    @Override void cleanupSecurity(long id){
        jdbc.update("update security set name='order_fixture' where id=? and name='模拟证券一'",id);
        super.cleanupSecurity(id);
        if(stocks.contains(id))jdbc.update("delete from security where id=? and name like '模拟证券%'",id);
    }
    void quote(long id,LocalDate date,int price){
        jdbc.update("""
            insert into security_daily_bar(security_id,trade_date,open_price,high_price,low_price,close_price,
            volume,amount,trade_status,is_st,adjustment_flag) values(?,?,?,30,5,?,100000,900000,1,0,'3')
            """,id,date,price,price);
    }
    void publish(Fixture f, LocalDate date){
        a=f;
        assertTrue(build(date));
    }
    Object independent(long id){
        return jdbc.queryForMap("""
            select cast(f.available_balance+f.frozen_balance as decimal(20,2)) cashAssets,f.frozen_balance frozenBalance,
            x.mv totalMarketValue,x.cost remainingCost,x.mv-x.cost unrealizedPnl,
            f.available_balance+f.frozen_balance+x.mv totalAssets,
            (select sum(amount) from fund_flow where account_id=f.account_id and flow_type in ('INIT','DEPOSIT','WITHDRAW')) netCapital,
            (select sum(amount-commission-allocated_sell_cost) from trade_execution where side='SELL' and account_id=f.account_id) realizedPnl,
            (select allocated_sell_cost from trade_execution where side='SELL' and account_id=f.account_id order by id desc limit 1) allocatedSellCost,
            (select b.close_price from trade_position p join security_daily_bar b on b.security_id=p.security_id
                where p.account_id=f.account_id and b.trade_date=? order by p.total_quantity*b.close_price desc,p.security_id limit 1) valuationPrice,
            s.total_assets point,s.daily_return dailyReturn,s.cumulative_return cumulativeReturn
            from fund_account f join (select p.account_id,sum(p.total_quantity*b.close_price) mv,sum(p.cost_amount) cost
             from trade_position p join security_daily_bar b on p.security_id=b.security_id where b.trade_date=? group by p.account_id) x
             on f.account_id=x.account_id join portfolio_snapshot_pointer ptr on ptr.account_id=f.account_id
             join portfolio_snapshot_batch_item i on i.batch_id=ptr.active_batch_id and i.valuation_date=?
             join account_asset_snapshot s on s.id=i.snapshot_id where f.account_id=?
            """,end,end,end,id);
    }
    @Test void productionPreview()throws Exception{
        var main=a;
        long first=security;
        jdbc.update("update security set name='模拟证券一' where id=?",first);
        var partial=openFundedAccount();
        var cash=openFundedAccount();
        var closed=openFundedAccount();
        var restart=openFundedAccount();
        var empty=openFundedAccount();
        var unopened=createUser();
        var unfunded=createUser();
        openAccount(unfunded);
        var names=List.of(main.user(),partial.user(),cash.user(),closed.user(),restart.user(),empty.user(),unopened,unfunded);
        for(int i=1;i<=4;i++){
            var date=end.plusDays(i);
            jdbc.update("insert into market_trade_calendar(market_code,calendar_date,is_trading_day) values('CN_A',?,?)",date,i>=3);
            extra.add(date);
        }
        jdbc.update("update market_sync_log set target_end_date=? where id=?",end.plusDays(4),logIds.get(0));
        var start=DAY.minusDays(126);
        for(var d=start;d.isBefore(DAY);d=d.plusDays(1)){
            jdbc.update("insert into market_trade_calendar(market_code,calendar_date,is_trading_day) values('CN_A',?,?)",d,d.getDayOfWeek().getValue()<6);
            extra.add(d);
        }
        jdbc.update("update trade_account set create_time=? where id=?",start.atTime(9,0),main.accountId());
        jdbc.update("update fund_account set create_time=? where account_id=?",start.atTime(9,0),main.accountId());
        jdbc.update("update fund_flow set accounting_event_at=? where account_id=?",start.atTime(9,0),main.accountId());
        ids.add(first);
        for(int i=1;i<=8;i++)ids.add(stock(i));
        for(int i=0;i<9;i++){
            security=ids.get(i);
            a=i<6?main:partial;
            submit(false, i<6?10000:100,"10",key());
            quote(security,TARGET,9);
        }
        security=first;
        a=closed;
        submit(false,200,"10",key());
        fundService.withdraw(restart.userId(),"1000000",key());
        success();
        matching.matchTradeDate(TARGET);
        at("2026-12-12T09:00");
        for(var f:List.of(main,closed))fundService.deposit(f.userId(),"20000",key());
        fundService.deposit(restart.userId(),"5000",key());
        at(RELEASE+"T10:00");
        unlock.releaseDue(RELEASE);
        for(int i=0;i<6;i++){
            a=main;
            security=ids.get(i);
            sell(100);
        }
        a=closed;security=first;sell(100);
        for(int j=0;j<=4;j++){
            var day=RELEASE.plusDays(j);
            if(j==2){
                at(day+"T10:00");
                a=closed;sell(100);
                a=main;
                fundService.withdraw(a.userId(),"10000",key());
            }
            if(j>=3){
                at(day+"T10:00");
                a=main;
                if(j==4)sell(100);
                a=main;submit(false,100,"10",key());
            }
            daily(day,"SUCCESS");
            for(int i=0;i<9;i++){
                if(i==8 && j>=3)continue;
                int price=j==1||j==3?12:j==4?(i==0?9:i==1?8:10+i%4):10;
                quote(ids.get(i),day,price);
            }
            at(day+"T15:05");
            matching.matchTradeDate(day);
            if(j==3)fundService.withdraw(closed.userId(),"1020585",key());
        }
        a=main;
        accountService.closeAccount(closed.userId());
        jdbc.update("update security_daily_bar set trade_status=0 where security_id=? and trade_date>=?",ids.get(6),sale);
        jdbc.update("update security_daily_bar set adjustment_flag=null where security_id=? and trade_date>=?",ids.get(7),end.minusDays(1));
        publish(main,end);
        publish(cash,end);
        publish(closed,end);
        publish(restart,end);
        publish(partial,end.minusDays(1));
        a=main;
        assertEquals(1,count("trade_position where account_id="+a.accountId()+" and frozen_quantity>0 and t1_locked_quantity>0"));
        var audit=new ProcessBuilder(System.getenv("TRADESIM_PYTHON_EXECUTABLE"),"scripts/phase4_audit.py",""+a.accountId())
            .redirectErrorStream(true).redirectOutput(Path.of(System.getenv("P5_DIR"),"audit").toFile()).start();
        assertEquals(0,audit.waitFor());
        var child=new ProcessBuilder("node","scripts/portfolio-browser.mjs",""+port).redirectErrorStream(true).start();
        CompletableFuture.delayedExecutor(300,TimeUnit.SECONDS).execute(()->{if(child.isAlive())child.destroyForcibly();});
        try(var in=child.inputReader(java.nio.charset.StandardCharsets.UTF_8);var out=new java.io.PrintWriter(child.getOutputStream(),true)){
            out.println(JSON.writeValueAsString(Map.of("users",names.stream().map(TestUser::username).toList(),
                "password",PASSWORD,"sql",independent(a.accountId()))));
            for(String line;(line=in.readLine())!=null;){
                if(line.startsWith("TOKEN "))jdbc.update("delete from auth_jwt_revocation where jti=?",UUID.fromString(line.substring(6)).toString());
                else if(line.equals("REVISE")){
                    change(RELEASE,14);
                    publish(main,end);
                    out.println("ok");
                }else if(line.equals("HALT")){
                    for(int i=6;i<=8;i++){
                        if(i==8)quote(ids.get(i),end,10);
                        jdbc.update("update security_daily_bar set trade_status=0,adjustment_flag='3' where security_id=? and trade_date=?",ids.get(i),end);
                    }
                    jdbc.update("update security_daily_bar set trade_status=1,adjustment_flag='3' where security_id=? and trade_date=?",ids.get(7),end);
                    jdbc.update("update security_daily_bar set trade_status=1 where security_id=? and trade_date=?",ids.get(8),end);
                    out.println("ok");
                }else if(line.equals("UNKNOWN")){
                    jdbc.update("update security_daily_bar set adjustment_flag=null where security_id=? and trade_date=?",ids.get(6),end);
                    out.println("ok");
                }else if(line.equals("ALL")){
                    fundService.withdraw(partial.userId(),"997285",key());
                    out.println("ok");
                }else System.out.println(line);
            }
            assertEquals(0,child.waitFor());
        }finally{
            if(child.isAlive())child.destroyForcibly();

        }
    }
}
