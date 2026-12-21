package com.tradesim.market.mapper;

import com.tradesim.market.entity.SecurityDailyBar;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.time.LocalDate;
import java.util.List;

@Mapper
public interface SecurityDailyBarMapper {

    @Select("""
        SELECT * FROM security_daily_bar
        WHERE security_id = #{securityId}
        ORDER BY trade_date DESC LIMIT 1
        """)
    SecurityDailyBar findLatest(@Param("securityId") long securityId);

    @Select("""
        SELECT * FROM security_daily_bar
        WHERE security_id = #{securityId} AND trade_date BETWEEN #{startDate} AND #{endDate}
        ORDER BY trade_date ASC
        """)
    List<SecurityDailyBar> findInRange(@Param("securityId") long securityId,
                                      @Param("startDate") LocalDate startDate,
                                      @Param("endDate") LocalDate endDate);

    @Select("""
        SELECT * FROM security_daily_bar
        WHERE security_id = #{securityId} AND trade_date = #{tradeDate}
        """)
    SecurityDailyBar findByKey(@Param("securityId") long securityId, @Param("tradeDate") LocalDate tradeDate);

    @Select("SELECT EXISTS(SELECT 1 FROM security_daily_bar WHERE trade_date = #{date})")
    boolean existsOnDate(@Param("date") LocalDate date);

    /** Returns MySQL affected rows. */
    @Insert("""
        INSERT INTO security_daily_bar
            (security_id, trade_date, open_price, high_price, low_price, close_price,
             pre_close_price, volume, amount, change_percent, trade_status, is_st, data_source, adjustment_flag)
        VALUES
            (#{securityId}, #{tradeDate}, #{openPrice}, #{highPrice}, #{lowPrice}, #{closePrice},
             #{preClosePrice,jdbcType=DECIMAL}, #{volume}, #{amount}, #{changePercent,jdbcType=DECIMAL},
             #{tradeStatus}, #{isSt,jdbcType=TINYINT}, #{dataSource}, #{adjustmentFlag,jdbcType=CHAR}) AS incoming
        ON DUPLICATE KEY UPDATE
            open_price = incoming.open_price,
            high_price = incoming.high_price,
            low_price = incoming.low_price,
            close_price = incoming.close_price,
            pre_close_price = incoming.pre_close_price,
            volume = incoming.volume,
            amount = incoming.amount,
            change_percent = incoming.change_percent,
            trade_status = incoming.trade_status,
            is_st = incoming.is_st,
            adjustment_flag = incoming.adjustment_flag,
            data_source = incoming.data_source
        """)
    int upsert(SecurityDailyBar bar);
}
