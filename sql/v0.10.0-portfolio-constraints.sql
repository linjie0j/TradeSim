-- Apply once after the two portfolio and price-basis migrations.
ALTER TABLE account_asset_snapshot
 ADD CONSTRAINT chk_snapshot_complete_pnl CHECK (
   valuation_status NOT IN ('COMPLETE','ESTIMATED') OR
   (realized_pnl IS NOT NULL AND total_pnl IS NOT NULL AND unrealized_pnl IS NOT NULL
    AND total_assets IS NOT NULL AND total_market_value IS NOT NULL
    AND total_pnl = total_assets - net_capital AND total_pnl = realized_pnl + unrealized_pnl)
 );

ALTER TABLE position_valuation_snapshot
 DROP CHECK chk_position_snapshot_quantity,
 MODIFY sellable_quantity BIGINT NULL,
 MODIFY frozen_quantity BIGINT NULL,
 MODIFY locked_quantity BIGINT NULL,
 ADD CONSTRAINT chk_position_snapshot_split CHECK (
   total_quantity > 0 AND (
     (sellable_quantity IS NULL AND frozen_quantity IS NULL AND locked_quantity IS NULL)
     OR (sellable_quantity IS NOT NULL AND frozen_quantity IS NOT NULL AND locked_quantity IS NOT NULL
         AND sellable_quantity >= 0 AND frozen_quantity >= 0 AND locked_quantity >= 0
         AND total_quantity = sellable_quantity + frozen_quantity + locked_quantity)
   )
 ),
 ADD CONSTRAINT chk_position_snapshot_estimate_reason CHECK (
   valuation_status <> 'ESTIMATED' OR valuation_reason IS NOT NULL
 );
