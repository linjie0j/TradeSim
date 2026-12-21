package com.tradesim.portfolio;

import org.apache.ibatis.annotations.*;
import java.math.BigDecimal;
import java.time.*;
import java.util.List;

@Mapper
public interface PortfolioMapper {
    record Holding(long id,long securityId,String code,String name,String listingStatus,long quantity,
                   long sellable,long frozen,long locked,BigDecimal cost) {}
    record Session(LocalDate day,int trading,String status) {}
    record Bar(long securityId,LocalDate day,BigDecimal price,int trading,String flag,String source) {}
    record Fill(long id,long securityId,String side,long quantity,BigDecimal amount,BigDecimal commission,
                BigDecimal allocation, boolean matchedSale) {
        @AutomapConstructor public Fill {}
        Fill(long id,long securityId,String side,long quantity,BigDecimal amount,BigDecimal commission,BigDecimal allocation) {
            this(id,securityId,side,quantity,amount,commission,allocation,false);
        }
    }
    record Sale(long id,long orderId,long securityId,String code,String name,LocalDate day,
                LocalDateTime confirmed,LocalDateTime event,BigDecimal price,long quantity,
                BigDecimal amount,BigDecimal commission,BigDecimal allocation) {}

    @Select("SELECT legacy_max_execution_id FROM portfolio_legacy_sell_cost_watermark WHERE singleton_id=1")
    Long watermark();

    @Select("SELECT EXISTS(SELECT 1 FROM security WHERE id=#{id})")
    boolean exists(long id);

    @Select("""
        SELECT SUM(amount) FROM fund_flow WHERE account_id=#{id}
        AND flow_type IN ('INIT','DEPOSIT','WITHDRAW') HAVING SUM(flow_type='INIT')=1
        """)
    BigDecimal capital(long id);

    @Select("""
        SELECT p.id,p.security_id,s.code,s.name,s.listing_status,p.total_quantity,p.available_quantity,
               p.frozen_quantity,p.t1_locked_quantity,p.cost_amount
        FROM trade_position p JOIN security s ON s.id=p.security_id
        WHERE p.account_id=#{id} AND p.total_quantity>0
        """)
    List<Holding> holdings(long id);

    @Select("""
        <script>
        SELECT id FROM trade_position WHERE account_id=#{account} AND total_quantity>0
        <if test="security!=null">AND security_id=#{security}</if>
        ORDER BY FIELD(id,<foreach collection="ids" item="i" separator=",">#{i}</foreach>)
        </script>
        """)
    List<Long> pageIds(long account,Long security,List<Long> ids);

    @Select("""
        SELECT c.calendar_date,c.is_trading_day,
          (SELECT l.status FROM market_sync_log l WHERE l.task_type='DAILY_BAR'
            AND c.calendar_date BETWEEN l.target_start_date AND l.target_end_date
            ORDER BY l.started_at DESC,l.id DESC LIMIT 1) sync_status
        FROM market_trade_calendar c WHERE c.market_code='CN_A' AND c.calendar_date<=#{today}
        ORDER BY c.calendar_date DESC LIMIT #{rows}
        """)
    List<Session> calendarWindow(@Param("today") LocalDate today, @Param("rows") int rows);

    default List<Session> calendar(LocalDate today) {
        return calendarWindow(today,120);
    }

    @Select("""
        SELECT b.security_id,b.trade_date,b.close_price,b.trade_status,b.adjustment_flag,b.data_source
        FROM trade_position p JOIN security_daily_bar b ON b.security_id=p.security_id
        WHERE p.account_id=#{account} AND p.total_quantity>0 AND b.trade_date BETWEEN #{first} AND #{last}
        """)
    List<Bar> bars(long account,LocalDate first,LocalDate last);

    // Keep the sales predicate identical for the visible page and the replay count.
    String SALE_SCOPE = """
        e.side='SELL'
        <if test="security!=null">AND e.security_id=#{security}</if>
        <if test="start!=null">AND e.market_trade_date &gt;= #{start}</if>
        <if test="end!=null">AND e.market_trade_date &lt;= #{end}</if>
        """;

    // The existing (account_id,id) key supports the seek and ordering together.
    @Select("""
        <script>
        SELECT e.id,e.security_id,e.side,e.quantity,e.amount,e.commission,e.allocated_sell_cost,
        <choose><when test="countSales">(
        """+SALE_SCOPE+"""
        )</when><otherwise>FALSE</otherwise></choose> AS matched_sale
        FROM trade_execution e FORCE INDEX (uk_execution_owner)
        WHERE e.account_id=#{account} AND e.id&gt;#{after} ORDER BY e.id LIMIT #{rows}
        </script>
        """)
    @Options(useCache=false,flushCache=Options.FlushCachePolicy.TRUE)
    List<Fill> fills(@Param("account") long account,@Param("after") long after,@Param("rows") int rows,
                     @Param("countSales") boolean countSales,@Param("security") Long security,
                     @Param("start") LocalDate start,@Param("end") LocalDate end);

    @Select("""
        <script>
        SELECT e.id,e.order_id,e.security_id,s.code,s.name,e.market_trade_date,e.confirmed_at,
               e.accounting_event_at,e.price,e.quantity,e.amount,e.commission,e.allocated_sell_cost
        FROM trade_execution e JOIN security s ON s.id=e.security_id
        WHERE e.account_id=#{account} AND
        """+SALE_SCOPE+"""
        ORDER BY e.confirmed_at DESC,e.id DESC
        </script>
        """)
    List<Sale> sales(long account,Long security,LocalDate start,LocalDate end);
}
