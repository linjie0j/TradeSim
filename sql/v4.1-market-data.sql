USE trade_sim_test;

-- =====================================================
-- 1. security：证券基础信息表
-- =====================================================

CREATE TABLE security
(
    id BIGINT NOT NULL AUTO_INCREMENT
        COMMENT '证券内部ID',

    code CHAR(6) NOT NULL
        COMMENT '六位证券代码',

    name VARCHAR(64) NOT NULL
        COMMENT '证券名称',

    exchange VARCHAR(8)
           COLLATE utf8mb4_0900_as_cs
        NOT NULL
        COMMENT '交易所：SSE、SZSE',

    board VARCHAR(16)
           COLLATE utf8mb4_0900_as_cs
        NOT NULL
        COMMENT '板块：MAIN、STAR、CHINEXT',

    security_type VARCHAR(16)
           COLLATE utf8mb4_0900_as_cs
        NOT NULL
        COMMENT '证券类型：STOCK',

    listing_status VARCHAR(16)
           COLLATE utf8mb4_0900_as_cs
        NOT NULL
        COMMENT '上市状态：LISTED、DELISTED',

    current_st_status VARCHAR(16)
           COLLATE utf8mb4_0900_as_cs
        NOT NULL DEFAULT 'UNKNOWN'
        COMMENT '当前ST状态：UNKNOWN、NORMAL、ST',

    st_status_date DATE NULL DEFAULT NULL
        COMMENT '当前ST状态最后一次被有效日线确认的交易日期',

    list_date DATE NULL DEFAULT NULL
        COMMENT '上市日期',

    delist_date DATE NULL DEFAULT NULL
        COMMENT '退市日期',

    data_source VARCHAR(24)
        NOT NULL DEFAULT 'BAOSTOCK'
        COMMENT '数据来源',

    last_sync_time DATETIME
        NOT NULL DEFAULT CURRENT_TIMESTAMP
        COMMENT '最近同步时间',

    create_time DATETIME
        NOT NULL DEFAULT CURRENT_TIMESTAMP
        COMMENT '创建时间',

    update_time DATETIME
        NOT NULL DEFAULT CURRENT_TIMESTAMP
        ON UPDATE CURRENT_TIMESTAMP
        COMMENT '更新时间',

    PRIMARY KEY (id),

    CONSTRAINT uk_security_exchange_code
        UNIQUE (exchange, code),

    INDEX idx_security_code (code),

    INDEX idx_security_name (name),

    INDEX idx_security_list_filter
        (listing_status, current_st_status, exchange, board, code),

    CONSTRAINT chk_security_name
        CHECK (CHAR_LENGTH(TRIM(name)) > 0),

    CONSTRAINT chk_security_exchange
        CHECK (exchange IN ('SSE', 'SZSE')),

    CONSTRAINT chk_security_board_exchange
        CHECK (
            (exchange = 'SSE' AND board IN ('MAIN', 'STAR'))
                OR
            (exchange = 'SZSE' AND board IN ('MAIN', 'CHINEXT'))
            ),

    CONSTRAINT chk_security_type
        CHECK (security_type = 'STOCK'),

    CONSTRAINT chk_security_listing_status
        CHECK (listing_status IN ('LISTED', 'DELISTED')),

    CONSTRAINT chk_security_st_status
        CHECK (
            current_st_status IN ('UNKNOWN', 'NORMAL', 'ST')
            ),

    CONSTRAINT chk_security_st_status_date
        CHECK (
            (
                current_st_status = 'UNKNOWN'
                    AND st_status_date IS NULL
                )
                OR
            (
                current_st_status IN ('NORMAL', 'ST')
                    AND st_status_date IS NOT NULL
                )
            ),

    CONSTRAINT chk_security_listing_dates
        CHECK (
            list_date IS NULL
                OR delist_date IS NULL
                OR delist_date >= list_date
            )

) ENGINE = InnoDB
  DEFAULT CHARACTER SET = utf8mb4
  COLLATE = utf8mb4_0900_ai_ci
    COMMENT = '证券基础信息表';


-- =====================================================
-- 2. security_daily_bar：证券日线行情表
-- =====================================================

