-- ============================================================
-- 项目名称：TradeSim 证券模拟交易系统
-- 数据库名：trade_sim
-- 当前版本：v0.4.0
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




USE trade_sim;

-- ============================================================
-- 2. 模拟证券账户表（trade_account）
-- 版本：v0.3.0
-- 用途：存储模拟证券账户基本信息及生命周期状态
-- 支持业务：模拟开户、本人账户查询、账户名称修改、销户
-- 注意：本表不存储资金余额及交易信息
-- ============================================================

CREATE TABLE trade_account
(
    id           BIGINT      NOT NULL AUTO_INCREMENT
        COMMENT '证券账户ID，主键',

    user_id      BIGINT      NOT NULL
        COMMENT '所属用户ID，关联sys_user.id',

    account_name VARCHAR(30) NOT NULL
        COMMENT '模拟证券账户名称',

    status       VARCHAR(16) COLLATE utf8mb4_0900_as_cs
                             NOT NULL DEFAULT 'ACTIVE'
        COMMENT '账户状态：ACTIVE正常，CLOSED已销户',

    create_time  DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP
        COMMENT '账户开户时间',

    update_time  DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP
        ON UPDATE CURRENT_TIMESTAMP
        COMMENT '账户信息最后更新时间',

    close_time   DATETIME    NULL DEFAULT NULL
        COMMENT '账户销户时间，未销户时为空',

    -- 主键约束：保证账户ID唯一
    PRIMARY KEY (id),

    -- 唯一约束：一个用户只能拥有一条证券账户记录
    CONSTRAINT uk_trade_account_user_id
        UNIQUE (user_id),

    -- 外键约束：确保所属用户存在，禁止级联删除
    CONSTRAINT fk_trade_account_user_id
        FOREIGN KEY (user_id)
            REFERENCES sys_user (id)
            ON DELETE RESTRICT
            ON UPDATE RESTRICT,

    -- 检查约束：禁止空名称及仅含普通空格的名称
    CONSTRAINT chk_trade_account_name
        CHECK (CHAR_LENGTH(TRIM(account_name)) > 0),

    -- 检查约束：限制账户状态的合法取值
    CONSTRAINT chk_trade_account_status
        CHECK (status IN ('ACTIVE', 'CLOSED')),

    -- 检查约束：保证账户状态与销户时间一致
    CONSTRAINT chk_trade_account_close_time
        CHECK (
            (status = 'ACTIVE' AND close_time IS NULL)
                OR
            (status = 'CLOSED' AND close_time IS NOT NULL)
            )

) ENGINE = InnoDB
  DEFAULT CHARACTER SET = utf8mb4
  COLLATE = utf8mb4_0900_ai_ci
    COMMENT = '模拟证券账户表';



-- ============================================================
-- TradeSim v0.4.0
-- 资金管理与账务模块
-- 目标数据库：trade_sim
-- 本次仅新增 fund_account 和 fund_flow
-- ============================================================

USE trade_sim;

-- ============================================================
-- 3. 模拟资金账户表（fund_account）
-- 用途：存储证券账户当前资金余额
-- ============================================================

CREATE TABLE trade_sim.fund_account
(
    account_id BIGINT NOT NULL
        COMMENT '证券账户ID，同时作为主键和外键',

    available_balance DECIMAL(18, 2) NOT NULL
        COMMENT '当前可用资金余额',

    frozen_balance DECIMAL(18, 2) NOT NULL DEFAULT 0.00
        COMMENT '当前冻结资金余额',

    create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP
        COMMENT '资金账户初始化时间',

    update_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP
        ON UPDATE CURRENT_TIMESTAMP
        COMMENT '资金账户最后更新时间',

    -- 主键约束：一个证券账户最多拥有一个资金账户
    PRIMARY KEY (account_id),

    -- 外键约束：关联证券账户，禁止级联删除
    CONSTRAINT fk_fund_account_account_id
        FOREIGN KEY (account_id)
            REFERENCES trade_sim.trade_account (id)
            ON DELETE RESTRICT
            ON UPDATE RESTRICT,

    -- 可用资金不得为负
    CONSTRAINT chk_fund_account_available_balance
        CHECK (available_balance >= 0.00),

    -- 冻结资金不得为负
    CONSTRAINT chk_fund_account_frozen_balance
        CHECK (frozen_balance >= 0.00),

    -- 总资金不得超过10亿元
    CONSTRAINT chk_fund_account_total_balance
        CHECK (
            available_balance + frozen_balance
                <= 1000000000.00
            )

) ENGINE = InnoDB
  DEFAULT CHARACTER SET = utf8mb4
  COLLATE = utf8mb4_0900_ai_ci
    COMMENT = '模拟资金账户表';


