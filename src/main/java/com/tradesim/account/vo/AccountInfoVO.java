package com.tradesim.account.vo;

import lombok.Getter;
import lombok.AllArgsConstructor;

import java.time.OffsetDateTime;

/**
 * 本人模拟证券账户信息响应 VO。
 *
 * 只包含 API 契约允许返回的字段，
 * 不直接暴露数据库实体。
 */
@Getter
@AllArgsConstructor
public class AccountInfoVO {

    // 账户ID，对外统一使用字符串
    private final String id;

    // 账户名称
    private final String accountName;

    // 账户状态
    private final String status;

    // 开户时间
    private final OffsetDateTime createTime;

    // 最后更新时间
    private final OffsetDateTime updateTime;

    // 销户时间，允许为 null
    private final OffsetDateTime closeTime;
}