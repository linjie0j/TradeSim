package com.tradesim.portfolio;

import com.tradesim.account.entity.TradeAccount;
import com.tradesim.account.mapper.AccountMapper;
import com.tradesim.fund.entity.FundAccount;
import com.tradesim.fund.mapper.FundAccountMapper;
import com.tradesim.order.service.OrderTime;
import com.tradesim.pojo.PortfolioQuery;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;
import java.math.*;
import java.time.*;
import java.util.*;
import java.util.stream.Collectors;
import static com.tradesim.order.service.OrderRules.*;
import static com.tradesim.enums.ErrorCode.*;
import static com.tradesim.portfolio.PortfolioMapper.*;

@Service
@RequiredArgsConstructor
@Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
public class PortfolioQueryService {
    private final AccountMapper accounts;
    private final FundAccountMapper funds;
    private final PortfolioMapper db;
    private final OrderTime clock;

    public record Summary(String accountId,String accountStatus,LocalDate valuationDate,String calculatedAt,
            String valuationStatus,String availableBalance,String frozenBalance,String cashAssets,String totalMarketValue,
            String knownMarketValue,String totalAssets,String remainingCost,String realizedPnl,String unrealizedPnl,
            String totalPnl,String netCapital,int unpricedPositionCount,String dailyReturn,String cumulativeReturn,
            String dailyReturnReason,String cumulativeReturnReason,
            LocalDate returnStartDate,LocalDate returnValuationDate) {}
    public record Position(String positionId,String securityId,String securityCode,String securityName,
            String totalQuantity,String sellableQuantity,String frozenQuantity,String lockedQuantity,String remainingCost,
            String averageCost,String valuationStatus,String valuationReason,String valuationPrice,LocalDate priceDate,
            Integer priceLagTradingDays,String priceSource,String adjustmentFlag,String priceBasis,String marketValue,
            String unrealizedPnl,String unrealizedPnlRate) {}
    public record Realized(String executionId,String orderId,String securityId,String securityCode,String securityName,
            LocalDate marketTradeDate,String confirmedAt,String accountingEventAt,String executionPrice,String executionQuantity,
            String executionAmount,String commission,String sellNetAmount,String allocatedSellCost,String realizedPnl,String allocationSource) {}
    public record Page<T>(int page,int pageSize,long total,List<T> items) {}
    public record Positions(String valuationStatus,int unpricedPositionCount,Page<Position> page) {}

    private record Book(TradeAccount account,FundAccount cash,List<Holding> holdings) {}
    private Book book(long user,Long security) {
        var account=accounts.findByUserId(user);
        check(account!=null,ACCOUNT_NOT_FOUND);
        var cash=funds.findByAccountId(account.getId());
        check(cash!=null,FUND_ACCOUNT_NOT_INITIALIZED);
        if (security!=null) check(db.exists(security),SECURITY_NOT_FOUND);
        return new Book(account,cash,db.holdings(account.getId()));
    }
    private static String decimal(BigDecimal x,int scale){return x==null?null:x.setScale(scale).toPlainString();}
    private static String four(BigDecimal x){return decimal(x,4);}
    private static String timestamp(LocalDateTime at){
        return at==null?null:at.atZone(ZONE).format(java.time.format.DateTimeFormatter.ISO_OFFSET_DATE_TIME);
    }
    private record Mark(Holding h,Valuation.Quote quote,BigDecimal value) {
        Position view() {
            var bar=quote.bar();
            var gain=value==null?null:value.subtract(h.cost());
            var rate=gain==null || h.cost().signum()<=0?null:gain.divide(h.cost(),12,RoundingMode.HALF_UP).toPlainString();
            return new Position(""+h.id(),""+h.securityId(),h.code(),h.name(),""+h.quantity(),""+h.sellable(),
                    ""+h.frozen(),""+h.locked(),four(h.cost()),
                    h.cost().divide(BigDecimal.valueOf(h.quantity()),8,RoundingMode.HALF_UP).toPlainString(),
                    quote.status(),quote.reason(),bar==null?null:four(bar.price()),bar==null?null:bar.day(),
                    bar==null?null:quote.lag(),bar==null?null:bar.source(),bar==null?null:bar.flag(),
                    bar==null?"UNKNOWN":"UNADJUSTED",four(value),four(gain),rate);
        }
    }
    private record Marks(LocalDate date,String status,int missing,Map<Long,Mark> rows) {}
    private Marks mark(Book book,LocalDateTime at) {
        var prices=new Valuation(at,db.calendar(at.toLocalDate()));
        if (prices.date()!=null && !book.holdings.isEmpty())
            db.bars(book.account.getId(),prices.first(),prices.date()).forEach(prices::add);
        int missing=0;
        boolean estimated=false;
        var rows=new HashMap<Long,Mark>();
        for (var h:book.holdings) {
            var quote=prices.price(h);
            if (quote.bar()==null) missing++;
            if (quote.lag()>0) estimated=true;
            rows.put(h.id(),new Mark(h,quote,quote.value(h.quantity())));
        }
        String status=missing==0?(estimated?"ESTIMATED":"COMPLETE"):(missing==rows.size()?"UNAVAILABLE":"PARTIAL");
        return new Marks(prices.date(),status,missing,rows);
    }

