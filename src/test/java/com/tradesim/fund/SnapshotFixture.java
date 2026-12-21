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
abstract class SnapshotFixture extends OrderFixture {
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
    @Autowired SnapshotLease leases;
    @Autowired SnapshotPublication publication;
    @Autowired PortfolioSnapshotScheduler scheduler;
    @Autowired org.springframework.core.env.Environment testEnvironment;
    @Autowired org.springframework.context.ConfigurableApplicationContext context;
    final Set<Long> accounts=new HashSet<>();
    final Set<Long> stocks=new HashSet<>();
    final Set<LocalDate> runs=new HashSet<>();
    final String history="/portfolio/history?startDate="+DAY+"&endDate="+RELEASE.plusDays(4);
    final String allocation="/portfolio/allocation",summary="/portfolio/summary";
    @Override void at(String t){
        super.at(t);
        probe.eventClock.set(LocalDateTime.ofInstant(time.clock().instant(),OrderRules.ZONE));
        probe.hook.set((sql,c)->{});
    }
    @Override Fixture openFundedAccount(){
        var f=super.openFundedAccount();
        accounts.add(f.accountId());
        jdbc.update("update trade_account set create_time=? where id=?",time.now(),f.accountId());
        jdbc.update("update fund_account set create_time=? where account_id=?",time.now(),f.accountId());
        return f;
    }
    @AfterEach void cleanupSnapshots(){
        probe.eventClock.set(null);
        probe.http.set(null);
        for(long id:accounts){
            jdbc.update("delete from portfolio_snapshot_pointer where account_id=?",id);
            jdbc.update("delete from portfolio_snapshot_batch_item where account_id=?",id);
            jdbc.update("delete from portfolio_snapshot_batch where account_id=? order by id desc",id);
            jdbc.update("delete from position_valuation_snapshot where account_id=?",id);
            jdbc.update("delete from account_asset_snapshot where account_id=? order by id desc",id);
        }
        for(var day:runs)jdbc.update("delete from portfolio_snapshot_run where valuation_date=?",day);
        for(var id:stocks)cleanupSecurity(id);
    }
    JsonNode get(String path,String cookie)throws Exception{
        var r=request(path,cookie,null,null,null);
        var data=expect(r,200,0);
        System.out.println("P4HTTP "+path+" "+r.body());
        return data;
    }
    SnapshotLease.Ticket ticket(LocalDate date){
        runs.add(date);
        var t=leases.claim(date);
        assertNotNull(t);
        return t;
    }
    boolean build(LocalDate date){
        var t=ticket(date);
        try{return publication.rebuild(t,a.accountId());}
        finally{leases.finish(t,"COMPLETE",0);}
    }
    void basis(){
        jdbc.update("update security_daily_bar set adjustment_flag='3' where security_id=?",security);
    }
    void series(){
        held(200);
        market(RELEASE,"10","30");
        market(sale,"11","30");
        market(sale.plusDays(1),"12","30");
        basis();
        assertTrue(build(sale.plusDays(1)));
    }
    void change(LocalDate date,int value){
        jdbc.update("update security_daily_bar set close_price=? where security_id=? and trade_date=?",value,security,date);
    }
}
