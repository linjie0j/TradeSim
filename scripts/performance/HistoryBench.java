import com.tradesim.TradesimApplication;
import com.tradesim.portfolio.*;
import org.springframework.boot.SpringApplication;
import org.springframework.jdbc.core.JdbcTemplate;
import java.time.LocalDate;

public class HistoryBench {
    public static void main(String[] args)throws Exception {
        var app=new SpringApplication(TradesimApplication.class,PerformanceLab.class);
        try(var context=app.run("--server.address=127.0.0.1","--server.port=11974",
                "--tradesim.orders.expiry-enabled=false","--tradesim.positions.t1-release-enabled=false",
                "--logging.level.root=WARN")){
            var lease=context.getBean(SnapshotLease.class);
            var service=context.getBean(SnapshotPublication.class);
            var db=context.getBean(JdbcTemplate.class);
            var end=LocalDate.of(2026,12,18);
            long owner=3205000000L;
            if(!Boolean.getBoolean("lab.resumeCalendar")){
            for(String stage:new String[]{"initial","repeat","repair","stable"}){
                if(stage.equals("repair")){
                    if(db.update("""
                        insert into security_daily_bar(security_id,trade_date,open_price,high_price,low_price,close_price,
                          volume,amount,trade_status,is_st,adjustment_flag)
                        values (500000,'2026-12-14',0.10,0.10,0.10,0.10,100000,10000,1,0,'3')
                        """)!=1)throw new IllegalStateException();
                }
                var ticket=lease.claim(end);
                if(ticket==null)throw new IllegalStateException("claim");
                try{
                    for(long id=3205000000L;id<=3207000000L;id+=1000000L){
                        long start=System.nanoTime();
                        boolean changed=service.rebuild(ticket,id);
                        if(changed!=(stage.equals("initial")||stage.equals("repair")))throw new IllegalStateException(stage);
                        int count=db.queryForObject("select count(*) from account_asset_snapshot where account_id=?",Integer.class,id);
                        System.out.printf("REPLAY %s %d %.2f %d%n",stage,id,(System.nanoTime()-start)/1e6,count);
                    }
                }finally{lease.finish(ticket,"COMPLETE",0);}
            }
            // Mutate only the synthetic H symbol, outside application transactions.
            int value=11;
            for(String phase:new String[]{"planned","middle","last"}){
                int changed=value++;
                db.update("update security_daily_bar set high_price=0.30,close_price=? where security_id=500000 and trade_date='2026-12-14'",java.math.BigDecimal.valueOf(changed,2));
                var once=new java.util.concurrent.atomic.AtomicBoolean();
                org.springframework.context.ApplicationListener<org.springframework.context.ApplicationEvent> listener=e->{
                    if(e instanceof org.springframework.context.PayloadApplicationEvent<?> payload &&
                            payload.getPayload() instanceof SnapshotPublication.Step s &&
                            s.account()==owner && (phase.equals("planned")?s.stage().equals("planned"):
                            s.stage().equals("committed") && s.day().equals(phase.equals("last")?end:LocalDate.of(2026,12,14))) &&
                            once.compareAndSet(false,true)){
                        db.update("update security_daily_bar set close_price=close_price+0.01 where security_id=500000 and trade_date='2026-12-14'");
                    }
                };
                value++;
                String pointer="select active_batch_id from portfolio_snapshot_pointer where account_id="+owner;
                long old=db.queryForObject(pointer,Long.class);
                var ticket=lease.claim(end);
                context.addApplicationListener(listener);
                try{
                    service.rebuild(ticket,owner);
                    throw new IllegalStateException("unexpected publish");
                }catch(SnapshotPublication.Conflict expected){
                    if(!once.get() || old!=db.queryForObject(pointer,Long.class))throw new IllegalStateException("pointer");
                }finally{
                    context.removeApplicationListener(listener);
                    lease.finish(ticket,"COMPLETE",0);
                }
                ticket=lease.claim(end);
                try{
                    if(!service.rebuild(ticket,owner))throw new IllegalStateException("repair");
                    db.update("""
                        insert into security_daily_bar(security_id,trade_date,open_price,high_price,low_price,close_price,
                         volume,amount,trade_status,is_st,adjustment_flag)
                        values(500000,'2026-12-14',0.10,0.30,0.10,?,100000,10000,1,0,'3')
                        on duplicate key update close_price=values(close_price),adjustment_flag=values(adjustment_flag)
                        """,java.math.BigDecimal.valueOf(changed+1,2));
                    if(service.rebuild(ticket,owner))throw new IllegalStateException("identical upsert");
                    System.out.println("WINDOW "+phase+" conflict, old pointer retained, repair stable");
                }finally{lease.finish(ticket,"COMPLETE",0);}
            }
            db.update("update security_daily_bar set high_price=0.10,close_price=0.10 where security_id=500000 and trade_date='2026-12-14'");
            }
            // Calendar revision beyond other ordinary cohorts' published ranges.
            var day=end.plusDays(2);
            db.update("update market_trade_calendar set is_trading_day=1 where market_code='CN_A' and calendar_date='2026-12-19'");
            var ticket=lease.claim(day);
            try{
                if(!service.rebuild(ticket,owner))throw new IllegalStateException("extend");
                db.update("update market_trade_calendar set is_trading_day=1 where market_code='CN_A' and calendar_date='2026-12-20'");
                if(!service.rebuild(ticket,owner) || service.rebuild(ticket,owner))throw new IllegalStateException("calendar");
                System.out.println("WINDOW calendar revised once");
            }finally{lease.finish(ticket,"COMPLETE",0);}
        }
    }
}