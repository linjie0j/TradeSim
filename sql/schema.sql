-- ============================================================
-- 项目名称：TradeSim 证券模拟交易系统
-- 数据库名：trade_sim
-- 当前版本：v0.1.0
-- 数据库版本：MySQL 8.0
-- 创建日期：2026-12-01
-- 文件说明：数据库表结构初始化脚本
-- ============================================================

-- 使用 TradeSim 项目数据库
USE trade_sim;

-- ============================================================
-- 1. 系统用户表（sys_user）
-- 用途：存储平台用户身份、登录凭证、角色及状态
-- 支持业务：用户注册、用户登录、当前用户信息查询
-- 注意：用户注册不代表证券账户开户
-- ============================================================

CREATE TABLE sys_user
(
    id            BIGINT       NOT NULL AUTO_INCREMENT
        COMMENT '用户ID，主键',

    username      VARCHAR(20)  NOT NULL
        COMMENT '用户名，4至20位，统一小写存储',

    password_hash VARCHAR(100) NOT NULL
        COMMENT 'BCrypt密码哈希，不存储明文密码',

    role          VARCHAR(16)  COLLATE utf8mb4_0900_as_cs
                               NOT NULL DEFAULT 'USER'
        COMMENT '用户角色：USER普通用户，ADMIN管理员',

    status        VARCHAR(16)  COLLATE utf8mb4_0900_as_cs
                               NOT NULL DEFAULT 'ACTIVE'
        COMMENT '用户状态：ACTIVE正常，DISABLED停用',

    create_time   DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP
        COMMENT '用户创建时间',

    update_time   DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP
        ON UPDATE CURRENT_TIMESTAMP
        COMMENT '用户信息最后更新时间',

    -- 主键约束：保证用户ID唯一
    PRIMARY KEY (id),

    -- 唯一约束：禁止重复注册相同用户名
    CONSTRAINT uk_sys_user_username UNIQUE (username),

    -- 检查约束：限制用户角色的合法取值
    CONSTRAINT chk_sys_user_role
        CHECK (role IN ('USER', 'ADMIN')),

    -- 检查约束：限制用户状态的合法取值
    CONSTRAINT chk_sys_user_status
        CHECK (status IN ('ACTIVE', 'DISABLED'))

) ENGINE = InnoDB
  DEFAULT CHARACTER SET = utf8mb4
  COLLATE = utf8mb4_0900_ai_ci
    COMMENT = '系统用户表';