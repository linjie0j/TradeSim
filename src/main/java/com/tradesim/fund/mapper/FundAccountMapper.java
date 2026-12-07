package com.tradesim.fund.mapper;

import com.tradesim.fund.entity.FundAccount;

import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

/**
 * 模拟资金账户持久层。
 * 负责资金账户的创建、查询及加锁查询。
 */
@Mapper
public interface FundAccountMapper {

    /**
     * 创建模拟资金账户。
     *
     * @return INSERT影响行数
     */
    @Insert("""
        INSERT INTO fund_account
        (
            account_id,
            available_balance,
            frozen_balance
        )
        VALUES
        (
            #{accountId},
            #{availableBalance},
            #{frozenBalance}
        )
        """)
    int insert(FundAccount account);


    /**
     * 根据证券账户ID查询资金账户。
     *
     * 用于普通资金余额查询，不主动加行锁。
     */
    @Select("""
        SELECT
            account_id,
            available_balance,
            frozen_balance,
            create_time,
            update_time
        FROM fund_account
        WHERE account_id = #{accountId}
        """)
    FundAccount findByAccountId(
            @Param("accountId") Long accountId
    );


    /**
     * 通过当前读查询并锁定资金账户。
     *
     * 必须在事务内调用。
     * 调用前必须先锁定对应的证券账户。
     */
    @Select("""
        SELECT
            account_id,
            available_balance,
            frozen_balance,
            create_time,
            update_time
        FROM fund_account
        WHERE account_id = #{accountId}
        FOR UPDATE
        """)
    @Options(
            useCache = false,
            flushCache = Options.FlushCachePolicy.TRUE
    )
    FundAccount findByAccountIdForUpdate(
            @Param("accountId") Long accountId
    );
}