-- ============================================================
-- 4. 模拟资金流水表（fund_flow）
-- 用途：记录每一次可用资金变化
-- 支持类型：INIT、DEPOSIT、WITHDRAW
-- ============================================================

CREATE TABLE trade_sim.fund_flow
(
    id BIGINT NOT NULL AUTO_INCREMENT
        COMMENT '资金流水ID，主键',

    account_id BIGINT NOT NULL
        COMMENT '所属资金账户ID',

    flow_type VARCHAR(16)
        COLLATE utf8mb4_0900_bin NOT NULL
        COMMENT '流水类型：INIT、DEPOSIT、WITHDRAW',

    amount DECIMAL(18, 2) NOT NULL
        COMMENT '资金变动金额，增加为正，减少为负',

    balance_before DECIMAL(18, 2) NOT NULL
        COMMENT '变动前可用资金余额',

    balance_after DECIMAL(18, 2) NOT NULL
        COMMENT '变动后可用资金余额',

    request_id VARCHAR(64)
        COLLATE utf8mb4_0900_bin NOT NULL
        COMMENT '业务幂等键，区分大小写',

    create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP
        COMMENT '资金流水创建时间',

    -- 主键约束
    PRIMARY KEY (id),

    -- 唯一约束：防止重复处理同一笔业务
    CONSTRAINT uk_fund_flow_request
        UNIQUE (account_id, flow_type, request_id),

    -- 普通索引：支持后续资金流水分页查询
    INDEX idx_fund_flow_account_id_id (account_id, id),

    -- 外键约束：关联资金账户，禁止级联删除
    CONSTRAINT fk_fund_flow_account_id
        FOREIGN KEY (account_id)
            REFERENCES trade_sim.fund_account (account_id)
            ON DELETE RESTRICT
            ON UPDATE RESTRICT,

    -- 限制流水类型
    CONSTRAINT chk_fund_flow_type
        CHECK (
            flow_type IN ('INIT', 'DEPOSIT', 'WITHDRAW')
            ),

    -- 禁止零金额流水
    CONSTRAINT chk_fund_flow_amount
        CHECK (amount <> 0.00),

    -- 限制变动前后的余额范围
    CONSTRAINT chk_fund_flow_balance_range
        CHECK (
            balance_before BETWEEN 0.00 AND 1000000000.00
                AND
            balance_after BETWEEN 0.00 AND 1000000000.00
            ),

    -- 保证流水金额计算正确
    CONSTRAINT chk_fund_flow_balance_consistency
        CHECK (
            balance_after = balance_before + amount
            ),

    -- 校验资金变动方向
    CONSTRAINT chk_fund_flow_amount_direction
        CHECK (
            (flow_type IN ('INIT', 'DEPOSIT') AND amount > 0.00)
                OR
            (flow_type = 'WITHDRAW' AND amount < 0.00)
            ),

    -- 禁止空请求ID
    CONSTRAINT chk_fund_flow_request_id
        CHECK (CHAR_LENGTH(TRIM(request_id)) > 0),

    -- 初始化流水必须严格符合业务规则
    CONSTRAINT chk_fund_flow_init
        CHECK (
            flow_type <> 'INIT'
                OR
            (
                request_id = 'INIT'
                    AND balance_before = 0.00
                    AND amount = 1000000.00
                    AND balance_after = 1000000.00
                )
            )

) ENGINE = InnoDB
  DEFAULT CHARACTER SET = utf8mb4
  COLLATE = utf8mb4_0900_ai_ci
    COMMENT = '模拟资金流水表';