CREATE TABLE security_daily_bar
(
    security_id BIGINT NOT NULL
        COMMENT '证券内部ID',

    trade_date DATE NOT NULL
        COMMENT '交易日期',

    open_price DECIMAL(12,4) NOT NULL
        COMMENT '开盘价，人民币元',

    high_price DECIMAL(12,4) NOT NULL
        COMMENT '最高价，人民币元',

    low_price DECIMAL(12,4) NOT NULL
        COMMENT '最低价，人民币元',

    close_price DECIMAL(12,4) NOT NULL
        COMMENT '收盘价，人民币元',

    pre_close_price DECIMAL(12,4) NULL DEFAULT NULL
        COMMENT '交易所前收盘参考价，人民币元',

    volume BIGINT NOT NULL
        COMMENT '成交量，单位股',

    amount DECIMAL(20,4) NOT NULL
        COMMENT '成交额，人民币元',

    change_percent DECIMAL(10,6) NULL DEFAULT NULL
        COMMENT '涨跌幅，单位百分数',

    trade_status TINYINT NOT NULL
        COMMENT '交易状态：0停牌，1正常交易',

    is_st TINYINT NULL DEFAULT NULL
        COMMENT '历史ST状态：0正常，1ST，NULL未知',

    data_source VARCHAR(24)
        NOT NULL DEFAULT 'BAOSTOCK'
        COMMENT '数据来源',

    create_time DATETIME
        NOT NULL DEFAULT CURRENT_TIMESTAMP
        COMMENT '首次入库时间',

    update_time DATETIME
        NOT NULL DEFAULT CURRENT_TIMESTAMP
        ON UPDATE CURRENT_TIMESTAMP
        COMMENT '最近更新时间',

    PRIMARY KEY (security_id, trade_date),

    INDEX idx_daily_bar_trade_date_security_id
        (trade_date, security_id),

    CONSTRAINT fk_daily_bar_security_id
        FOREIGN KEY (security_id)
            REFERENCES security (id)
            ON DELETE RESTRICT
            ON UPDATE RESTRICT,

    CONSTRAINT chk_daily_bar_open_price
        CHECK (open_price > 0),

    CONSTRAINT chk_daily_bar_high_price
        CHECK (high_price > 0),

    CONSTRAINT chk_daily_bar_low_price
        CHECK (low_price > 0),

    CONSTRAINT chk_daily_bar_close_price
        CHECK (close_price > 0),

    CONSTRAINT chk_daily_bar_pre_close_price
        CHECK (
            pre_close_price IS NULL
                OR pre_close_price > 0
            ),

    CONSTRAINT chk_daily_bar_ohlc
        CHECK (
            high_price >= open_price
                AND high_price >= low_price
                AND high_price >= close_price
                AND low_price <= open_price
                AND low_price <= close_price
            ),

    CONSTRAINT chk_daily_bar_volume
        CHECK (volume >= 0),

    CONSTRAINT chk_daily_bar_amount
        CHECK (amount >= 0),

    CONSTRAINT chk_daily_bar_trade_status
        CHECK (trade_status IN (0, 1)),

    CONSTRAINT chk_daily_bar_is_st
        CHECK (
            is_st IS NULL
                OR is_st IN (0, 1)
            )

) ENGINE = InnoDB
  DEFAULT CHARACTER SET = utf8mb4
  COLLATE = utf8mb4_0900_ai_ci
    COMMENT = '证券日线行情表';


-- =====================================================
-- 3. market_trade_calendar：市场交易日历表
-- =====================================================

CREATE TABLE market_trade_calendar
(
    market_code VARCHAR(16)
                    COLLATE utf8mb4_0900_as_cs
                           NOT NULL DEFAULT 'CN_A'
        COMMENT '市场代码：CN_A',

    calendar_date DATE NOT NULL
        COMMENT '自然日',

    is_trading_day TINYINT NOT NULL
        COMMENT '是否交易日：0否，1是',

    data_source VARCHAR(24)
                           NOT NULL DEFAULT 'BAOSTOCK'
        COMMENT '数据来源',

    last_sync_time DATETIME
                           NOT NULL DEFAULT CURRENT_TIMESTAMP
        COMMENT '最近同步时间',

    create_time DATETIME
                           NOT NULL DEFAULT CURRENT_TIMESTAMP
        COMMENT '创建时间',

    update_time DATETIME
                           NOT NULL DEFAULT CURRENT_TIMESTAMP
        ON UPDATE CURRENT_TIMESTAMP
        COMMENT '更新时间',

    PRIMARY KEY (market_code, calendar_date),

    CONSTRAINT chk_market_calendar_market
        CHECK (market_code = 'CN_A'),

    CONSTRAINT chk_market_calendar_trading_day
        CHECK (is_trading_day IN (0, 1))

) ENGINE = InnoDB
  DEFAULT CHARACTER SET = utf8mb4
  COLLATE = utf8mb4_0900_ai_ci
    COMMENT = '市场交易日历表';


