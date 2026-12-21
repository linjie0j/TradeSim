package com.tradesim.portfolio;

import java.time.*;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import lombok.RequiredArgsConstructor;

import static com.tradesim.portfolio.HistoryReplay.*;
import com.tradesim.portfolio.SnapshotLease.Ticket;
import com.tradesim.order.service.OrderTime;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.transaction.annotation.*;

@lombok.extern.slf4j.Slf4j
@Service
@RequiredArgsConstructor
public class SnapshotPublication {
    private final JdbcTemplate db;
    private final SnapshotLease leases;
    private final HistoryReplay replay;
    private final OrderTime clock;
    private final ApplicationEventPublisher events;
    public record Step(String stage,long account,LocalDate day,long batch){}
    public static class Conflict extends RuntimeException {}
    private static void check(boolean ok){if(!ok)throw new Conflict();}
    private static Long basis(Dietz.Point point,long previous){
        return point.daily()!=null || point.dailyReason()!=null ? previous : null;
    }
    private record Batch(long id,long account,long parent,Ticket ticket,Plan plan){}
    private long parent(long account){
        return db.queryForObject("select coalesce(max(active_batch_id),0) from portfolio_snapshot_pointer where account_id=?",Long.class,account);
    }
    private void lock(long account,long expected,Ticket t){
        db.queryForObject("select id from trade_account where id=? for update",Long.class,account);
        leases.guard(t);
        check(parent(account)==expected);
    }
    @Transactional(propagation=Propagation.NEVER)
    public boolean rebuild(Ticket t,long account){
        leases.tx(()->{replay.barrier(account,t.day());return null;});
        long parent=parent(account);
        if(parent!=0 && db.queryForObject("select end_date from portfolio_snapshot_batch where id=?",LocalDate.class,parent).isAfter(t.day()))
            return false;
        Runnable pulse=()->leases.renew(t);
        var plan=replay.walk(account,t.day(),d->{},pulse);
        if(plan==null)return false;
        if(parent!=0 && db.queryForObject("select input_digest from portfolio_snapshot_batch where id=?",String.class,parent).equals(plan.digest()))
            return false;
        events.publishEvent(new Step("planned",account,t.day(),parent));
        var batch=leases.tx(()->{
            lock(account,parent,t);
            db.update("""
                insert into portfolio_snapshot_batch(account_id,parent_batch_id,run_id,fencing_token,start_date,end_date,
                    input_digest,calculation_version,expected_count) values(?,nullif(?,0),?,?,?,?,?,?,?)
                on duplicate key update run_id=?,fencing_token=?
                """,account,parent,t.id(),t.token(),plan.first(),plan.last(),plan.digest(),VERSION,plan.count(),t.id(),t.token());
            long id=db.queryForObject("""
                select id from portfolio_snapshot_batch where account_id=? and parent_key=? and input_digest=? and status='BUILDING'
                """,Long.class,account,parent,plan.digest());
            return new Batch(id,account,parent,t,plan);
        });
        long[] previous={0};
        var built=replay.walk(account,t.day(),d->{
            previous[0]=leases.tx(()->candidate(batch,d,previous[0]));
            events.publishEvent(new Step("committed",account,d.point().day(),batch.id));
        },pulse);
        check(plan.equals(built));
        previous[0]=0;
        var verified=replay.walk(account,t.day(),d->{
            long id=item(batch.id,d);
            check(id!=0);
            verify(id,d,previous[0]);
            previous[0]=id;
        },pulse);
        check(plan.equals(verified));
        leases.tx(()->{publish(batch);return null;});
        log.info("snapshot published batch={} task={} token={} dates={} through={}",batch.id,t.id(),t.token(),plan.count(),plan.last());
        events.publishEvent(new Step("published",account,t.day(),batch.id));
        return true;
    }
    private long item(long batch,Day d){
        if(batch==0)return 0;
        return db.queryForObject("""
            select coalesce(max(snapshot_id),0) from portfolio_snapshot_batch_item
            where batch_id=? and valuation_date=? and day_digest=?
            """,Long.class,batch,d.point().day(),d.digest());
    }
    private static final String OWN=" where id=? and run_id=? and fencing_token=? and status='BUILDING'";
    private long candidate(Batch b,Day d,long previous){
        var t=b.ticket;
        lock(b.account,b.parent,t);
        check(!db.queryForList("select id from portfolio_snapshot_batch"+OWN+" for update",b.id,t.id(),t.token()).isEmpty());
        long existing=item(b.id,d);
        if(existing!=0)return existing;
        long id=item(b.parent,d);
        if(id==0)id=insert(b,d,previous);
        db.update("insert into portfolio_snapshot_batch_item(batch_id,account_id,valuation_date,snapshot_id,day_digest) values(?,?,?,?,?)",
                b.id,b.account,d.point().day(),id,d.digest());
        check(db.update("update portfolio_snapshot_batch set completed_count=completed_count+1"+OWN,b.id,t.id(),t.token())==1);
        leases.guard(t);
        return id;
    }
    private long insert(Batch b,Day d,long previous){
        var p=d.point();
        var date=p.day();
        var prev=db.queryForList("""
            select id,revision from account_asset_snapshot where account_id=? and valuation_date=? order by revision desc limit 1
            """,b.account,date);
        var cash=d.available().add(d.frozen());
        var mv=p.assets()==null?null:d.known();
        var floating=mv==null?null:mv.subtract(d.cost());
        db.update("""
            insert into account_asset_snapshot(account_id,valuation_date,revision,supersedes_snapshot_id,basis_snapshot_id,
             valuation_status,is_current,available_balance,frozen_balance,cash_assets,total_market_value,known_market_value,
             total_assets,remaining_cost,realized_pnl,unrealized_pnl,total_pnl,net_capital,external_cash_flow,weighted_cash_flow,
             daily_return,cumulative_return,daily_return_reason,cumulative_return_reason,return_start_date,
             position_count,unpriced_position_count,valuation_cutoff_at,
             calculated_at,calculation_version,revision_reason,daily_estimated,cumulative_estimated)
             values(?,?,?,?,?,?,0,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)
            """,b.account,date,prev.isEmpty()?1:1+((Number)prev.get(0).get("revision")).intValue(),
                prev.isEmpty()?null:prev.get(0).get("id"),
                basis(p,previous),d.status(),
                d.available(),d.frozen(),cash,mv,d.known(),p.assets(),d.cost(),d.realized(),floating,
                floating==null?null:d.realized().add(floating),d.net(),d.flow(),d.weighted(),p.daily(),p.cumulative(),
                p.dailyReason(),p.cumulativeReason(),p.start(),d.positions().size(),d.missing(),
                date.atTime(15,0),clock.now(),VERSION,
                prev.isEmpty()?null:"INPUT_OR_CHAIN_CHANGED "+d.digest(),p.dailyEstimated(),p.cumulativeEstimated());
        long id=db.queryForObject("select last_insert_id()",Long.class);
        events.publishEvent(new Step("summary",b.account,date,b.id));
        var sync=new HashMap<LocalDate,Long>();
        if(!d.positions().isEmpty())db.query("""
            select c.calendar_date,(select l.id from market_sync_log l where l.task_type='DAILY_BAR'
                and c.calendar_date between l.target_start_date and l.target_end_date
                order by l.started_at desc,l.id desc limit 1)
            from market_trade_calendar c where c.market_code='CN_A' and c.is_trading_day=1
                and c.calendar_date<=? order by c.calendar_date desc limit 21
            """,(org.springframework.jdbc.core.RowCallbackHandler)r->sync.put(r.getObject(1,LocalDate.class),r.getLong(2)),date);
        if(!d.positions().isEmpty())db.batchUpdate("""
            insert into position_valuation_snapshot(snapshot_id,account_id,security_id,total_quantity,remaining_cost,
             valuation_status,valuation_reason,valuation_price,price_date,price_lag_sessions,price_source,
             adjustment_flag,price_basis,market_value,unrealized_pnl,market_sync_log_id) values(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)
            """,d.positions(),256,(s,row)->{
                var quote=row.quote();
                var bar=quote.bar();
                var value=quote.value(row.lot().quantity());
                Object[] fields={id,b.account,row.security(),row.lot().quantity(),row.lot().cost(),quote.status(),quote.reason(),
                        bar==null?null:bar.price(),bar==null?null:bar.day(),bar==null?null:quote.lag(),
                        bar==null?null:bar.source(),bar==null?null:bar.flag(),bar==null?"UNKNOWN":"UNADJUSTED",
                        value,value==null?null:value.subtract(row.lot().cost()),bar==null?null:sync.get(bar.day())};
                for(int i=0;i<fields.length;i++)s.setObject(i+1,fields[i]);
            });
        events.publishEvent(new Step("detail",b.account,date,b.id));
        return id;
    }
    private void verify(long id,Day d,long previous){
        var p=d.point();
        check(db.queryForObject("""
            select count(*) from account_asset_snapshot where id=? and valuation_status=? and position_count=?
            and unpriced_position_count=? and available_balance=? and frozen_balance=? and net_capital=?
            and realized_pnl=? and remaining_cost=? and known_market_value=? and total_assets<=>?
            and daily_return<=>? and cumulative_return<=>? and return_start_date<=>? and basis_snapshot_id<=>?
            and daily_return_reason<=>? and cumulative_return_reason<=>?
            and daily_estimated=? and cumulative_estimated=? and external_cash_flow=? and weighted_cash_flow<=>?
            """,Integer.class,id,d.status(),d.positions().size(),d.missing(),d.available(),d.frozen(),d.net(),d.realized(),
                d.cost(),d.known(),p.assets(),p.daily(),p.cumulative(),p.start(),basis(p,previous),
                p.dailyReason(),p.cumulativeReason(),
                p.dailyEstimated(),p.cumulativeEstimated(),d.flow(),d.weighted())==1);
        var rows=db.query("""
            select * from position_valuation_snapshot where snapshot_id=? order by security_id
            """,(r,i)->{
                var detail=d.positions().get(i);
                var q=detail.quote();
                var bar=q.bar();
                check(r.getLong("security_id")==detail.security() && r.getLong("total_quantity")==detail.lot().quantity()
                        && r.getBigDecimal("remaining_cost").compareTo(detail.lot().cost())==0
                        && r.getString("valuation_status").equals(q.status()) && Objects.equals(r.getString("valuation_reason"),q.reason())
                        && (bar==null || (bar.price().compareTo(r.getBigDecimal("valuation_price"))==0 &&
                        bar.day().equals(r.getObject("price_date",LocalDate.class)) && q.lag()==r.getInt("price_lag_sessions") &&
                        bar.source().equals(r.getString("price_source")) && bar.flag().equals(r.getString("adjustment_flag")))));
                return i;
            },id);
        check(rows.size()==d.positions().size());
    }
    private void publish(Batch b){
        var t=b.ticket;
        lock(b.account,b.parent,t);
        check(db.update("""
            update portfolio_snapshot_batch set status='PUBLISHED',published_at=?
            """+OWN+" "+"""
            and completed_count=expected_count and expected_count=(select count(*) from portfolio_snapshot_batch_item where batch_id=?)
            """,clock.now(),b.id,t.id(),t.token(),b.id)==1);
        if(b.parent==0)check(db.update("insert into portfolio_snapshot_pointer(account_id,active_batch_id,version) values(?,?,1)",b.account,b.id)==1);
        else check(db.update("""
            update portfolio_snapshot_pointer set active_batch_id=?,version=version+1 where account_id=? and active_batch_id=?
            """,b.id,b.account,b.parent)==1);
        events.publishEvent(new Step("pointer",b.account,t.day(),b.id));
        leases.guard(t);
    }
}
