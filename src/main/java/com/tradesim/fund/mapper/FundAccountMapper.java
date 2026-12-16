package com.tradesim.fund.mapper;

import com.tradesim.fund.entity.FundAccount;

import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.math.BigDecimal;

/**
 * 模拟资金账户持久层。
 */
@Mapper
public interface FundAccountMapper {

    /**
     * 创建模拟资金账户。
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
     * 普通查询资金账户。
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
     * 当前读并锁定资金账户。
     * 必须先锁定对应的证券账户。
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


    /**
     * 模拟资金转入。
     *
     * 转入后资金总额不得超过10亿元。
     * amount必须为正数。
     */
    @Update("""
        UPDATE fund_account
        SET available_balance =
                available_balance + #{amount}
        WHERE account_id = #{accountId}
          AND #{amount} > 0.00
          AND available_balance
                + frozen_balance
                + #{amount} <= 1000000000.00
        """)
    int deposit(
            @Param("accountId") Long accountId,
            @Param("amount") BigDecimal amount
    );


    /**
     * 模拟资金转出。
     *
     * 可用余额必须足以支付转出金额。
     * amount必须为正数。
     */
    @Update("""
        UPDATE fund_account
        SET available_balance =
                available_balance - #{amount}
        WHERE account_id = #{accountId}
          AND #{amount} > 0.00
          AND available_balance >= #{amount}
        """)
    int withdraw(
            @Param("accountId") Long accountId,
            @Param("amount") BigDecimal amount
    );

    @Update("""
        UPDATE fund_account SET available_balance = available_balance - #{delta},
            frozen_balance = frozen_balance + #{delta}
        WHERE account_id = #{id} AND #{delta} <> 0
          AND available_balance >= #{delta} AND frozen_balance >= -#{delta}
        """)
    int moveReserve(@Param("id") long id, @Param("delta") BigDecimal delta);

    @Update("""
        UPDATE fund_account SET frozen_balance=frozen_balance-#{cost}
        WHERE account_id=#{id} AND frozen_balance>=#{cost} AND #{cost}>0
        """)
    int spendFrozen(@Param("id") long id, @Param("cost") BigDecimal cost);
}
