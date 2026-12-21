package com.tradesim.fund.mapper;

import com.tradesim.fund.entity.FundFlow;

import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

/**
 * 模拟资金流水持久层。
 *
 * 支持普通资金及委托流水写入、
 * 持久化幂等查询及本人流水列表查询。
 */
@Mapper
public interface FundFlowMapper {
    // Separate statement after account locking, independent of connection time zone.
    @Select("SELECT UTC_TIMESTAMP(6) + INTERVAL 8 HOUR")
    @Options(useCache=false, flushCache=Options.FlushCachePolicy.TRUE)
    java.time.LocalDateTime eventTime();


    /**
     * 写入资金变动流水。
     *
     * 插入成功后回填数据库自增主键。
     */
    @Insert("""
        INSERT INTO fund_flow
        (
            account_id,
            flow_type,
            amount,
            balance_before,
            balance_after,
            order_id, execution_id, settlement_amount, frozen_before, frozen_after,
            request_id, accounting_event_at
        )
        VALUES
        (
            #{accountId},
            #{flowType},
            #{amount},
            #{balanceBefore},
            #{balanceAfter},
            #{orderId,jdbcType=BIGINT}, #{executionId,jdbcType=BIGINT}, #{settlementAmount}, #{frozenBefore}, #{frozenAfter},
            #{requestId}, #{accountingEventAt}
        )
        """)
    @Options(
            useGeneratedKeys = true,
            keyProperty = "id"
    )
    int insert(FundFlow flow);


    /**
     * 根据幂等作用域查询历史成功流水。
     *
     * 调用前应已取得对应证券账户及资金账户锁。
     */
    @Select("""
        SELECT
            id,
            account_id,
            flow_type,
            amount,
            balance_before,
            balance_after,
            order_id, execution_id, settlement_amount, frozen_before, frozen_after,
            request_id,
            create_time
        FROM fund_flow
        WHERE account_id = #{accountId}
          AND flow_type = #{flowType}
          AND request_id = #{requestId}
        """)
    @Options(
            useCache = false,
            flushCache = Options.FlushCachePolicy.TRUE
    )
    FundFlow findByRequestId(
            @Param("accountId") Long accountId,
            @Param("flowType") String flowType,
            @Param("requestId") String requestId
    );


    /**
     * 查询实际持久化的资金流水。
     *
     * 同时限制账户ID和流水ID。
     */
    @Select("""
        SELECT
            id,
            account_id,
            flow_type,
            amount,
            balance_before,
            balance_after,
            order_id, execution_id, settlement_amount, frozen_before, frozen_after,
            request_id,
            create_time
        FROM fund_flow
        WHERE account_id = #{accountId}
          AND id = #{id}
        """)
    FundFlow findById(
            @Param("accountId") Long accountId,
            @Param("id") Long id
    );


    /**
     * 查询指定账户的资金流水列表。
     *
     * 按流水ID倒序排列。
     * 分页由Service层调用PageHelper实现。
     */
    @Select("""
        SELECT
            id,
            account_id,
            flow_type,
            amount,
            balance_before,
            balance_after,
            order_id, execution_id, settlement_amount, frozen_before, frozen_after,
            request_id,
            create_time
        FROM fund_flow
        WHERE account_id = #{accountId}
        ORDER BY id DESC
        """)
    List<FundFlow> findByAccountId(
            @Param("accountId") Long accountId
    );
}