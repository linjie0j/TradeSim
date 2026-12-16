-- TradeSim v0.9.0 isolated test migration. Apply ONLY to trade_sim_test after backup and baseline checks.
-- Requires no PENDING v0.8.0 orders; existing terminal orders retain NULL target_trade_date.
-- A SUCCESS DAILY_BAR log covering the target date and completeness are application invariants.

DELIMITER //
CREATE PROCEDURE assert_v090_preconditions()
BEGIN
    IF DATABASE() <> 'trade_sim_test' THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'v0.9 migration is restricted to trade_sim_test';
    END IF;
    IF EXISTS (SELECT 1 FROM trade_order WHERE status = 'PENDING') THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'resolve v0.8 pending orders before v0.9 migration';
    END IF;
END//
DELIMITER ;
CALL assert_v090_preconditions();
DROP PROCEDURE assert_v090_preconditions;

ALTER TABLE trade_order
    ADD COLUMN target_trade_date DATE NULL AFTER trade_date,
    ADD KEY idx_order_target_match (status,target_trade_date,id),
    DROP CHECK chk_order_side,
    DROP CHECK chk_order_status,
    DROP CHECK chk_order_day,
    DROP CHECK chk_order_close,
    ADD CONSTRAINT chk_order_side CHECK (side IN ('BUY','SELL')),
    ADD CONSTRAINT chk_order_status CHECK (status IN ('PENDING','FILLED','CANCELED','EXPIRED')),
    ADD CONSTRAINT chk_order_target_day CHECK (
        (target_trade_date IS NULL AND status <> 'PENDING')
        OR (target_trade_date IS NOT NULL AND target_trade_date > trade_date)
    ),
    ADD CONSTRAINT chk_order_lifecycle_v9 CHECK (
        (status = 'PENDING' AND close_time IS NULL AND update_time = create_time)
        OR (status IN ('FILLED','CANCELED','EXPIRED') AND close_time IS NOT NULL
            AND close_time >= create_time AND update_time = close_time)
    );

