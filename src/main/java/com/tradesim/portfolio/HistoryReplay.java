package com.tradesim.portfolio;

import java.math.*;
import java.time.*;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import lombok.RequiredArgsConstructor;
import static java.math.BigDecimal.*;
import static java.math.RoundingMode.HALF_UP;
import static com.tradesim.portfolio.PortfolioMapper.*;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.function.Consumer;
import com.tradesim.order.service.OrderTime;
import com.tradesim.fund.mapper.FundFlowMapper;

@Service
@RequiredArgsConstructor
class HistoryReplay {
    static final String VERSION="dietz-2";
    private final JdbcTemplate db;
    private final PortfolioMapper market;
    private final FundFlowMapper events;
    private final OrderTime clock;

    record Detail(long security,CostReplay.Lot lot,Valuation.Quote quote) {}
    record Day(Dietz.Point point, BigDecimal available, BigDecimal frozen, BigDecimal net, BigDecimal realized,
               BigDecimal cost, BigDecimal known, String status, int missing, List<Detail> positions,
               BigDecimal flow, BigDecimal weighted, boolean contiguous, String digest) {}
    record Plan(LocalDate first,LocalDate last,int count,String digest) {}
    static class Waiting extends RuntimeException {
        Waiting(String message){super(message);}
    }
    static void require(boolean ok){
        if(!ok) throw new IllegalStateException("LEDGER_INCONSISTENT");
    }
    static String hash(Object... values){
        try {
            var md=MessageDigest.getInstance("SHA-256");
            for(Object value:values){
                md.update(String.valueOf(value).getBytes(StandardCharsets.UTF_8));
                md.update((byte)0);
            }
            return HexFormat.of().formatHex(md.digest());
        } catch(java.security.NoSuchAlgorithmException ex){throw new IllegalStateException(ex);}
    }
    void barrier(long account,LocalDate date){
        db.queryForObject("select id from trade_account where id=? for update",Long.class,account);
        if(!events.eventTime().isAfter(date.atTime(15,0)) || !clock.now().isAfter(date.atTime(15,0)))
            throw new Waiting("BEFORE_CUTOFF");
    }
    private record Event(long id,String type,LocalDateTime time,boolean legacy,BigDecimal amount,BigDecimal settlement,
                         BigDecimal before,BigDecimal after,BigDecimal held,BigDecimal frozen,Long order,Fill fill) {}
    private Event event(ResultSet r,int i) throws SQLException {
        LocalDateTime at=r.getObject("event_at",LocalDateTime.class);
        boolean legacy=r.getBoolean("legacy");
        Fill fill=null;
        if(r.getObject("execution_id")!=null){
            fill=new Fill(r.getLong("execution_id"),r.getLong("security_id"),r.getString("side"),r.getLong("quantity"),
                    r.getBigDecimal("gross"),r.getBigDecimal("commission"),r.getBigDecimal("allocated_sell_cost"));
            var executed=r.getObject("execution_at",LocalDateTime.class);
            require(legacy==r.getBoolean("old_fill") && (legacy?
                    executed.toLocalDate().equals(at.toLocalDate()) && executed.toLocalTime().isBefore(LocalTime.of(15,0))==
                    at.toLocalTime().isBefore(LocalTime.of(15,0)) && !executed.toLocalTime().equals(LocalTime.of(15,0)):
                    at.equals(executed)));
        }
        return new Event(r.getLong("id"),r.getString("flow_type"),at,legacy,r.getBigDecimal("amount"),
                r.getBigDecimal("settlement_amount"),r.getBigDecimal("balance_before"),r.getBigDecimal("balance_after"),
                r.getBigDecimal("frozen_before"),r.getBigDecimal("frozen_after"),r.getObject("order_id",Long.class),fill);
    }
    static final String PAGE="""
        select f.*,coalesce(f.accounting_event_at,f.create_time) event_at,f.accounting_event_at is null legacy,
          e.security_id,e.side,e.quantity,e.amount gross,e.commission,e.allocated_sell_cost,
          coalesce(e.accounting_event_at,e.confirmed_at) execution_at,e.accounting_event_at is null old_fill
        from fund_flow f left join trade_execution e on e.account_id=f.account_id and e.id=f.execution_id
        where f.account_id=? and f.id>? and f.id<=? order by f.id limit 512
        """;
    private class Ledger {
        final long account,watermark,max;
        final CostReplay costs=new CostReplay();
        final Queue<Event> page=new ArrayDeque<>();
        BigDecimal available=ZERO,frozen=ZERO,net=ZERO;
        LocalDateTime last=LocalDateTime.MIN;
        String digest;
        long cursor;
        final Runnable pulse;
        Ledger(long account,Runnable pulse){
            this.pulse=pulse;
            this.account=account;
            watermark=market.watermark();
            max=db.queryForObject("select coalesce(max(id),0) from fund_flow where account_id=?",Long.class,account);
            digest=hash(VERSION,account,watermark);
        }
        Event peek(){
            if(page.isEmpty() && cursor<max){
                if(cursor!=0)pulse.run();
                page.addAll(db.query(PAGE,HistoryReplay.this::event,account,cursor,max));
                require(!page.isEmpty());
            }
            return page.peek();
        }
        void advance(LocalDate day,Dietz period){
            while(peek()!=null && !peek().time.isAfter(day.atTime(15,0))){
                Event f=page.remove();
                require(!f.time.isBefore(last) && (!f.legacy || !f.time.toLocalTime().equals(LocalTime.of(15,0))));
                require((cursor==0)==f.type.equals("INIT") && f.before.compareTo(available)==0 &&
                        f.held.compareTo(frozen)==0 && f.after.compareTo(available.add(f.amount))==0 &&
                        f.after.signum()>=0 && f.frozen.signum()>=0);
                BigDecimal delta=f.after.add(f.frozen).subtract(available).subtract(frozen);
                require((f.fill!=null)==f.type.endsWith("_SETTLEMENT"));
                switch(f.type){
                    case "INIT","DEPOSIT","WITHDRAW" -> {
                        require(delta.compareTo(f.amount)==0 && ("WITHDRAW".equals(f.type)?delta.signum()<0:delta.signum()>0));
                        net=net.add(delta);
                        period.add(f.time,delta);
                    }
                    case "ORDER_FREEZE","ORDER_UNFREEZE" -> require(delta.signum()==0);
                    case "BUY_SETTLEMENT","SELL_SETTLEMENT" -> {
                        var x=f.fill;
                        boolean buy=x.side().equals("BUY");
                        var total=buy?x.amount().add(x.commission()):x.amount().subtract(x.commission());
                        require(f.type.equals(x.side()+"_SETTLEMENT") && total.compareTo(f.settlement)==0 &&
                                delta.compareTo(buy?total.negate():total)==0);
                        costs.post(x,watermark,Set.of());
                    }
                    default -> throw new IllegalStateException("UNKNOWN_FLOW");
                }
                available=f.after;
                frozen=f.frozen;
                cursor=f.id;
                last=f.time;
                digest=hash(digest,f);
            }
        }
    }

