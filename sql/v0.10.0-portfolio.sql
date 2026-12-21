-- TradeSim v0.10.0 additive portfolio schema.
-- Apply exactly once, only to the identity-verified trade_sim_test after external backup.
-- This is intentionally not idempotent. Inspect every object after any failure because
-- MySQL DDL commits implicitly. Do not use FOREIGN_KEY_CHECKS=0.

ALTER TABLE trade_execution
    ADD COLUMN allocated_sell_cost DECIMAL(20,4) NULL AFTER commission,
    ADD COLUMN accounting_event_at DATETIME(6) NULL AFTER confirmed_at,
    ADD KEY idx_execution_account_event_time (account_id, accounting_event_at, id),
    ADD CONSTRAINT chk_execution_sell_cost_v010 CHECK (
        (side = 'BUY' AND allocated_sell_cost IS NULL)
        OR (side = 'SELL' AND (allocated_sell_cost IS NULL OR allocated_sell_cost >= 0.0000))
    );

ALTER TABLE fund_flow
    ADD COLUMN accounting_event_at DATETIME(6) NULL AFTER create_time,
    ADD KEY idx_flow_account_event_time (account_id, accounting_event_at, id);

CREATE TABLE portfolio_legacy_sell_cost_watermark (
    singleton_id TINYINT UNSIGNED NOT NULL,
    legacy_max_execution_id BIGINT NOT NULL,
    captured_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (singleton_id),
    CONSTRAINT chk_portfolio_cost_watermark_singleton CHECK (singleton_id = 1),
    CONSTRAINT chk_portfolio_cost_watermark_id CHECK (legacy_max_execution_id >= 0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

INSERT INTO portfolio_legacy_sell_cost_watermark(singleton_id, legacy_max_execution_id)
SELECT 1, COALESCE(MAX(id), 0) FROM trade_execution;

CREATE TABLE portfolio_snapshot_run (
    id BIGINT NOT NULL AUTO_INCREMENT,
    valuation_date DATE NOT NULL,
    status VARCHAR(16) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_bin NOT NULL DEFAULT 'READY',
    fencing_token BIGINT UNSIGNED NOT NULL DEFAULT 0,
    lease_owner CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NULL,
    lease_expires_at DATETIME NULL,
    cursor_account_id BIGINT NOT NULL DEFAULT 0,
    candidate_account_count INT UNSIGNED NOT NULL DEFAULT 0,
    success_count INT UNSIGNED NOT NULL DEFAULT 0,
    failure_count INT UNSIGNED NOT NULL DEFAULT 0,
    waiting_market_count INT UNSIGNED NOT NULL DEFAULT 0,
    skipped_count INT UNSIGNED NOT NULL DEFAULT 0,
    attempt_count INT UNSIGNED NOT NULL DEFAULT 0,
    started_at DATETIME NULL,
    finished_at DATETIME NULL,
    error_summary VARCHAR(1000) NULL,
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    UNIQUE KEY uk_portfolio_run_date (valuation_date),
    UNIQUE KEY uk_portfolio_run_id_date (id, valuation_date),
    KEY idx_portfolio_run_status_lease (status, lease_expires_at, valuation_date),
    CONSTRAINT chk_portfolio_run_status CHECK (
        status IN ('READY','RUNNING','WAITING_DATA','PARTIAL','COMPLETE','FAILED')
    ),
    CONSTRAINT chk_portfolio_run_cursor CHECK (cursor_account_id >= 0),
    CONSTRAINT chk_portfolio_run_counts CHECK (
        success_count + failure_count + waiting_market_count + skipped_count <= candidate_account_count
    ),
    CONSTRAINT chk_portfolio_run_lease CHECK (
        (status = 'RUNNING' AND lease_owner IS NOT NULL AND lease_expires_at IS NOT NULL)
        OR (status <> 'RUNNING' AND lease_owner IS NULL AND lease_expires_at IS NULL)
    ),
    CONSTRAINT chk_portfolio_run_time CHECK (
        (started_at IS NULL OR started_at >= created_at)
        AND (finished_at IS NULL OR (started_at IS NOT NULL AND finished_at >= started_at))
        AND (status NOT IN ('COMPLETE','PARTIAL','FAILED') OR finished_at IS NOT NULL)
    )
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE account_asset_snapshot (
    id BIGINT NOT NULL AUTO_INCREMENT,
    account_id BIGINT NOT NULL,
    snapshot_run_id BIGINT NULL,
    valuation_date DATE NOT NULL,
    revision SMALLINT UNSIGNED NOT NULL,
    supersedes_snapshot_id BIGINT NULL,
    basis_snapshot_id BIGINT NULL,
    valuation_status VARCHAR(16) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_bin NOT NULL,
    is_current TINYINT UNSIGNED NOT NULL DEFAULT 1,
    current_slot TINYINT GENERATED ALWAYS AS (IF(is_current = 1, 1, NULL)) STORED,
    available_balance DECIMAL(18,2) NOT NULL,
    frozen_balance DECIMAL(18,2) NOT NULL,
    cash_assets DECIMAL(20,2) NOT NULL,
    total_market_value DECIMAL(30,4) NULL,
    known_market_value DECIMAL(30,4) NOT NULL,
    total_assets DECIMAL(30,4) NULL,
    remaining_cost DECIMAL(30,4) NOT NULL,
    realized_pnl DECIMAL(30,4) NULL,
    unrealized_pnl DECIMAL(30,4) NULL,
    total_pnl DECIMAL(30,4) NULL,
    net_capital DECIMAL(30,2) NOT NULL,
    external_cash_flow DECIMAL(30,2) NOT NULL DEFAULT 0.00,
    weighted_cash_flow DECIMAL(34,14) NULL,
    daily_return DECIMAL(24,12) NULL,
    cumulative_return DECIMAL(24,12) NULL,
    return_start_date DATE NULL,
    position_count INT UNSIGNED NOT NULL DEFAULT 0,
    unpriced_position_count INT UNSIGNED NOT NULL DEFAULT 0,
    valuation_cutoff_at DATETIME(6) NOT NULL,
    calculated_at DATETIME(6) NOT NULL,
    calculation_version VARCHAR(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_bin NOT NULL,
    revision_reason VARCHAR(1000) NULL,
    created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    PRIMARY KEY (id),
    UNIQUE KEY uk_snapshot_account_date_revision (account_id, valuation_date, revision),
    UNIQUE KEY uk_snapshot_current (account_id, valuation_date, current_slot),
    UNIQUE KEY uk_snapshot_id_account (id, account_id),
    UNIQUE KEY uk_snapshot_id_account_date (id, account_id, valuation_date),
    UNIQUE KEY uk_snapshot_run_account_revision (snapshot_run_id, account_id, revision),
    KEY idx_snapshot_account_history (account_id, valuation_date DESC, is_current, revision DESC),
    KEY idx_snapshot_date_account (valuation_date, account_id, is_current),
    CONSTRAINT fk_snapshot_account FOREIGN KEY (account_id)
        REFERENCES trade_account (id) ON DELETE RESTRICT ON UPDATE RESTRICT,
    CONSTRAINT fk_snapshot_run_date FOREIGN KEY (snapshot_run_id, valuation_date)
        REFERENCES portfolio_snapshot_run (id, valuation_date) ON DELETE RESTRICT ON UPDATE RESTRICT,
    CONSTRAINT fk_snapshot_supersedes FOREIGN KEY (supersedes_snapshot_id, account_id, valuation_date)
        REFERENCES account_asset_snapshot (id, account_id, valuation_date) ON DELETE RESTRICT ON UPDATE RESTRICT,
    CONSTRAINT fk_snapshot_basis FOREIGN KEY (basis_snapshot_id, account_id)
        REFERENCES account_asset_snapshot (id, account_id) ON DELETE RESTRICT ON UPDATE RESTRICT,
    CONSTRAINT chk_snapshot_revision CHECK (
        revision >= 1 AND ((revision = 1 AND supersedes_snapshot_id IS NULL)
            OR (revision > 1 AND supersedes_snapshot_id IS NOT NULL))
    ),
    CONSTRAINT chk_snapshot_status CHECK (
        valuation_status IN ('COMPLETE','ESTIMATED','PARTIAL','UNAVAILABLE')
    ),
    CONSTRAINT chk_snapshot_current CHECK (is_current IN (0,1)),
    CONSTRAINT chk_snapshot_counts CHECK (
        unpriced_position_count <= position_count
    ),
    CONSTRAINT chk_snapshot_cash CHECK (
        available_balance >= 0.00 AND frozen_balance >= 0.00
        AND cash_assets = available_balance + frozen_balance
        AND known_market_value >= 0.0000 AND remaining_cost >= 0.0000
    ),
    CONSTRAINT chk_snapshot_cutoff CHECK (
        DATE(valuation_cutoff_at) = valuation_date AND calculated_at >= valuation_cutoff_at
    ),
    CONSTRAINT chk_snapshot_revision_reason CHECK (
        (revision = 1 AND revision_reason IS NULL)
        OR (revision > 1 AND revision_reason IS NOT NULL AND CHAR_LENGTH(TRIM(revision_reason)) > 0)
    ),
    CONSTRAINT chk_snapshot_amount_completeness CHECK (
        (valuation_status IN ('COMPLETE','ESTIMATED')
            AND unpriced_position_count = 0
            AND total_market_value IS NOT NULL AND total_assets IS NOT NULL
            AND unrealized_pnl IS NOT NULL
            AND total_assets = cash_assets + total_market_value)
        OR (valuation_status IN ('PARTIAL','UNAVAILABLE')
            AND unpriced_position_count > 0
            AND total_market_value IS NULL AND total_assets IS NULL
            AND unrealized_pnl IS NULL AND total_pnl IS NULL
            AND daily_return IS NULL AND cumulative_return IS NULL)
    ),
    CONSTRAINT chk_snapshot_total_pnl CHECK (
        (total_pnl IS NULL AND realized_pnl IS NULL)
        OR (total_pnl = realized_pnl + unrealized_pnl)
    ),
    CONSTRAINT chk_snapshot_accounting_identity CHECK (
        realized_pnl IS NULL OR total_assets IS NULL
        OR total_assets - net_capital = realized_pnl + unrealized_pnl
    )
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE position_valuation_snapshot (
    id BIGINT NOT NULL AUTO_INCREMENT,
    snapshot_id BIGINT NOT NULL,
    account_id BIGINT NOT NULL,
    security_id BIGINT NOT NULL,
    total_quantity BIGINT NOT NULL,
    sellable_quantity BIGINT NOT NULL,
    frozen_quantity BIGINT NOT NULL,
    locked_quantity BIGINT NOT NULL,
    remaining_cost DECIMAL(20,4) NOT NULL,
    valuation_status VARCHAR(16) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_bin NOT NULL,
    valuation_reason VARCHAR(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_bin NULL,
    valuation_price DECIMAL(12,4) NULL,
    price_date DATE NULL,
    price_lag_sessions SMALLINT UNSIGNED NULL,
    price_source VARCHAR(24) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_bin NULL,
    adjustment_flag VARCHAR(8) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_bin NULL,
    price_basis VARCHAR(16) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_bin NOT NULL,
    market_value DECIMAL(24,4) NULL,
    unrealized_pnl DECIMAL(24,4) NULL,
    market_sync_log_id BIGINT NULL,
    created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    PRIMARY KEY (id),
    UNIQUE KEY uk_position_snapshot_security (snapshot_id, security_id),
    KEY idx_position_snapshot_account (account_id, snapshot_id, security_id),
    KEY idx_position_security_snapshot (security_id, snapshot_id),
    CONSTRAINT fk_position_snapshot_owner FOREIGN KEY (snapshot_id, account_id)
        REFERENCES account_asset_snapshot (id, account_id) ON DELETE RESTRICT ON UPDATE RESTRICT,
    CONSTRAINT fk_position_snapshot_security FOREIGN KEY (security_id)
        REFERENCES security (id) ON DELETE RESTRICT ON UPDATE RESTRICT,
    CONSTRAINT fk_position_snapshot_sync FOREIGN KEY (market_sync_log_id)
        REFERENCES market_sync_log (id) ON DELETE RESTRICT ON UPDATE RESTRICT,
    CONSTRAINT chk_position_snapshot_quantity CHECK (
        total_quantity > 0 AND sellable_quantity >= 0 AND frozen_quantity >= 0 AND locked_quantity >= 0
        AND total_quantity = sellable_quantity + frozen_quantity + locked_quantity
    ),
    CONSTRAINT chk_position_snapshot_cost CHECK (remaining_cost >= 0.0000),
    CONSTRAINT chk_position_snapshot_status CHECK (
        valuation_status IN ('COMPLETE','ESTIMATED','UNAVAILABLE')
    ),
    CONSTRAINT chk_position_snapshot_basis CHECK (price_basis IN ('UNADJUSTED','UNKNOWN')),
    CONSTRAINT chk_position_snapshot_reason CHECK (
        (valuation_status = 'COMPLETE' AND valuation_reason IS NULL)
        OR (valuation_status = 'ESTIMATED' AND valuation_reason = 'HALTED_STALE')
        OR (valuation_status = 'UNAVAILABLE' AND valuation_reason IN (
            'BAR_MISSING','SYNC_INCOMPLETE','STALE_LIMIT_EXCEEDED','DELISTED',
            'CALENDAR_GAP','INVALID_BAR','PRICE_BASIS_UNKNOWN'
        ))
    ),
    CONSTRAINT chk_position_snapshot_price_fields CHECK (
        (valuation_status IN ('COMPLETE','ESTIMATED')
            AND price_basis = 'UNADJUSTED'
            AND valuation_price IS NOT NULL AND valuation_price > 0.0000
            AND price_date IS NOT NULL AND price_lag_sessions IS NOT NULL
            AND price_source IS NOT NULL AND market_value IS NOT NULL AND unrealized_pnl IS NOT NULL
            AND market_value = ROUND(total_quantity * valuation_price, 4)
            AND unrealized_pnl = market_value - remaining_cost
            AND ((valuation_status = 'COMPLETE' AND price_lag_sessions = 0
                    AND valuation_reason IS NULL)
                OR (valuation_status = 'ESTIMATED' AND price_lag_sessions BETWEEN 1 AND 20
                    AND valuation_reason = 'HALTED_STALE')))
        OR (valuation_status = 'UNAVAILABLE'
            AND valuation_price IS NULL AND price_date IS NULL AND price_lag_sessions IS NULL
            AND market_value IS NULL AND unrealized_pnl IS NULL AND valuation_reason IS NOT NULL)
    )
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
