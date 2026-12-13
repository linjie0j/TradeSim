-- TradeSim v0.8.0 candidate. Select and verify the schema externally.
-- Offline only. Require audited zero-freeze history, backup and stop-on-error.
-- G: session-local gate. On any error disconnect and inspect before resuming.
CREATE TEMPORARY TABLE ts080_history_guard (
    ok INT NOT NULL,
    CONSTRAINT chk_ts080_history CHECK (ok = 1)
);

INSERT INTO ts080_history_guard (ok)
WITH chain AS (
    SELECT account_id, flow_type, amount, balance_before, balance_after,
           LAG(balance_after) OVER (PARTITION BY account_id ORDER BY id) AS prev_balance,
           LEAD(id) OVER (PARTITION BY account_id ORDER BY id) AS next_id
    FROM fund_flow
)
SELECT IF(
    @@foreign_key_checks = 1
    AND NOT EXISTS (SELECT 1 FROM fund_account WHERE frozen_balance <> 0)
    AND NOT EXISTS (
        SELECT 1 FROM chain c LEFT JOIN fund_account a USING (account_id)
        WHERE a.account_id IS NULL OR c.flow_type NOT IN ('INIT','DEPOSIT','WITHDRAW')
           OR (c.prev_balance IS NULL) <> (c.flow_type = 'INIT')
           OR c.balance_before <> COALESCE(c.prev_balance, 0)
           OR c.balance_after <> c.balance_before + c.amount
           OR (c.next_id IS NULL AND c.balance_after <> a.available_balance)
    )
    AND NOT EXISTS (
        SELECT 1 FROM fund_account a
        WHERE NOT EXISTS (SELECT 1 FROM fund_flow f WHERE f.account_id = a.account_id)
    ), 1, 0);

DROP TEMPORARY TABLE ts080_history_guard;

-- A: non-repeatable. Keep the composite parent key unique for standard FKs.
CREATE TABLE trade_order (
    id BIGINT NOT NULL AUTO_INCREMENT,
    account_id BIGINT NOT NULL,
    security_id BIGINT NOT NULL,
    side VARCHAR(16) COLLATE utf8mb4_0900_bin NOT NULL,
    order_type VARCHAR(16) COLLATE utf8mb4_0900_bin NOT NULL,
    order_price DECIMAL(12,2) NOT NULL,
    order_quantity INT NOT NULL,
    order_amount DECIMAL(18,2) NOT NULL,
    estimated_fee DECIMAL(18,2) NOT NULL,
    frozen_amount DECIMAL(18,2) NOT NULL COMMENT 'Initial reserve, retained after closure',
    status VARCHAR(16) COLLATE utf8mb4_0900_bin NOT NULL,
    request_id VARCHAR(64) COLLATE utf8mb4_0900_bin NOT NULL,
    trade_date DATE NOT NULL,
    expire_time DATETIME NOT NULL,
    create_time DATETIME NOT NULL,
    update_time DATETIME NOT NULL,
    close_time DATETIME NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_order_request (account_id, request_id),
    UNIQUE KEY uk_order_owner (account_id, id),
    KEY idx_order_date (account_id, trade_date, id),
    KEY idx_order_status_date (account_id, status, trade_date, id),
    KEY idx_order_expiry (status, expire_time, id),
    KEY idx_order_security (security_id),
    CONSTRAINT fk_order_account FOREIGN KEY (account_id)
        REFERENCES trade_account (id) ON DELETE RESTRICT ON UPDATE RESTRICT,
    CONSTRAINT fk_order_security FOREIGN KEY (security_id)
        REFERENCES security (id) ON DELETE RESTRICT ON UPDATE RESTRICT,
    CONSTRAINT chk_order_side CHECK (side = 'BUY'),
    CONSTRAINT chk_order_type CHECK (order_type = 'LIMIT'),
    CONSTRAINT chk_order_price CHECK (order_price BETWEEN 0.01 AND 9997000.89),
    CONSTRAINT chk_order_qty CHECK (order_quantity BETWEEN 100 AND 1000000),
    CONSTRAINT chk_order_amount CHECK (order_amount = order_price * order_quantity),
    CONSTRAINT chk_order_fee CHECK (
        estimated_fee = GREATEST(5.00, CEILING(order_amount * 0.03) * 0.01)
    ),
    CONSTRAINT chk_order_frozen CHECK (
        frozen_amount = order_amount + estimated_fee AND frozen_amount <= 1000000000.00
    ),
    CONSTRAINT chk_order_request CHECK (
        CHAR_LENGTH(request_id) = 36 AND
        REGEXP_LIKE(request_id, '^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$', 'c')
    ),
    CONSTRAINT chk_order_status CHECK (status IN ('PENDING','CANCELED','EXPIRED')),
    CONSTRAINT chk_order_day CHECK (
        DATE(create_time) = trade_date AND expire_time = TIMESTAMP(trade_date, '15:00:00')
        AND ((TIME(create_time) >= '09:30:00' AND TIME(create_time) < '11:30:00')
          OR (TIME(create_time) >= '13:00:00' AND TIME(create_time) < '15:00:00'))
    ),
    CONSTRAINT chk_order_close CHECK (
        (status = 'PENDING' AND close_time IS NULL AND update_time = create_time)
        OR (close_time IS NOT NULL AND close_time >= create_time AND update_time = close_time
            AND ((status = 'CANCELED' AND close_time < expire_time)
              OR (status = 'EXPIRED' AND close_time >= expire_time)))
    )
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- B: replace both old checks in ONE atomic ALTER. Zero defaults bridge v0.7 writers
-- only until cutover. Require explicit snapshots and remove defaults before order traffic.
ALTER TABLE fund_flow
    ADD COLUMN order_id BIGINT NULL,
    ADD COLUMN frozen_before DECIMAL(18,2) NOT NULL DEFAULT 0.00,
    ADD COLUMN frozen_after DECIMAL(18,2) NOT NULL DEFAULT 0.00,
    ADD UNIQUE KEY uk_flow_order_type (account_id, order_id, flow_type),
    ADD CONSTRAINT fk_flow_order_owner FOREIGN KEY (account_id, order_id)
        REFERENCES trade_order (account_id, id) ON DELETE RESTRICT ON UPDATE RESTRICT,
    DROP CHECK chk_fund_flow_type,
    DROP CHECK chk_fund_flow_amount_direction,
    ADD CONSTRAINT chk_flow_type_v8 CHECK (
        flow_type IN ('INIT','DEPOSIT','WITHDRAW','ORDER_FREEZE','ORDER_UNFREEZE')
    ),
    ADD CONSTRAINT chk_flow_direction_v8 CHECK (
        (flow_type IN ('INIT','DEPOSIT','ORDER_UNFREEZE') AND amount > 0.00)
        OR (flow_type IN ('WITHDRAW','ORDER_FREEZE') AND amount < 0.00)
    ),
    ADD CONSTRAINT chk_flow_total CHECK (
        frozen_before >= 0.00 AND frozen_after >= 0.00
        AND balance_before + frozen_before <= 1000000000.00
        AND balance_after + frozen_after <= 1000000000.00
    ),
    ADD CONSTRAINT chk_flow_reserve CHECK (
        (flow_type IN ('INIT','DEPOSIT','WITHDRAW') AND order_id IS NULL
            AND frozen_before = frozen_after AND (flow_type <> 'INIT' OR frozen_before = 0.00))
        OR (flow_type IN ('ORDER_FREEZE','ORDER_UNFREEZE') AND order_id IS NOT NULL
            AND frozen_after = frozen_before - amount)
    );
