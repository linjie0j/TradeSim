package com.tradesim.trade.mapper;

import com.tradesim.trade.vo.TradeView;
import org.apache.ibatis.annotations.*;
import java.time.LocalDate;
import java.util.List;

@Mapper
public interface TradeQueryMapper {
    @Select("""
        SELECT e.id execution_id,e.order_id,e.security_id,s.code security_code,s.name security_name,
               e.side,e.quantity,e.price,e.amount,e.commission,e.market_trade_date,e.confirmed_at,
               o.order_price,o.trade_date,o.target_trade_date
        FROM trade_execution e JOIN trade_order o ON o.account_id=e.account_id AND o.id=e.order_id
        JOIN security s ON s.id=e.security_id
        WHERE e.account_id=#{accountId}
          AND (#{securityId} IS NULL OR e.security_id=#{securityId})
          AND (#{startDate} IS NULL OR e.market_trade_date>=#{startDate})
          AND (#{endDate} IS NULL OR e.market_trade_date<=#{endDate})
          AND (#{side} IS NULL OR e.side=#{side})
        ORDER BY e.confirmed_at DESC,e.id DESC
        """)
    List<TradeView> find(@Param("accountId") long accountId, @Param("securityId") Long securityId,
                         @Param("startDate") LocalDate startDate, @Param("endDate") LocalDate endDate,
                         @Param("side") String side);
}
