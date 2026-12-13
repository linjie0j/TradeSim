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

    String OWNED = "SELECT * FROM trade_order WHERE account_id=#{account} AND id=#{id}";

    @Select(OWNED)
    TradeOrder find(@Param("account") long account, @Param("id") long id);

    @Select(OWNED + " FOR UPDATE")
    @Options(useCache=false, flushCache=Options.FlushCachePolicy.TRUE)
    TradeOrder lock(@Param("account") long account, @Param("id") long id);

    @Select("""
        <script>
        SELECT * FROM trade_order WHERE account_id=#{account}
        <if test="status != null"> AND status=#{status}</if>
        <if test="start != null"> AND trade_date &gt;= #{start}</if>
        <if test="end != null"> AND trade_date &lt;= #{end}</if>
        ORDER BY trade_date DESC,id DESC
        </script>
        """)
    List<TradeOrder> list(@Param("account") long account, @Param("status") String status,
                          @Param("start") LocalDate start, @Param("end") LocalDate end);

    @Insert("""
        INSERT INTO trade_order(account_id,security_id,side,order_type,order_price,order_quantity,
            order_amount,estimated_fee,frozen_amount,status,request_id,trade_date,expire_time,create_time,update_time)
        VALUES(#{accountId},#{securityId},'BUY','LIMIT',#{orderPrice},#{orderQuantity},#{orderAmount},
            #{estimatedFee},#{frozenAmount},'PENDING',#{requestId},#{tradeDate},#{expireTime},#{createTime},#{createTime})
        """)
    @Options(useGeneratedKeys=true, keyProperty="id")
    int insert(TradeOrder order);

    @Update("""
        UPDATE trade_order SET status=#{status}, close_time=#{time}, update_time=#{time}
        WHERE account_id=#{account} AND id=#{id} AND status='PENDING'
          AND ((#{status}='CANCELED' AND expire_time>#{time})
            OR (#{status}='EXPIRED' AND expire_time<=#{time}))
        """)
    int close(@Param("account") long account, @Param("id") long id,
              @Param("status") String status, @Param("time") LocalDateTime time);

    @Select("""
        <script>
        SELECT id,account_id,expire_time FROM trade_order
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
