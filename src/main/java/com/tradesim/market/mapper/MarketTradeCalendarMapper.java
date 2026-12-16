package com.tradesim.market.mapper;

import com.tradesim.market.entity.MarketTradeCalendar;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.time.LocalDate;
import java.util.List;

@Mapper
public interface MarketTradeCalendarMapper {

    @Select("""
        SELECT * FROM market_trade_calendar
        WHERE market_code = #{marketCode} AND calendar_date = #{calendarDate}
        """)
    MarketTradeCalendar findByKey(@Param("marketCode") String marketCode,
                                  @Param("calendarDate") LocalDate calendarDate);

    @Select("""
        SELECT * FROM market_trade_calendar
        WHERE market_code = #{marketCode} AND is_trading_day = 1
          AND calendar_date BETWEEN #{startDate} AND #{endDate}
        ORDER BY calendar_date ASC
        """)
    List<MarketTradeCalendar> findTradingDays(@Param("marketCode") String marketCode,
                                              @Param("startDate") LocalDate startDate,
                                              @Param("endDate") LocalDate endDate);

    @Select("""
        SELECT * FROM market_trade_calendar
        WHERE market_code = #{marketCode} AND is_trading_day = 1 AND calendar_date <= #{date}
        ORDER BY calendar_date DESC LIMIT 1
        """)
    MarketTradeCalendar findLatestTradingDay(@Param("marketCode") String marketCode, @Param("date") LocalDate date);

    @Select("""
        SELECT calendar_date FROM market_trade_calendar
        WHERE market_code = #{marketCode} AND is_trading_day = 1 AND calendar_date <= #{through}
        ORDER BY calendar_date DESC LIMIT #{limit}
        """)
    List<LocalDate> findRecentTradingDates(@Param("marketCode") String marketCode,
                                           @Param("through") LocalDate through, @Param("limit") int limit);

    String NEXT = "SELECT calendar_date FROM market_trade_calendar WHERE market_code='CN_A' "
            + "AND calendar_date>#{date} AND is_trading_day=1 ORDER BY calendar_date LIMIT 1";

    @Select("""
        SELECT COUNT(*)=DATEDIFF(#{end},#{start}) FROM market_trade_calendar
        WHERE market_code='CN_A' AND calendar_date>#{start} AND calendar_date<=#{end}
        """)
    boolean complete(@Param("start") LocalDate start, @Param("end") LocalDate end);

    @Select(NEXT)
    LocalDate nextDay(LocalDate date);

    @Select(NEXT + " FOR SHARE")
    @Options(useCache=false, flushCache=Options.FlushCachePolicy.TRUE)
    LocalDate shareNextDay(LocalDate date);

    /** Returns MySQL affected rows. */
    @Insert("""
        INSERT INTO market_trade_calendar (market_code, calendar_date, is_trading_day, data_source)
        VALUES (#{marketCode}, #{calendarDate}, #{isTradingDay}, #{dataSource}) AS incoming
        ON DUPLICATE KEY UPDATE
            is_trading_day = incoming.is_trading_day,
            data_source = incoming.data_source,
            last_sync_time = CURRENT_TIMESTAMP
        """)
    int upsert(MarketTradeCalendar day);

    @Select("SELECT * FROM market_trade_calendar WHERE market_code='CN_A' AND calendar_date=#{date} FOR SHARE")
    @Options(useCache=false, flushCache=Options.FlushCachePolicy.TRUE)
    MarketTradeCalendar shareDay(LocalDate date);
}
