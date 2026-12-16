package com.tradesim.order.mapper;

import com.tradesim.order.entity.TradeOrder;
import org.apache.ibatis.annotations.*;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

@Mapper
public interface TradeOrderMapper {
    @Select("""
        SELECT COUNT(*) FROM information_schema.columns
        WHERE table_schema=DATABASE() AND table_name='fund_flow'
          AND column_name IN ('frozen_before','frozen_after')
          AND column_default IS NULL AND is_nullable='NO'
          AND (FIND_IN_SET('STRICT_TRANS_TABLES',@@sql_mode) OR FIND_IN_SET('STRICT_ALL_TABLES',@@sql_mode))
        """)
    int finalizedColumns();

    @Select("SELECT id FROM trade_order WHERE account_id=#{id} AND status='PENDING' LIMIT 1 FOR UPDATE")
    @Options(useCache=false, flushCache=Options.FlushCachePolicy.TRUE)
    Long lockPending(long id);

    // READ COMMITTED after acquiring the trade account lock. Never lock the order before funds.
    @Select("SELECT * FROM trade_order WHERE account_id=#{account} AND request_id=#{key}")
    @Options(useCache=false, flushCache=Options.FlushCachePolicy.TRUE)
    TradeOrder byKey(@Param("account") long account, @Param("key") String key);

    @Select("SELECT EXISTS(SELECT 1 FROM position_t1_release WHERE account_id=#{id} AND status='PENDING')")
    boolean pendingRelease(long id);

    @Select("SELECT * FROM trade_position WHERE account_id=#{account} AND security_id=#{security}")
    com.tradesim.position.entity.TradePosition holding(@Param("account") long account,@Param("security") long security);

    @Update("""
        UPDATE trade_position SET available_quantity=available_quantity-#{orderQuantity},
          frozen_quantity=frozen_quantity+#{orderQuantity}
        WHERE account_id=#{accountId} AND security_id=#{securityId} AND available_quantity>=#{orderQuantity}
        """)
    int freezeShares(TradeOrder order);

    @Update("""
        UPDATE trade_position SET available_quantity=available_quantity+#{orderQuantity},
          frozen_quantity=frozen_quantity-#{orderQuantity}
        WHERE account_id=#{accountId} AND security_id=#{securityId} AND frozen_quantity>=#{orderQuantity}
        """)
    int releaseShares(TradeOrder order);

    String OWNED = "SELECT * FROM trade_order WHERE account_id=#{account} AND id=#{id}";

    @Select("""
        SELECT id FROM trade_position WHERE account_id=#{id}
          AND (total_quantity<>0 OR frozen_quantity<>0 OR t1_locked_quantity<>0) LIMIT 1 FOR UPDATE
        """)
    Long lockHolding(long id);

    @Select("""
        SELECT id,account_id,security_id,target_trade_date FROM trade_order
        WHERE status='PENDING' AND target_trade_date=#{day} AND id>#{after}
        ORDER BY id LIMIT 100
        """)
    List<TradeOrder> pendingForDay(@Param("day") LocalDate day, @Param("after") long after);

    @Select(OWNED)
    TradeOrder find(@Param("account") long account, @Param("id") long id);

    @Select(OWNED + " FOR UPDATE")
    @Options(useCache=false, flushCache=Options.FlushCachePolicy.TRUE)
    TradeOrder lock(@Param("account") long account, @Param("id") long id);

    @Select("""
        <script>
        SELECT * FROM trade_order WHERE account_id=#{account}
        <if test="side != null"> AND side=#{side}</if>
        <if test="status != null"> AND status=#{status}</if>
        <if test="start != null"> AND trade_date &gt;= #{start}</if>
        <if test="end != null"> AND trade_date &lt;= #{end}</if>
        ORDER BY trade_date DESC,id DESC
        </script>
        """)
    List<TradeOrder> list(@Param("account") long account, @Param("status") String status,
                          @Param("start") LocalDate start, @Param("end") LocalDate end, @Param("side") String side);

    @Insert("""
        INSERT INTO trade_order(account_id,security_id,side,order_type,order_price,order_quantity,
            order_amount,estimated_fee,frozen_amount,status,request_id,trade_date,target_trade_date,expire_time,create_time,update_time)
        VALUES(#{accountId},#{securityId},#{side},'LIMIT',#{orderPrice},#{orderQuantity},#{orderAmount},
            #{estimatedFee},#{frozenAmount},'PENDING',#{requestId},#{tradeDate},#{targetTradeDate},#{expireTime},#{createTime},#{createTime})
        """)
    @Options(useGeneratedKeys=true, keyProperty="id")
    int insert(TradeOrder order);

    @Update("""
        UPDATE trade_order SET status=#{status}, close_time=#{time}, update_time=#{time}
        WHERE account_id=#{account} AND id=#{id} AND status='PENDING'
          AND ((#{status}='CANCELED' AND expire_time>#{time})
            OR (#{status} IN ('EXPIRED','FILLED') AND expire_time<=#{time}))
        """)
    int close(@Param("account") long account, @Param("id") long id,
              @Param("status") String status, @Param("time") LocalDateTime time);

    @Select("""
        <script>
        SELECT id,account_id,security_id,target_trade_date,expire_time FROM trade_order
        WHERE status='PENDING' AND expire_time &lt;= #{cutoff}
        <if test="cursor != null">
          AND (expire_time &gt; #{cursor.expireTime}
            OR (expire_time=#{cursor.expireTime} AND id &gt; #{cursor.id}))
        </if>
        ORDER BY expire_time,id LIMIT 100
        </script>
        """)
    List<TradeOrder> due(@Param("cutoff") LocalDateTime cutoff, @Param("cursor") TradeOrder cursor);
}