-- =====================================================
-- 4. market_sync_log：行情同步日志表
-- =====================================================

CREATE TABLE market_sync_log
(
    id BIGINT NOT NULL AUTO_INCREMENT
        COMMENT '同步任务ID',

    task_type VARCHAR(32)
           COLLATE utf8mb4_0900_as_cs
              NOT NULL
        COMMENT '任务类型：SECURITY_BASIC、TRADE_CALENDAR、DAILY_BAR',

    data_source VARCHAR(24)
              NOT NULL DEFAULT 'BAOSTOCK'
        COMMENT '数据来源',

    trigger_type VARCHAR(16)
           COLLATE utf8mb4_0900_as_cs
              NOT NULL
        COMMENT '触发方式：INITIAL、SCHEDULED、MANUAL',

    target_start_date DATE NULL DEFAULT NULL
        COMMENT '目标开始日期',

    target_end_date DATE NULL DEFAULT NULL
        COMMENT '目标结束日期',

    status VARCHAR(16)
           COLLATE utf8mb4_0900_as_cs
        NOT NULL DEFAULT 'RUNNING'
        COMMENT '任务状态：RUNNING、SUCCESS、PARTIAL、FAILED',

    source_record_count INT
        NOT NULL DEFAULT 0
        COMMENT '数据源实际返回的记录总数',

    imported_count INT
        NOT NULL DEFAULT 0
        COMMENT '成功提交数据库的记录数',

    rejected_count INT
        NOT NULL DEFAULT 0
        COMMENT '数据格式或业务校验失败的记录数',

    filtered_count INT
        NOT NULL DEFAULT 0
        COMMENT '合法但不属于当前支持范围的记录数',

    process_exit_code INT NULL DEFAULT NULL
        COMMENT 'Python进程退出码',

    error_summary VARCHAR(1000) NULL DEFAULT NULL
        COMMENT '错误摘要',

    started_at DATETIME
        NOT NULL DEFAULT CURRENT_TIMESTAMP
        COMMENT '任务开始时间',

    finished_at DATETIME NULL DEFAULT NULL
        COMMENT '任务结束时间',

    PRIMARY KEY (id),

    INDEX idx_market_sync_task_started
        (task_type, started_at),

    INDEX idx_market_sync_status_started
        (status, started_at),

    CONSTRAINT chk_market_sync_task_type
        CHECK (
            task_type IN (
                          'SECURITY_BASIC',
                          'TRADE_CALENDAR',
                          'DAILY_BAR'
                )
            ),

    CONSTRAINT chk_market_sync_trigger
        CHECK (
            trigger_type IN (
                             'INITIAL',
                             'SCHEDULED',
                             'MANUAL'
                )
            ),

    CONSTRAINT chk_market_sync_status
        CHECK (
            status IN (
                       'RUNNING',
                       'SUCCESS',
                       'PARTIAL',
                       'FAILED'
                )
            ),

    CONSTRAINT chk_market_sync_counts
        CHECK (
            source_record_count >= 0
                AND imported_count >= 0
                AND rejected_count >= 0
                AND filtered_count >= 0
            ),

    CONSTRAINT chk_market_sync_dates
        CHECK (
            (
                target_start_date IS NULL
                    AND target_end_date IS NULL
                )
                OR
            (
                target_start_date IS NOT NULL
                    AND target_end_date IS NOT NULL
                    AND target_start_date <= target_end_date
                )
            ),

    CONSTRAINT chk_market_sync_finished_time
        CHECK (
            finished_at IS NULL
                OR finished_at >= started_at
            ),

    CONSTRAINT chk_market_sync_status_time
        CHECK (
            (
                status = 'RUNNING'
                    AND finished_at IS NULL
                )
                OR
            (
                status IN ('SUCCESS', 'PARTIAL', 'FAILED')
                    AND finished_at IS NOT NULL
                )
            )

) ENGINE = InnoDB
  DEFAULT CHARACTER SET = utf8mb4
  COLLATE = utf8mb4_0900_ai_ci
    COMMENT = '市场数据同步任务日志表';