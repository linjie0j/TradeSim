package com.tradesim.position.mapper;

import com.tradesim.position.vo.PositionView;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import java.util.List;

@Mapper
public interface PositionQueryMapper {
    @Select("""
        SELECT p.id position_id, p.security_id, s.code security_code, s.name security_name,
               p.total_quantity, p.available_quantity, p.frozen_quantity, p.t1_locked_quantity,
               p.cost_amount, p.update_time
        FROM trade_position p JOIN security s ON s.id=p.security_id
        WHERE p.total_quantity>0 AND p.account_id=#{accountId} AND (#{securityId} IS NULL OR p.security_id=#{securityId})
        ORDER BY p.security_id ASC,p.id ASC
        """)
    List<PositionView> find(@Param("accountId") long accountId, @Param("securityId") Long securityId);
}
