package com.tradesim.market.mapper;

import com.tradesim.market.entity.Security;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.LocalDate;
import java.util.List;

@Mapper
public interface SecurityMapper {

    String ORDINARY_STOCK = """
        listing_status = 'LISTED' AND current_st_status = 'NORMAL'
          AND security_type = 'STOCK'
          AND ((exchange = 'SSE' AND board IN ('MAIN', 'STAR'))
            OR (exchange = 'SZSE' AND board IN ('MAIN', 'CHINEXT')))
        """;

    @Select("SELECT * FROM security WHERE id = #{securityId}")
    Security findById(@Param("securityId") long securityId);

    @Select("""
        <script>
        SELECT * FROM security
        WHERE
        """ + ORDINARY_STOCK + """
        <if test="keyword != null">
          AND (LOCATE(#{keyword}, code) > 0 OR LOCATE(#{keyword}, name) > 0)
        </if>
        <if test="exchange != null">AND exchange = #{exchange}</if>
        <if test="board != null">AND board = #{board}</if>
        ORDER BY exchange, code, id
        </script>
        """)
    List<Security> findOrdinaryStocks(@Param("keyword") String keyword,
                                      @Param("exchange") String exchange,
                                      @Param("board") String board);

    @Select("""
        SELECT * FROM security WHERE exchange = #{exchange} AND code = #{code}
        """)
    Security findByExchangeAndCode(@Param("exchange") String exchange, @Param("code") String code);

    @Select("""
        SELECT id FROM security WHERE exchange = #{exchange} AND code = #{code}
        """)
    Long findIdByExchangeAndCode(@Param("exchange") String exchange, @Param("code") String code);

    /** Returns MySQL affected rows. Count each successfully persisted input separately. */
    @Insert("""
        INSERT INTO security
            (code, name, exchange, board, security_type, listing_status, list_date, delist_date, data_source)
        VALUES
            (#{code}, #{name}, #{exchange}, #{board}, #{securityType}, #{listingStatus},
             #{listDate,jdbcType=DATE}, #{delistDate,jdbcType=DATE}, #{dataSource}) AS incoming
        ON DUPLICATE KEY UPDATE
            name = incoming.name,
            board = incoming.board,
            security_type = incoming.security_type,
            listing_status = incoming.listing_status,
            list_date = incoming.list_date,
            delist_date = incoming.delist_date,
            data_source = incoming.data_source,
            last_sync_time = CURRENT_TIMESTAMP
        """)
    int upsert(Security security);

    @Update("""
        UPDATE security
        SET current_st_status = #{newStatus,jdbcType=VARCHAR},
            st_status_date = #{tradeDate,jdbcType=DATE}
        WHERE id = #{securityId}
          AND CAST(#{newStatus,jdbcType=VARCHAR} AS BINARY) IN ('NORMAL', 'ST')
          AND #{tradeDate,jdbcType=DATE} IS NOT NULL
          AND (st_status_date IS NULL OR st_status_date <= #{tradeDate,jdbcType=DATE})
        """)
    int updateStStatus(@Param("securityId") long securityId,
                       @Param("newStatus") String newStatus,
                       @Param("tradeDate") LocalDate tradeDate);

    @Select("SELECT * FROM security WHERE id=#{id} FOR SHARE")
    @Options(useCache=false, flushCache=Options.FlushCachePolicy.TRUE)
    Security shareById(long id);
}