    Plan walk(long account,LocalDate end,Consumer<Day> sink,Runnable pulse){
        Ledger ledger=new Ledger(account,pulse);
        var cutoff=end.atTime(15,0);
        if(ledger.peek()==null)return null;
        if(ledger.peek().time.isAfter(cutoff)){
            require(db.queryForObject("select count(*) from fund_flow where account_id=? and coalesce(accounting_event_at,create_time)<=?",
                    Long.class,account,cutoff)==0);
            return null;
        }
        require(db.queryForObject("""
            select count(*) from trade_execution e left join fund_flow f on f.account_id=e.account_id and f.execution_id=e.id
            where e.account_id=? and coalesce(e.accounting_event_at,e.confirmed_at)<=? and f.id is null
            """,Long.class,account,cutoff)==0);
        var close=db.queryForObject("select close_time from trade_account where id=?",LocalDateTime.class,account);
        var from=ledger.peek().time.toLocalDate();
        if(ledger.peek().time.isAfter(from.atTime(15,0)))from=from.plusDays(1);
        LocalDate first=null,last=null;
        Dietz.Point prior=null;
        String chain=hash(account,VERSION);
        int count=0;
        boolean contiguous=true;
        for(var start=from;!start.isAfter(end);start=start.plusDays(90)){
            pulse.run();
            var until=start.plusDays(89).isAfter(end)?end:start.plusDays(89);
            var calendar=new TreeMap<LocalDate,Integer>();
            // Bind the window to this block and this pass only. Verification reads fresh input.
            List<Session> window=null;
            db.query("select calendar_date,is_trading_day from market_trade_calendar where market_code='CN_A' and calendar_date between ? and ?",
                    (org.springframework.jdbc.core.RowCallbackHandler)r->calendar.put(r.getObject(1,LocalDate.class),r.getInt(2)),start,until);
            for(var day=start;!day.isAfter(until);day=day.plusDays(1)){
                if(close!=null && !day.atTime(15,0).isBefore(close))break;
                Integer trading=calendar.get(day);
                chain=hash(chain,day,trading);
                if(trading==null){contiguous=false;continue;}
                if(trading==0)continue;
                var period=new Dietz(prior,day);
                ledger.advance(day,period);
                if(count%10==9)pulse.run();
                if (window==null && !ledger.costs.lots().isEmpty()) {
                    // At most 89 later dates plus the original 120-row lookback.
                    window=market.calendarWindow(until,209);
                }
                var row=value(day,ledger,period,contiguous,chain,window);
                if(first==null)first=day;
                last=day;
                prior=row.point;
                chain=row.digest;
                sink.accept(row);
                count++;
                contiguous=true;
            }
        }
        // Inspect the remaining tail too: a post-cutoff row must not hide a backdated posting.
        while(ledger.peek()!=null){
            var f=ledger.page.remove();
            require(!f.time.isBefore(ledger.last) && f.time.isAfter(last==null?LocalDateTime.MIN:last.atTime(15,0)));
            ledger.last=f.time;
            ledger.cursor=f.id;
        }
        if(!contiguous && close==null)throw new Waiting("CALENDAR_GAP");
        return count==0?null:new Plan(first,last,count,chain);
    }