    public Summary summary(long user) {
        var at=clock.now();
        var b=book(user,null);
        long id=b.account.getId();
        var marks=mark(b,at);
        var realized=CostReplay.load(db,id,b.holdings,Set.of()).realized();
        var capital=db.capital(id);
        var available=b.cash.getAvailableBalance();
        var frozen=b.cash.getFrozenBalance();
        var cash=available.add(frozen);
        var known=BigDecimal.ZERO;
        var cost=BigDecimal.ZERO;
        for (var m:marks.rows.values()) {
            if (m.value!=null) known=known.add(m.value);
            cost=cost.add(m.h.cost());
        }
        check(capital!=null && cash.add(cost).compareTo(capital.add(realized))==0,INTERNAL_SERVER_ERROR);
        boolean complete=marks.missing==0;
        var floating=known.subtract(cost);
        var due=marks.date;
        if ("CLOSED".equals(b.account.getStatus()) && due!=null)
            due=jdbc.queryForObject("""
                select max(c.calendar_date) from market_trade_calendar c join trade_account a on a.id=?
                where c.market_code='CN_A' and c.is_trading_day=1 and c.calendar_date<=?
                and timestamp(c.calendar_date,'15:00:00')<a.close_time
                """,LocalDate.class,id,due);
        var returns=complete && due!=null?visible(id,due,due):List.<Point>of();
        Point last=returns.isEmpty()?null:returns.get(0);
        return new Summary(""+id,b.account.getStatus(),marks.date,timestamp(at),marks.status,decimal(available,2),
                decimal(frozen,2),decimal(cash,2),complete?four(known):null,four(known),complete?four(cash.add(known)):null,
                four(cost),four(realized),complete?four(floating):null,complete?four(realized.add(floating)):null,
                decimal(capital,2),marks.missing,last==null?null:last.dailyReturn,last==null?null:last.cumulativeReturn,
                last==null?null:last.dailyReturnReason,last==null?null:last.cumulativeReturnReason,
                last==null?null:last.returnStartDate,last==null || last.totalAssets==null?null:last.valuationDate);
    }

    public Positions positions(long user,PortfolioQuery q) {
        var at=clock.now();
        var b=book(user,q.security());
        var marks=mark(b,at);
        var ids=marks.rows.values().stream().sorted(Comparator.comparing(Mark::value,
                Comparator.nullsLast(Comparator.reverseOrder())).thenComparingLong(m->m.h.securityId()))
                .map(m->m.h.id()).toList();
        Page<Position> page=new Page<>(q.page(),q.size(),0,List.of());
        if (!ids.isEmpty()) {
            var rows=PortfolioQuery.fetch(q.page(),q.size(),()->db.pageIds(b.account.getId(),q.security(),ids));
            page=new Page<>(q.page(),q.size(),rows.getTotal(),rows.stream().map(i->marks.rows.get(i).view()).toList());
        }
        return new Positions(marks.status,marks.missing,page);
    }

