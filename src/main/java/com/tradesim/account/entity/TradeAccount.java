package com.tradesim.account.entity;

import lombok.Getter;
import lombok.Setter;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * 模拟证券账户实体类。
 *
 * 对应数据库中的 trade_account 表。
 * 仅用于业务层与持久层之间的数据传递，
 * 不直接作为 API 响应返回。
 */
@Getter
@Setter
@NoArgsConstructor
public class TradeAccount {

    // 证券账户主键
    private Long id;

    // 所属系统用户ID
    private Long userId;

    // 证券账户名称
    private String accountName;

    // 账户状态：ACTIVE、CLOSED
    private String status;

    // 开户时间
    private LocalDateTime createTime;

    // 最后更新时间
    private LocalDateTime updateTime;

    // 销户时间，正常账户为 null
    private LocalDateTime closeTime;
}