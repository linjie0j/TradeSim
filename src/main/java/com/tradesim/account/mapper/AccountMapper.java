package com.tradesim.account.mapper;

import com.tradesim.account.entity.TradeAccount;

import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

/**
 * 模拟证券账户持久层接口。
 *
 * 负责 trade_account 表的数据访问，
 * 不负责身份认证及核心业务规则。
 */
@Mapper
public interface AccountMapper {

    /**
     * 新增模拟证券账户。
     *
     * 主键由 MySQL 自动生成，
     * 创建时间、更新时间由数据库自动维护。
     *
     * 插入成功后将主键回填到实体的 id 属性。
     *
     * @param account 待保存的证券账户实体
     * @return INSERT 影响的记录数
     */
    @Insert("""
            INSERT INTO trade_account (
                user_id,
                account_name,
                status
            )
            VALUES (
                #{userId},
                #{accountName},
                #{status}
            )
            """)
    @Options(
            useGeneratedKeys = true,
            keyProperty = "id",
            keyColumn = "id"
    )
    int insert(TradeAccount account);

    /**
     * 根据所属用户ID查询证券账户。
     *
     * user_id 具有唯一约束，因此最多返回一条记录。
     *
     * 不过滤账户状态：
     * ACTIVE 和 CLOSED 均属于该用户的历史账户记录。
     *
     * @param userId 所属系统用户ID
     * @return 对应证券账户，未开户时返回 null
     */
    @Select("""
            SELECT
                id,
                user_id,
                account_name,
                status,
                create_time,
                update_time,
                close_time
            FROM trade_account
            WHERE user_id = #{userId}
            """)
    TradeAccount findByUserId(
            @Param("userId") Long userId
    );
}