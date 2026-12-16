-- One-time delta after v0.9.0-trading.sql. Verify old definitions and backup first.
-- Atomic InnoDB DDL; implicit commit. Do not rerun on an upgraded schema.
ALTER TABLE trade_sim_test.trade_order
    DROP CHECK chk_order_qty,
    DROP CHECK chk_order_frozen,
    ADD CONSTRAINT chk_order_qty CHECK (
        (side='BUY' AND order_quantity BETWEEN 100 AND 1000000)
        OR (side='SELL' AND order_quantity BETWEEN 1 AND 1000000)
    ) ENFORCED,
    ADD CONSTRAINT chk_order_frozen CHECK (
        (side='BUY' AND frozen_amount=order_amount+estimated_fee AND frozen_amount<=1000000000.00)
        OR (side='SELL' AND frozen_amount=0.00)
    ) ENFORCED;
