-- Run after v0.8.0-order-fund.sql, with old writers stopped and explicit snapshots deployed.
-- Verify the selected schema, strict mode, historical snapshots and both NOT NULL columns first.
-- Atomic DDL. Verify both defaults are NULL in information_schema.columns before enabling orders.
ALTER TABLE fund_flow
    ALTER COLUMN frozen_before DROP DEFAULT,
    ALTER COLUMN frozen_after DROP DEFAULT;
