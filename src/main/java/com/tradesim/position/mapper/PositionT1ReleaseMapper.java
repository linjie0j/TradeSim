package com.tradesim.position.mapper;

import com.tradesim.position.entity.PositionT1Release;
import com.tradesim.position.entity.TradePosition;
import org.apache.ibatis.annotations.*;
import java.time.LocalDate;
import java.util.List;
import lombok.Getter;
import lombok.Setter;

@Mapper
public interface PositionT1ReleaseMapper {
    @Select("""
        SELECT * FROM position_t1_release
        WHERE status='PENDING' AND release_date<=#{today}
          AND (release_date,account_id,security_id,id) >
              (#{after.releaseDate},#{after.accountId},#{after.securityId},#{after.id})
        ORDER BY release_date,account_id,security_id,id LIMIT 100
        """)
    List<PositionT1Release> findDue(@Param("today") LocalDate today, @Param("after") PositionT1Release after);

    @Select("SELECT * FROM position_t1_release WHERE id=#{id}")
    PositionT1Release findById(@Param("id") long id);

    @Select("SELECT * FROM position_t1_release WHERE id=#{id} FOR UPDATE")
    @Options(useCache=false, flushCache=Options.FlushCachePolicy.TRUE)
    PositionT1Release lockById(@Param("id") long id);

    @Select("SELECT * FROM trade_position WHERE account_id=#{accountId} AND security_id=#{securityId} FOR UPDATE")
    @Options(useCache=false, flushCache=Options.FlushCachePolicy.TRUE)
    TradePosition lockPosition(@Param("accountId") long accountId, @Param("securityId") long securityId);

    @Select("SELECT id,account_id,security_id,quantity,market_trade_date FROM trade_execution WHERE id=#{id} AND side='BUY'")
    ExecutionRef findExecution(@Param("id") long id);

    @Update("UPDATE trade_position SET available_quantity=available_quantity+#{quantity}, t1_locked_quantity=t1_locked_quantity-#{quantity} WHERE account_id=#{accountId} AND security_id=#{securityId} AND t1_locked_quantity>=#{quantity}")
    int releasePosition(@Param("accountId") long accountId, @Param("securityId") long securityId, @Param("quantity") long quantity);

    @Update("UPDATE position_t1_release SET status='RELEASED', released_at=#{releasedAt} WHERE id=#{id} AND status='PENDING' AND release_date<=#{today}")
    int markReleased(@Param("id") long id, @Param("today") LocalDate today, @Param("releasedAt") java.time.LocalDateTime releasedAt);

    @Select("""
        SELECT COUNT(*)=DATEDIFF(#{end},#{day})
          AND MIN(IF(is_trading_day=1,calendar_date,NULL))=#{end}
          AND EXISTS (
            SELECT 1 FROM market_sync_log ok
            WHERE ok.task_type='TRADE_CALENDAR' AND ok.status='SUCCESS'
              AND ok.target_start_date<=DATE_ADD(#{day},INTERVAL 1 DAY) AND ok.target_end_date>=#{end}
              AND NOT EXISTS (
                SELECT 1 FROM market_sync_log bad
                WHERE bad.task_type='TRADE_CALENDAR' AND bad.status<>'SUCCESS'
                  AND (bad.started_at,bad.id)>(ok.started_at,ok.id)
                  AND (bad.target_start_date IS NULL OR bad.target_start_date<=#{end})
                  AND (bad.target_end_date IS NULL OR bad.target_end_date>#{day})
              )
          )
        FROM market_trade_calendar
        WHERE market_code='CN_A' AND calendar_date>#{day} AND calendar_date<=#{end}
        """)
    Boolean trusted(@Param("day") LocalDate day,@Param("end") LocalDate end);

    @Select("""
        SELECT COALESCE(SUM(quantity),0) FROM position_t1_release
        WHERE account_id=#{accountId} AND security_id=#{securityId} AND status='PENDING'
        """)
    long pending(PositionT1Release row);

    @Getter @Setter
    class ExecutionRef {
        private Long id;
        private Long accountId;
        private Long securityId;
        private long quantity;
        private LocalDate marketTradeDate;
    }
}