    public Page<Realized> realized(long user,PortfolioQuery q,LocalDate start,LocalDate end) {
        var b=book(user,q.security());
        long id=b.account.getId();
        var rows=PortfolioQuery.fetch(q.page(),q.size(),false,()->db.sales(id,q.security(),start,end));
        // The replay already visits every execution in this repeatable-read view.
        var replay=CostReplay.load(db,id,b.holdings,rows.stream().map(Sale::id).collect(Collectors.toSet()),
                new CostReplay.SaleScope(q.security(),start,end));
        long offset=(q.page()-1L)*q.size();
        check(rows.size()==Math.max(0,Math.min(q.size(),replay.matchedSales()-offset)),INTERNAL_SERVER_ERROR);
        var items=new ArrayList<Realized>();
        for (var s:rows) {
            var net=s.amount().subtract(s.commission());
            var cost=replay.allocation(s.id());
            items.add(new Realized(""+s.id(),""+s.orderId(),""+s.securityId(),s.code(),s.name(),s.day(),
                    timestamp(s.confirmed()),timestamp(s.event()),four(s.price()),""+s.quantity(),decimal(s.amount(),2),
                    decimal(s.commission(),2),decimal(net,2),four(cost),four(net.subtract(cost)),
                    s.allocation()==null?"LEGACY_REPLAY":"PERSISTED"));
        }
        return new Page<>(q.page(),q.size(),replay.matchedSales(),items);
    }
    private final org.springframework.jdbc.core.JdbcTemplate jdbc;
    private static final String VISIBLE="""
        select s.* from portfolio_snapshot_pointer p
        join portfolio_snapshot_batch_item i on i.batch_id=p.active_batch_id and i.account_id=p.account_id
        join account_asset_snapshot s on s.id=i.snapshot_id and s.account_id=p.account_id
        where p.account_id=? and i.valuation_date between ? and ?
        """;
    public record History(LocalDate startDate,LocalDate endDate,List<Point> points){}
    public record Point(LocalDate valuationDate,boolean dataGap,String valuationStatus,Integer revision,String cashAssets,
                        String totalMarketValue,String totalAssets,String netCapital,String totalPnl,String remainingCost,
                        String realizedPnl,String unrealizedPnl,String dailyReturn,String cumulativeReturn,
                        String dailyReturnReason,String cumulativeReturnReason,
                        LocalDate returnStartDate,boolean dailyEstimated,boolean cumulativeEstimated) {}
    private List<Point> visible(long id,LocalDate start,LocalDate end){
        return jdbc.query(VISIBLE+" order by i.valuation_date",(r,n)->new Point(
                r.getObject("valuation_date",LocalDate.class),false,r.getString("valuation_status"),r.getInt("revision"),
                r.getString("cash_assets"),r.getString("total_market_value"),r.getString("total_assets"),
                r.getString("net_capital"),r.getString("total_pnl"),r.getString("remaining_cost"),r.getString("realized_pnl"),
                r.getString("unrealized_pnl"),decimal(r.getBigDecimal("daily_return"),12),decimal(r.getBigDecimal("cumulative_return"),12),
                r.getString("daily_return_reason"),r.getString("cumulative_return_reason"),
                r.getObject("return_start_date",LocalDate.class),r.getBoolean("daily_estimated"),r.getBoolean("cumulative_estimated")),
                id,start,end);
    }
    public History history(long user,LocalDate start,LocalDate end){
        var account=accounts.findByUserId(user);
        check(account!=null,ACCOUNT_NOT_FOUND);
        long id=account.getId();
        check(funds.findByAccountId(id)!=null,FUND_ACCOUNT_NOT_INITIALIZED);
        var points=new TreeMap<LocalDate,Point>();
        for(var row:visible(id,start,end))points.put(row.valuationDate,row);
        if(jdbc.queryForObject("select count(*) from portfolio_snapshot_pointer where account_id=?",Integer.class,id)>0){
            var days=jdbc.queryForList("""
                select c.calendar_date from market_trade_calendar c join trade_account a on a.id=?
                join fund_flow f on f.account_id=a.id and f.flow_type='INIT'
                where market_code='CN_A' and is_trading_day=1 and calendar_date between ? and ?
                and timestamp(calendar_date,'15:00:00') between coalesce(f.accounting_event_at,f.create_time) and ?
                and (a.close_time is null or timestamp(calendar_date,'15:00:00')<a.close_time)
                """,LocalDate.class,id,start,end,clock.now());
            for(var day:days)points.putIfAbsent(day,new Point(day,true,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,false,false));
        }
        return new History(start,end,List.copyOf(points.values()));
    }
    public record AllocationItem(String securityId,String securityCode,String securityName,String marketValue,
                                 String ratio,String valuationStatus,LocalDate priceDate,String valuationReason){}
    public record Allocation(LocalDate valuationDate,String valuationStatus,String totalAssets,String cashAssets,String cashRatio,
                             List<AllocationItem> items,boolean allocationComplete,int unpricedPositionCount){}
    private static String ratio(BigDecimal amount,BigDecimal total){
        return total==null || total.signum()==0?null:amount.divide(total,12,RoundingMode.HALF_UP).toPlainString();
    }
    public Allocation allocation(long user){
        var b=book(user,null);
        var m=mark(b,clock.now());
        var cash=b.cash.getAvailableBalance().add(b.cash.getFrozenBalance());
        var total=m.missing==0?m.rows.values().stream().map(Mark::value).reduce(cash,BigDecimal::add):null;
        var items=m.rows.values().stream().sorted(Comparator.comparingLong(x->x.h.securityId())).map(x->
                new AllocationItem(""+x.h.securityId(),x.h.code(),x.h.name(),four(x.value),ratio(x.value,total),x.quote.status(),
                        x.quote.bar()==null?null:x.quote.bar().day(),x.quote.reason())).toList();
        return new Allocation(m.date,m.status,four(total),decimal(cash,2),ratio(cash,total),items,total!=null && total.signum()>0,m.missing);
    }
}
