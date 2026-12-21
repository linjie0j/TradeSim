-- TradeSim v0.10.0 Phase 6.2 approved isolated increment.
-- Apply only after the v0.10.0 snapshot publication DDL with snapshot writers stopped.
-- This file does not alter keys, indexes, amounts, positions, or publication pointers.
ALTER TABLE account_asset_snapshot
  ADD daily_return_reason VARCHAR(32) CHARACTER SET ascii COLLATE ascii_bin NULL,
  ADD cumulative_return_reason VARCHAR(32) CHARACTER SET ascii COLLATE ascii_bin NULL,
  DROP CHECK chk_return_quality,
  ADD CONSTRAINT chk_return_quality CHECK (
    daily_estimated IN (0,1) AND cumulative_estimated IN (0,1)
    AND (daily_estimated=0 OR daily_return IS NOT NULL)
    AND (cumulative_estimated=0 OR cumulative_return IS NOT NULL)
    AND (daily_estimated <= cumulative_estimated OR cumulative_return_reason <=> 'RETURN_OUT_OF_RANGE')
    AND (daily_return_reason IS NULL OR (
      daily_return IS NULL AND daily_return_reason = 'RETURN_OUT_OF_RANGE'
      AND cumulative_return IS NULL AND cumulative_return_reason <=> 'RETURN_OUT_OF_RANGE'))
    AND (cumulative_return_reason IS NULL OR (
      cumulative_return IS NULL AND cumulative_return_reason = 'RETURN_OUT_OF_RANGE'
      AND (daily_return IS NOT NULL OR daily_return_reason <=> 'RETURN_OUT_OF_RANGE')))
  ),
  ADD CONSTRAINT chk_snapshot_daily_return_reason CHECK (
    daily_return_reason IS NULL OR (
      daily_return IS NULL AND daily_return_reason = 'RETURN_OUT_OF_RANGE'
      AND valuation_status IN ('COMPLETE','ESTIMATED')
      AND basis_snapshot_id IS NOT NULL)),
  ADD CONSTRAINT chk_snapshot_cumulative_return_reason CHECK (
    cumulative_return_reason IS NULL OR (
      cumulative_return IS NULL AND cumulative_return_reason = 'RETURN_OUT_OF_RANGE'
      AND valuation_status IN ('COMPLETE','ESTIMATED')
      AND basis_snapshot_id IS NOT NULL));