    private Day value(LocalDate date,Ledger l,Dietz period,boolean contiguous,String chain,List<Session> window){
        var positions=new ArrayList<Detail>();
        var lots=new TreeMap<>(l.costs.lots());
        var known=ZERO;
        var cost=ZERO;
        int missing=0;
        boolean estimated=false;
        String evidence=hash(chain,l.digest);
        if(!lots.isEmpty()){
            int offset=0;
            while(offset<window.size() && window.get(offset).day().isAfter(date)) offset++;
            var sessions=window.subList(offset,Math.min(window.size(),offset+120));
            if(sessions.isEmpty() || !sessions.get(0).day().equals(date) || !"SUCCESS".equals(sessions.get(0).status()))
                throw new Waiting("SYNC_INCOMPLETE");
            var valuation=new Valuation(date.atTime(15,0),sessions);
            var listing=new HashMap<Long,String>();
            var bars=new ArrayList<Bar>();
            var ids=new ArrayList<>(lots.keySet());
            for(int i=0;i<ids.size();i+=256){
                var group=ids.subList(i,Math.min(i+256,ids.size()));
                var args=new ArrayList<Object>(List.of(date,date,valuation.first(),date));
                args.addAll(group);
                db.query("""
                    select s.id,case when s.delist_date<=? then 'DELISTED' when s.list_date>?
                      or (s.listing_status='DELISTED' and s.delist_date is null) then 'UNKNOWN' else 'LISTED' end,
                      b.trade_date,b.close_price,b.trade_status,b.adjustment_flag,b.data_source
                    from security s left join security_daily_bar b on s.id=b.security_id and b.trade_date between ? and ?
                    where s.id in (""" +String.join(",",Collections.nCopies(group.size(),"?"))+") order by s.id,b.trade_date",
                    (org.springframework.jdbc.core.RowCallbackHandler)r->{
                        long id=r.getLong(1);
                        listing.put(id,r.getString(2));
                        if(r.getObject(3)!=null)bars.add(new Bar(id,r.getObject(3,LocalDate.class),r.getBigDecimal(4),
                                r.getInt(5),r.getString(6),r.getString(7)));
                    },args.toArray());
            }
            bars.forEach(valuation::add);
            evidence=hash(evidence,sessions.stream().filter(s->!s.day().isBefore(valuation.first())).toList(),bars);
            for(var entry:lots.entrySet()){
                long id=entry.getKey();
                var lot=entry.getValue();
                var state=listing.get(id);
                require(state!=null);
                var q="UNKNOWN".equals(state)?new Valuation.Quote("UNAVAILABLE","INVALID_BAR",null,0):
                        valuation.price(new Holding(0,id,null,null,state,lot.quantity(),0,0,0,lot.cost()));
                if(q.bar()==null)missing++;
                else known=known.add(q.value(lot.quantity()));
                estimated|=q.lag()>0;
                cost=cost.add(lot.cost());
                positions.add(new Detail(id,lot,q));
            }
        }
        var cash=l.available.add(l.frozen);
        require(cash.add(cost).compareTo(l.net.add(l.costs.realized()))==0);
        String status=missing==0?(estimated?"ESTIMATED":"COMPLETE"):missing==lots.size()?"UNAVAILABLE":"PARTIAL";
        var point=period.close(missing==0?cash.add(known):null,estimated,contiguous);
        return new Day(point,l.available,l.frozen,l.net,l.costs.realized(),cost,known,status,missing,positions,
                period.external(),period.weighted(),contiguous,hash(evidence,positions,point));
    }
}
