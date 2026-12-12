package com.tradesim.watchlist.mapper;

import com.tradesim.market.entity.Security;
import com.tradesim.market.mapper.SecurityMapper;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

@Mapper
public interface WatchlistMapper {
    // Hold the stock status stable until the insert commits.
    @Select("SELECT (" + SecurityMapper.ORDINARY_STOCK + ") FROM security WHERE id = #{id} FOR SHARE")
    Boolean eligible(long id);

    @Insert("""
            INSERT INTO user_watchlist_item (user_id, security_id) VALUES (#{userId}, #{securityId})
            ON DUPLICATE KEY UPDATE id = id
            """)
    void add(@Param("userId") long userId, @Param("securityId") long securityId);

    @Delete("DELETE FROM user_watchlist_item WHERE user_id = #{userId} AND security_id = #{securityId}")
    void remove(@Param("userId") long userId, @Param("securityId") long securityId);

    @Select("""
            SELECT EXISTS(SELECT 1 FROM user_watchlist_item
                          WHERE user_id = #{userId} AND security_id = #{securityId})
            """)
    boolean contains(@Param("userId") long userId, @Param("securityId") long securityId);

    @Select("""
            SELECT s.* FROM user_watchlist_item w JOIN security s ON s.id = w.security_id
            WHERE w.user_id = #{userId} ORDER BY w.id DESC
            """)
    List<Security> list(long userId);
}