CREATE TABLE trade_execution (
    id BIGINT NOT NULL AUTO_INCREMENT,
    order_id BIGINT NOT NULL,
    account_id BIGINT NOT NULL,
    security_id BIGINT NOT NULL,
    side VARCHAR(16) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_bin NOT NULL,
    quantity INT NOT NULL,
    price DECIMAL(12,4) NOT NULL,
    amount DECIMAL(18,2) NOT NULL,
    commission DECIMAL(18,2) NOT NULL,
    market_trade_date DATE NOT NULL,
    market_sync_log_id BIGINT NOT NULL,
    confirmed_at DATETIME NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_execution_order (order_id),
    UNIQUE KEY uk_execution_owner (account_id,id),
    UNIQUE KEY uk_execution_flow_owner (account_id,order_id,id),
    UNIQUE KEY uk_execution_position_owner (id,account_id,security_id),
    KEY idx_execution_account_time (account_id,confirmed_at,id),
    KEY idx_execution_security_date (security_id,market_trade_date,id),
    CONSTRAINT fk_execution_order_owner FOREIGN KEY (account_id,order_id)
        REFERENCES trade_order (account_id,id) ON DELETE RESTRICT ON UPDATE RESTRICT,
    CONSTRAINT fk_execution_account FOREIGN KEY (account_id)
        REFERENCES trade_account (id) ON DELETE RESTRICT ON UPDATE RESTRICT,
    CONSTRAINT fk_execution_security FOREIGN KEY (security_id)
        REFERENCES security (id) ON DELETE RESTRICT ON UPDATE RESTRICT,
    CONSTRAINT fk_execution_sync_log FOREIGN KEY (market_sync_log_id)
        REFERENCES market_sync_log (id) ON DELETE RESTRICT ON UPDATE RESTRICT,
    CONSTRAINT chk_execution_side CHECK (side IN ('BUY','SELL')),
    CONSTRAINT chk_execution_quantity CHECK (quantity > 0),
    CONSTRAINT chk_execution_price CHECK (price > 0),
    CONSTRAINT chk_execution_amount CHECK (amount = ROUND(price * quantity,2)),
    CONSTRAINT chk_execution_commission CHECK (
        commission = GREATEST(5.00, CEILING(amount * 0.0003 * 100) / 100)
    )
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE trade_position (
    id BIGINT NOT NULL AUTO_INCREMENT,
    account_id BIGINT NOT NULL,
    security_id BIGINT NOT NULL,
    total_quantity BIGINT NOT NULL,
    available_quantity BIGINT NOT NULL,
    frozen_quantity BIGINT NOT NULL,
    t1_locked_quantity BIGINT NOT NULL,
    cost_amount DECIMAL(20,4) NOT NULL,
    create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    UNIQUE KEY uk_position_account_security (account_id,security_id),
    UNIQUE KEY uk_position_owner (account_id,id),
    KEY idx_position_security (security_id,account_id),
    CONSTRAINT fk_position_account FOREIGN KEY (account_id)
        REFERENCES trade_account (id) ON DELETE RESTRICT ON UPDATE RESTRICT,
    CONSTRAINT fk_position_security FOREIGN KEY (security_id)
        REFERENCES security (id) ON DELETE RESTRICT ON UPDATE RESTRICT,
    CONSTRAINT chk_position_quantities CHECK (
        total_quantity >= 0 AND available_quantity >= 0 AND frozen_quantity >= 0
        AND t1_locked_quantity >= 0
        AND total_quantity = available_quantity + frozen_quantity + t1_locked_quantity
    ),
    CONSTRAINT chk_position_cost CHECK (cost_amount >= 0 AND (total_quantity > 0 OR cost_amount = 0))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE position_t1_release (
    id BIGINT NOT NULL AUTO_INCREMENT,
    execution_id BIGINT NOT NULL,
    account_id BIGINT NOT NULL,
    security_id BIGINT NOT NULL,
    release_date DATE NOT NULL,
    quantity BIGINT NOT NULL,
    status VARCHAR(16) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_bin NOT NULL DEFAULT 'PENDING',
    released_at DATETIME NULL,
    create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    UNIQUE KEY uk_t1_release_execution (execution_id),
    KEY idx_t1_release_due (status,release_date,account_id,security_id,id),
    CONSTRAINT fk_t1_release_execution_owner FOREIGN KEY (execution_id,account_id,security_id)
        REFERENCES trade_execution (id,account_id,security_id) ON DELETE RESTRICT ON UPDATE RESTRICT,
    CONSTRAINT fk_t1_release_position FOREIGN KEY (account_id,security_id)
        REFERENCES trade_position (account_id,security_id) ON DELETE RESTRICT ON UPDATE RESTRICT,
    CONSTRAINT chk_t1_release_quantity CHECK (quantity > 0),
    CONSTRAINT chk_t1_release_status CHECK (
        (status='PENDING' AND released_at IS NULL) OR (status='RELEASED' AND released_at IS NOT NULL)
    )
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

ALTER TABLE fund_flow
    ADD COLUMN execution_id BIGINT NULL AFTER order_id,
    ADD COLUMN settlement_amount DECIMAL(18,2) NOT NULL DEFAULT 0.00 AFTER amount,
    ADD UNIQUE KEY uk_flow_execution (account_id,execution_id),
    ADD CONSTRAINT fk_flow_execution_owner FOREIGN KEY (account_id,execution_id)
        REFERENCES trade_execution (account_id,id) ON DELETE RESTRICT ON UPDATE RESTRICT,
    ADD CONSTRAINT fk_flow_execution_order FOREIGN KEY (account_id,order_id,execution_id)
        REFERENCES trade_execution (account_id,order_id,id) ON DELETE RESTRICT ON UPDATE RESTRICT,
    DROP CHECK chk_flow_type_v8,
    DROP CHECK chk_flow_direction_v8,
    DROP CHECK chk_flow_reserve,
    DROP CHECK chk_fund_flow_amount,
    ADD CONSTRAINT chk_flow_type_v9 CHECK (
        flow_type IN ('INIT','DEPOSIT','WITHDRAW','ORDER_FREEZE','ORDER_UNFREEZE',
                      'BUY_SETTLEMENT','SELL_SETTLEMENT')
    ),
    ADD CONSTRAINT chk_flow_direction_v9 CHECK (
        (flow_type IN ('INIT','DEPOSIT','ORDER_UNFREEZE','SELL_SETTLEMENT') AND amount > 0.00)
        OR (flow_type IN ('WITHDRAW','ORDER_FREEZE') AND amount < 0.00)
        OR (flow_type='BUY_SETTLEMENT' AND amount=0.00)
    ),
    ADD CONSTRAINT chk_flow_links_v9 CHECK (
        (flow_type IN ('INIT','DEPOSIT','WITHDRAW') AND order_id IS NULL AND execution_id IS NULL)
        OR (flow_type IN ('ORDER_FREEZE','ORDER_UNFREEZE') AND order_id IS NOT NULL AND execution_id IS NULL)
        OR (flow_type IN ('BUY_SETTLEMENT','SELL_SETTLEMENT') AND order_id IS NOT NULL AND execution_id IS NOT NULL)
    ),
    ADD CONSTRAINT chk_flow_amount_v9 CHECK (amount <> 0.00 OR flow_type='BUY_SETTLEMENT'),
    ADD CONSTRAINT chk_flow_reserve_v9 CHECK (
        frozen_before >= 0.00 AND frozen_after >= 0.00
        AND balance_before + frozen_before <= 1000000000.00
        AND balance_after + frozen_after <= 1000000000.00
        AND (
            (flow_type IN ('INIT','DEPOSIT','WITHDRAW') AND frozen_before=frozen_after
                AND (flow_type <> 'INIT' OR frozen_before=0.00))
            OR (flow_type IN ('ORDER_FREEZE','ORDER_UNFREEZE') AND frozen_after=frozen_before-amount)
            OR (flow_type='BUY_SETTLEMENT' AND settlement_amount > 0.00
                AND frozen_before-frozen_after=settlement_amount AND balance_after=balance_before)
            OR (flow_type='SELL_SETTLEMENT' AND settlement_amount=amount
                AND frozen_after=frozen_before AND balance_after=balance_before+amount)
        )
    );










