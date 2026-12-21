package com.tradesim.portfolio;

import java.time.*;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import lombok.RequiredArgsConstructor;

import com.tradesim.order.service.OrderTime;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.context.event.EventListener;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import lombok.extern.slf4j.Slf4j;

@Service
@Slf4j
@RequiredArgsConstructor
public class PortfolioSnapshotScheduler {
    private final SnapshotLease leases;
    private final SnapshotPublication publication;
    private final JdbcTemplate db;
    private final OrderTime clock;
    @Value("${tradesim.snapshot.enabled:false}") boolean enabled;
    @Value("${tradesim.snapshot.page-size:100}") int size;
    @Value("${tradesim.snapshot.pages:10}") int pages;
    @Value("${tradesim.snapshot.wait-hours:36}") int waitHours;

    @EventListener(ApplicationReadyEvent.class)
    public void ready(){if(enabled)discover();}
    @Scheduled(cron="${tradesim.snapshot.cron:0 */15 * * * *}",zone="Asia/Shanghai")
    public void discover(){
        if(!enabled)return;
        var now=clock.now();
        var last=db.queryForObject("""
            select max(calendar_date) from market_trade_calendar where market_code='CN_A' and is_trading_day=1 and calendar_date<=?
            """,LocalDate.class,now.toLocalTime().isAfter(LocalTime.of(15,0))?now.toLocalDate():now.toLocalDate().minusDays(1));
        if(last==null)return;
        // A newer run covers the entire eligible prefix. Resume an interrupted cursor before starting a fresh sweep.
        var pending=db.queryForList("""
            select valuation_date from portfolio_snapshot_run where valuation_date<? and
            (cursor_account_id>0 or status='RUNNING') and (lease_owner is null or lease_expires_at<=now(6))
            order by valuation_date limit 1
            """,LocalDate.class,last);
        pending.forEach(this::scan);
        scan(last);
    }
    public void scan(LocalDate day){
        var t=leases.claim(day);
        if(t==null)return;
        long start=System.nanoTime(),cursor=t.cursor();
        int ok=0,fail=0,wait=0,skip=0;
        boolean done=false;
        try{
            for(int i=0;i<pages && !done;i++){
                leases.renew(t);
                var ids=db.queryForList("select id from trade_account where id>? order by id limit ?",Long.class,cursor,size);
                int a=0,b=0,c=0,d=0;
                String error=null;
                for(long account:ids){
                    try{
                        if(publication.rebuild(t,account))a++;else d++;
                    }catch(SnapshotLease.Lost lost){throw lost;}
                    catch(HistoryReplay.Waiting w){
                        error=w.getMessage();
                        if(clock.now().isAfter(day.atTime(15,0).plusHours(waitHours))){
                            log.warn("snapshot timeout task={} account={} reason={}",t.id(),account,error);
                            b++;
                        }else c++;
                    }catch(RuntimeException ex){
                        error=ex.getClass().getSimpleName();
                        log.warn("snapshot failed task={} account={} type={}",t.id(),account,error);
                        b++;
                    }
                    cursor=account;
                }
                leases.progress(t,cursor,a,b,c,d,error);
                ok+=a;fail+=b;wait+=c;skip+=d;
                done=ids.size()<size;
            }
            leases.finish(t,!done?"READY":"COMPLETE",done?0:cursor);
        }catch(SnapshotLease.Lost lost){
            log.warn("lost snapshot lease task={} token={}",t.id(),t.token());
        }finally{
            log.info("snapshot task={} day={} owner={} token={} processed={} succeeded={} failed={} waiting={} skipped={} retry={} cursor={} durationMs={}",
                    t.id(),day,t.owner(),t.token(),ok+fail+wait+skip,ok,fail,wait,skip,t.attempts()-1,cursor,(System.nanoTime()-start)/1000000);
        }
    }
}
