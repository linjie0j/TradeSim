package com.tradesim.fund.mapper;

import com.tradesim.fund.entity.FundFlow;

import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;

/**
 * 模拟资金流水持久层。
 *
 * 本批次仅负责写入INIT初始化资金流水。
 */
@Mapper
public interface FundFlowMapper {

    /**
     * 写入资金变动流水。
     *
     * 插入成功后，将数据库生成的主键
     * 回填至FundFlow实体的id属性。
     *
     * @return INSERT影响行数
     */
    @Insert("""
        INSERT INTO fund_flow
        (
            account_id,
            flow_type,
            amount,
            balance_before,
            balance_after,
            request_id
        )
        VALUES
        (
            #{accountId},
            #{flowType},
            #{amount},
            #{balanceBefore},
            #{balanceAfter},
            #{requestId}
        )
        """)
    @Options(
            useGeneratedKeys = true,
            keyProperty = "id"
    )
    int insert(FundFlow flow);
}