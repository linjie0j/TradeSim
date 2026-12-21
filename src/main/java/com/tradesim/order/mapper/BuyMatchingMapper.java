package com.tradesim.order.mapper;

import com.tradesim.market.entity.SecurityDailyBar;
import com.tradesim.order.entity.TradeOrder;
import lombok.Getter;
import lombok.Setter;
import org.apache.ibatis.annotations.*;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

@Mapper
public interface BuyMatchingMapper {
    String LATEST = """
        SELECT id,status FROM market_sync_log
        WHERE task_type='DAILY_BAR' AND #{day} BETWEEN target_start_date AND target_end_date
        ORDER BY started_at DESC,id DESC LIMIT 1
        """;

    @Select(LATEST)
    @ResultType(Snapshot.class)
    Snapshot latest(@Param("day") LocalDate day);

    @Getter @Setter
    class Snapshot extends SecurityDailyBar {
        private Long id;
        private String status;
    }

    // One RC consistent read. A missing bar keeps the log row, a missing log returns null.
    @Select("SELECT l.id,l.status,b.open_price,b.high_price,b.low_price,b.close_price,b.trade_status,b.is_st "
            + "FROM (" + LATEST + ") l LEFT JOIN security_daily_bar b "
            + "ON b.security_id=#{security} AND b.trade_date=#{day}")
    @Options(useCache=false, flushCache=Options.FlushCachePolicy.TRUE)
    Snapshot snapshot(@Param("day") LocalDate day, @Param("security") long security);

    @Select("SELECT * FROM trade_position WHERE account_id=#{accountId} AND security_id=#{securityId} FOR UPDATE")
    @Options(useCache=false, flushCache=Options.FlushCachePolicy.TRUE)
    com.tradesim.position.entity.TradePosition lockPosition(TradeOrder order);

    @Update("""
        UPDATE trade_position SET total_quantity=total_quantity-#{order.orderQuantity},
            frozen_quantity=frozen_quantity-#{order.orderQuantity},cost_amount=#{remaining}
        WHERE account_id=#{order.accountId} AND security_id=#{order.securityId}
            AND total_quantity>=#{order.orderQuantity} AND frozen_quantity>=#{order.orderQuantity}
        """)
    int sell(@Param("order") TradeOrder order,@Param("remaining") BigDecimal remaining);

    @Getter @Setter
    class Execution {
        private Long id;
        private TradeOrder order;
        private BigDecimal price;
        private BigDecimal amount;
        private BigDecimal fee;
        private long logId;
        private LocalDateTime confirmed;
        private LocalDateTime accountingEventAt;
        private BigDecimal allocatedSellCost;
        private LocalDate releaseDate;
        public BigDecimal getCost() { return amount.add(fee); }
    }

    @Insert("""
        INSERT INTO trade_execution(order_id,account_id,security_id,side,quantity,price,amount,commission,
                                    market_trade_date,market_sync_log_id,confirmed_at,accounting_event_at,allocated_sell_cost)
        VALUES(#{order.id},#{order.accountId},#{order.securityId},#{order.side},#{order.orderQuantity},#{price},
               #{amount},#{fee},#{order.targetTradeDate},#{logId},#{confirmed},#{accountingEventAt},#{allocatedSellCost})
        """)
    @Options(useGeneratedKeys=true,keyProperty="id")
    int execute(Execution execution);

    @Insert("""
        INSERT INTO trade_position(account_id,security_id,total_quantity,available_quantity,frozen_quantity,
                                   t1_locked_quantity,cost_amount)
        VALUES(#{order.accountId},#{order.securityId},#{order.orderQuantity},0,0,#{order.orderQuantity},#{cost})
        """)
    int createPosition(Execution execution);

    @Update("""
        UPDATE trade_position SET total_quantity=total_quantity+#{order.orderQuantity},
          t1_locked_quantity=t1_locked_quantity+#{order.orderQuantity}, cost_amount=cost_amount+#{cost}
        WHERE account_id=#{order.accountId} AND security_id=#{order.securityId}
        """)
    int increasePosition(Execution execution);

    @Insert("""
        INSERT INTO position_t1_release(execution_id,account_id,security_id,release_date,quantity,status)
        VALUES(#{id},#{order.accountId},#{order.securityId},#{releaseDate},#{order.orderQuantity},'PENDING')
        """)
    int scheduleRelease(Execution execution);
}
