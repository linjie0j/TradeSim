-- R10-R17: independent, read-only portfolio reconciliations.
-- Run against the intended database after checking DATABASE(), SQL mode and FK settings.
-- These queries do not disable any constraint or mutate business rows.

SET SESSION div_precision_increment=18;
SET SESSION cte_max_recursion_depth = 1000000;

-- R10: rebuild cash from the signed ledger semantics. Reserve movements do not change cash.
WITH cash_replay AS (
    SELECT account_id,
           SUM(CASE
               WHEN flow_type IN ('INIT','DEPOSIT','WITHDRAW') THEN amount
               WHEN flow_type = 'BUY_SETTLEMENT' THEN -settlement_amount
               WHEN flow_type = 'SELL_SETTLEMENT' THEN settlement_amount
               WHEN flow_type IN ('ORDER_FREEZE','ORDER_UNFREEZE') THEN 0.00
               ELSE NULL
           END) AS rebuilt_cash
    FROM fund_flow
    GROUP BY account_id
)
SELECT 'R10_CASH_TOTAL' AS check_name, f.account_id, r.rebuilt_cash,
       f.available_balance + f.frozen_balance AS current_cash
FROM fund_account f
LEFT JOIN cash_replay r ON r.account_id = f.account_id
WHERE r.account_id IS NULL
   OR r.rebuilt_cash <> f.available_balance + f.frozen_balance;

-- R10 also checks each flow's balance/freeze snapshots and required INIT.
WITH ordered AS (
    SELECT f.*,
           LAG(balance_after) OVER (PARTITION BY account_id ORDER BY id) AS previous_available,
           LAG(frozen_after) OVER (PARTITION BY account_id ORDER BY id) AS previous_frozen
    FROM fund_flow f
)
SELECT 'R10_FLOW_CHAIN' AS check_name, account_id, id, flow_type
FROM ordered
WHERE (previous_available IS NOT NULL AND balance_before <> previous_available)
   OR (previous_frozen IS NOT NULL AND frozen_before <> previous_frozen)
   OR (flow_type = 'BUY_SETTLEMENT' AND balance_after <> balance_before)
   OR (flow_type = 'SELL_SETTLEMENT' AND balance_after <> balance_before + settlement_amount)
   OR (flow_type IN ('ORDER_FREEZE','ORDER_UNFREEZE') AND balance_after <> balance_before + amount)
   OR (flow_type IN ('INIT','DEPOSIT','WITHDRAW') AND frozen_after <> frozen_before)
UNION ALL
SELECT 'R10_MISSING_INIT', a.account_id, NULL, NULL
FROM fund_account a
WHERE NOT EXISTS (SELECT 1 FROM fund_flow f WHERE f.account_id = a.account_id AND f.flow_type = 'INIT');

-- R11: recalculate each security value from the price frozen into its snapshot row.
SELECT 'R11_POSITION_VALUE' AS check_name, p.snapshot_id, p.security_id
FROM position_valuation_snapshot p
JOIN account_asset_snapshot s ON s.id = p.snapshot_id
WHERE (p.valuation_status IN ('COMPLETE','ESTIMATED')
       AND (p.price_date > s.valuation_date
            OR p.market_value <> ROUND(p.total_quantity * p.valuation_price,4)
            OR p.unrealized_pnl <> p.market_value - p.remaining_cost
            OR (p.valuation_status = 'ESTIMATED' AND p.price_lag_sessions > 20)))
   OR (p.valuation_status = 'UNAVAILABLE'
       AND (p.market_value IS NOT NULL OR p.unrealized_pnl IS NOT NULL));

WITH detail AS (
    SELECT snapshot_id, COUNT(*) AS positions,
           SUM(valuation_status = 'UNAVAILABLE') AS unpriced,
           SUM(valuation_status = 'ESTIMATED') AS estimated,
           SUM(CASE WHEN valuation_status <> 'UNAVAILABLE' THEN market_value ELSE 0.0000 END) AS known_value
    FROM position_valuation_snapshot
    GROUP BY snapshot_id
)
SELECT 'R11_SNAPSHOT_SUMMARY' AS check_name, s.id AS snapshot_id,
       s.known_market_value, COALESCE(d.known_value,0.0000) AS rebuilt_known_value,
       s.position_count, COALESCE(d.positions,0) AS detail_count
FROM account_asset_snapshot s
LEFT JOIN detail d ON d.snapshot_id = s.id
WHERE s.known_market_value <> COALESCE(d.known_value,0.0000)
   OR s.position_count <> COALESCE(d.positions,0)
   OR s.unpriced_position_count <> COALESCE(d.unpriced,0)
   OR (s.valuation_status IN ('COMPLETE','ESTIMATED')
       AND s.total_market_value <> d.known_value)
   OR (s.valuation_status = 'COMPLETE' AND COALESCE(d.estimated,0) > 0)
   OR (s.valuation_status = 'ESTIMATED' AND COALESCE(d.estimated,0) = 0 AND COALESCE(d.positions,0) > 0)
   OR (s.valuation_status = 'PARTIAL' AND (COALESCE(d.unpriced,0) = 0 OR COALESCE(d.known_value,0) = 0))
   OR (s.valuation_status = 'UNAVAILABLE' AND COALESCE(d.unpriced,0) <> COALESCE(d.positions,0));

-- R12: independently replay average remaining cost in execution.id order.
-- Amounts are converted to 0.0001-yuan integer units. ROUND(...,0) is HALF_UP for positive cost.
WITH RECURSIVE ranked AS (
    SELECT e.*,
           ROW_NUMBER() OVER (PARTITION BY account_id, security_id ORDER BY id) AS seq,
           COUNT(*) OVER (PARTITION BY account_id, security_id) AS last_seq
    FROM trade_execution e
), replay(account_id,security_id,seq,last_seq,quantity,cost_units,allocated_units) AS (
    SELECT account_id, security_id, 0, last_seq, CAST(0 AS SIGNED),
           CAST(0 AS DECIMAL(40,0)), CAST(NULL AS DECIMAL(40,0))
    FROM ranked WHERE seq = 1
    UNION ALL
    SELECT r.account_id, r.security_id, e.seq, e.last_seq,
           r.quantity + IF(e.side = 'BUY',e.quantity,-e.quantity),
           CAST(CASE
               WHEN r.cost_units IS NULL THEN NULL
               WHEN e.side = 'BUY' THEN r.cost_units + CAST((e.amount + e.commission) * 10000 AS DECIMAL(40,0))
               WHEN r.quantity < e.quantity THEN NULL
               WHEN r.quantity = e.quantity THEN 0
               ELSE r.cost_units - (TRUNCATE((r.cost_units*e.quantity-MOD(r.cost_units*e.quantity,r.quantity))/r.quantity,0)+IF(2*MOD(r.cost_units*e.quantity,r.quantity)>=r.quantity,1,0))
           END AS DECIMAL(40,0)),
           CAST(CASE
               WHEN e.side = 'BUY' THEN NULL
               WHEN r.quantity < e.quantity THEN NULL
               WHEN r.quantity = e.quantity THEN r.cost_units
               ELSE (TRUNCATE((r.cost_units*e.quantity-MOD(r.cost_units*e.quantity,r.quantity))/r.quantity,0)+IF(2*MOD(r.cost_units*e.quantity,r.quantity)>=r.quantity,1,0))
           END AS DECIMAL(40,0))
    FROM replay r
    JOIN ranked e ON e.account_id = r.account_id AND e.security_id = r.security_id
                 AND e.seq = r.seq + 1
), final_cost AS (
    SELECT account_id,security_id,quantity,cost_units
    FROM replay WHERE seq = last_seq
)
SELECT 'R12_POSITION_COST' AS check_name, p.account_id, p.security_id,
       p.cost_amount AS stored_cost, f.cost_units / 10000 AS replayed_cost,
       p.total_quantity AS stored_quantity, f.quantity AS replayed_quantity
FROM trade_position p
LEFT JOIN final_cost f ON f.account_id = p.account_id AND f.security_id = p.security_id
WHERE f.account_id IS NULL OR f.cost_units IS NULL
   OR p.cost_amount <> f.cost_units / 10000 OR p.total_quantity <> f.quantity
UNION ALL
SELECT 'R12_MISSING_POSITION', f.account_id, f.security_id, NULL,
       f.cost_units / 10000, NULL, f.quantity
FROM final_cost f
LEFT JOIN trade_position p ON p.account_id = f.account_id AND p.security_id = f.security_id
WHERE p.id IS NULL;

-- R12: legacy SELL NULLs at or below the frozen migration watermark are replayed above.
-- Every later SELL must persist the exact replayed allocation.
WITH RECURSIVE ranked AS (
    SELECT e.*,
           ROW_NUMBER() OVER (PARTITION BY account_id, security_id ORDER BY id) AS seq
    FROM trade_execution e
), replay(account_id,security_id,seq,quantity,cost_units,allocated_units) AS (
    SELECT account_id,security_id,0,CAST(0 AS SIGNED),
           CAST(0 AS DECIMAL(40,0)),CAST(NULL AS DECIMAL(40,0))
    FROM ranked WHERE seq=1
    UNION ALL
    SELECT r.account_id,r.security_id,e.seq,
           r.quantity + IF(e.side='BUY',e.quantity,-e.quantity),
           CAST(CASE WHEN r.cost_units IS NULL THEN NULL
                WHEN e.side='BUY' THEN r.cost_units + CAST((e.amount+e.commission)*10000 AS DECIMAL(40,0))
                WHEN r.quantity < e.quantity THEN NULL
                WHEN r.quantity = e.quantity THEN 0
                ELSE r.cost_units - (TRUNCATE((r.cost_units*e.quantity-MOD(r.cost_units*e.quantity,r.quantity))/r.quantity,0)+IF(2*MOD(r.cost_units*e.quantity,r.quantity)>=r.quantity,1,0)) END AS DECIMAL(40,0)),
           CAST(CASE WHEN e.side='BUY' OR r.quantity < e.quantity THEN NULL
                WHEN r.quantity = e.quantity THEN r.cost_units
                ELSE (TRUNCATE((r.cost_units*e.quantity-MOD(r.cost_units*e.quantity,r.quantity))/r.quantity,0)+IF(2*MOD(r.cost_units*e.quantity,r.quantity)>=r.quantity,1,0)) END AS DECIMAL(40,0))
    FROM replay r JOIN ranked e ON e.account_id=r.account_id AND e.security_id=r.security_id
                               AND e.seq=r.seq+1
), expected_sell AS (
    SELECT e.id,e.account_id,e.security_id,e.allocated_sell_cost,r.allocated_units
    FROM ranked e JOIN replay r USING(account_id,security_id,seq)
    WHERE e.side='SELL'
)
SELECT 'R12_SELL_ALLOCATION' AS check_name, e.id AS execution_id,
       e.allocated_sell_cost AS stored_cost, e.allocated_units / 10000 AS replayed_cost
FROM expected_sell e
LEFT JOIN portfolio_legacy_sell_cost_watermark w ON w.singleton_id=1
WHERE w.singleton_id IS NULL
   OR (e.id > w.legacy_max_execution_id AND e.allocated_sell_cost IS NULL)
   OR (e.allocated_sell_cost IS NOT NULL
       AND (e.allocated_units IS NULL OR e.allocated_sell_cost <> e.allocated_units/10000));

-- R13: per-security and account floating P/L, using the stored remainder cost.
SELECT 'R13_POSITION_PNL' AS check_name, snapshot_id, security_id
FROM position_valuation_snapshot
WHERE valuation_status IN ('COMPLETE','ESTIMATED')
  AND unrealized_pnl <> market_value - remaining_cost;

WITH detail AS (
    SELECT snapshot_id, SUM(market_value - remaining_cost) AS pnl
    FROM position_valuation_snapshot
    WHERE valuation_status IN ('COMPLETE','ESTIMATED')
    GROUP BY snapshot_id
)
SELECT 'R13_ACCOUNT_PNL' AS check_name, s.id AS snapshot_id,
       s.unrealized_pnl, COALESCE(d.pnl,0.0000) AS rebuilt_pnl
FROM account_asset_snapshot s LEFT JOIN detail d ON d.snapshot_id=s.id
WHERE s.valuation_status IN ('COMPLETE','ESTIMATED')
  AND s.unrealized_pnl <> COALESCE(d.pnl,0.0000);

-- R14: apply the full accounting identity only when valuation and realized ledger are complete.
SELECT 'R14_ACCOUNTING_IDENTITY' AS check_name, id, account_id, valuation_date,
       total_assets - net_capital AS assets_less_capital,
       realized_pnl + unrealized_pnl AS realized_plus_unrealized
FROM account_asset_snapshot
WHERE valuation_status IN ('COMPLETE','ESTIMATED') AND realized_pnl IS NOT NULL
  AND total_assets - net_capital <> realized_pnl + unrealized_pnl;

-- R15: exactly one current revision, contiguous revision links, and matching run totals.
SELECT 'R15_CURRENT_REVISION_COUNT' AS check_name, account_id, valuation_date,
       SUM(is_current) AS current_versions, COUNT(*) AS revisions
FROM account_asset_snapshot a
WHERE NOT EXISTS (SELECT 1 FROM portfolio_snapshot_batch b WHERE b.account_id=a.account_id)
GROUP BY account_id,valuation_date
HAVING SUM(is_current) <> 1;

SELECT 'R15_REVISION_LINK' AS check_name, s.id, s.account_id, s.valuation_date, s.revision
FROM account_asset_snapshot s
LEFT JOIN account_asset_snapshot p ON p.id=s.supersedes_snapshot_id
WHERE (s.revision=1 AND s.supersedes_snapshot_id IS NOT NULL)
   OR (s.revision>1 AND (p.id IS NULL OR p.account_id<>s.account_id
       OR p.valuation_date<>s.valuation_date OR p.revision+1<>s.revision));

SELECT 'R15_RUN_COUNTS' AS check_name, r.id, r.valuation_date
FROM portfolio_snapshot_run r
WHERE r.success_count+r.failure_count+r.waiting_market_count+r.skipped_count > r.candidate_account_count
   OR (r.status='COMPLETE' AND r.failure_count+r.waiting_market_count>0);

WITH dates AS (
    SELECT a.account_id,a.valuation_date,
           LAG(a.valuation_date) OVER (PARTITION BY a.account_id ORDER BY a.valuation_date) AS previous_date
    FROM account_asset_snapshot a WHERE (EXISTS (SELECT 1 FROM portfolio_snapshot_pointer ptr JOIN portfolio_snapshot_batch_item mi ON mi.batch_id=ptr.active_batch_id
        WHERE ptr.account_id=a.account_id AND mi.snapshot_id=a.id)
        OR (a.is_current=1 AND NOT EXISTS (SELECT 1 FROM portfolio_snapshot_batch bb WHERE bb.account_id=a.account_id)))
)
SELECT 'R15_MISSING_TRADING_DATE' AS check_name, account_id, previous_date, valuation_date
FROM dates d
WHERE previous_date IS NOT NULL AND EXISTS (
    SELECT 1 FROM market_trade_calendar c
    WHERE c.market_code='CN_A' AND c.is_trading_day=1
      AND c.calendar_date> d.previous_date AND c.calendar_date < d.valuation_date
);

-- R16: ownership and historical foreign-key orphans. Composite FKs separately prevent writes.
SELECT 'R16_SNAPSHOT_OWNER' AS check_name, s.id, s.account_id
FROM account_asset_snapshot s
LEFT JOIN trade_account a ON a.id=s.account_id
WHERE a.id IS NULL
UNION ALL
SELECT 'R16_POSITION_OWNER',p.id,p.account_id
FROM position_valuation_snapshot p
LEFT JOIN account_asset_snapshot s ON s.id=p.snapshot_id AND s.account_id=p.account_id
WHERE s.id IS NULL
UNION ALL
SELECT 'R16_EXECUTION_OWNER',e.id,e.account_id
FROM trade_execution e
LEFT JOIN trade_order o ON o.id=e.order_id AND o.account_id=e.account_id AND o.security_id=e.security_id
WHERE o.id IS NULL
UNION ALL
SELECT 'R16_FLOW_OWNER',f.id,f.account_id
FROM fund_flow f LEFT JOIN fund_account a ON a.account_id=f.account_id
WHERE a.account_id IS NULL;

-- R17: independently recalculate Modified Dietz from external INIT/DEPOSIT/WITHDRAW flows.
-- accounting_event_at is authoritative for v0.10+ writes. Legacy timestamps retain seconds.
WITH period_flows AS (
    SELECT s.id AS snapshot_id, s.account_id, b.valuation_cutoff_at AS period_start,
           s.valuation_cutoff_at AS period_end,
           f.amount,
           COALESCE(f.accounting_event_at, TIMESTAMP(f.create_time)) AS event_at,
           TIMESTAMPDIFF(MICROSECOND,b.valuation_cutoff_at,s.valuation_cutoff_at) AS period_us
    FROM account_asset_snapshot s
    JOIN account_asset_snapshot b ON b.id=s.basis_snapshot_id AND b.account_id=s.account_id
    JOIN fund_flow f ON f.account_id=s.account_id
       AND f.flow_type IN ('INIT','DEPOSIT','WITHDRAW')
       AND COALESCE(f.accounting_event_at,TIMESTAMP(f.create_time)) > b.valuation_cutoff_at
       AND COALESCE(f.accounting_event_at,TIMESTAMP(f.create_time)) <= s.valuation_cutoff_at
    WHERE (EXISTS (SELECT 1 FROM portfolio_snapshot_pointer ptr JOIN portfolio_snapshot_batch_item mi ON mi.batch_id=ptr.active_batch_id
        WHERE ptr.account_id=s.account_id AND mi.snapshot_id=s.id)
        OR (s.is_current=1 AND NOT EXISTS (SELECT 1 FROM portfolio_snapshot_batch bb WHERE bb.account_id=s.account_id)))
), weighted AS (
    SELECT snapshot_id, SUM(amount) AS external_flow,
           SUM(amount * TIMESTAMPDIFF(MICROSECOND,event_at,period_end) / period_us) AS weighted_flow,
           MAX(period_us) AS period_us
    FROM period_flows GROUP BY snapshot_id
), expected AS (
    SELECT s.id,s.account_id,s.valuation_date,s.basis_snapshot_id,
           b.total_assets AS start_assets,s.total_assets AS end_assets,
           COALESCE(w.external_flow,0.00) AS external_flow,
           COALESCE(w.weighted_flow,0.00) AS weighted_flow,
           b.cumulative_return AS base_cumulative,
           (s.total_assets-b.total_assets-COALESCE(w.external_flow,0.00))
            / NULLIF(b.total_assets+COALESCE(w.weighted_flow,0.00),0) AS daily_return
    FROM account_asset_snapshot s
    JOIN account_asset_snapshot b ON b.id=s.basis_snapshot_id AND b.account_id=s.account_id
    LEFT JOIN weighted w ON w.snapshot_id=s.id
    WHERE (EXISTS (SELECT 1 FROM portfolio_snapshot_pointer ptr JOIN portfolio_snapshot_batch_item mi ON mi.batch_id=ptr.active_batch_id
        WHERE ptr.account_id=s.account_id AND mi.snapshot_id=s.id)
        OR (s.is_current=1 AND NOT EXISTS (SELECT 1 FROM portfolio_snapshot_batch bb WHERE bb.account_id=s.account_id))) AND s.valuation_status IN ('COMPLETE','ESTIMATED')
      AND b.valuation_status IN ('COMPLETE','ESTIMATED')
      AND b.total_assets>0 AND b.valuation_cutoff_at<s.valuation_cutoff_at
)
SELECT 'R17_DIETZ' AS check_name,e.id AS snapshot_id,
       s.external_cash_flow,e.external_flow,s.weighted_cash_flow,e.weighted_flow,
       s.daily_return,e.daily_return,s.cumulative_return,
       COALESCE(e.base_cumulative,0)+(1+COALESCE(e.base_cumulative,0))*e.daily_return AS chained_return
FROM expected e JOIN account_asset_snapshot s ON s.id=e.id
WHERE e.start_assets+e.weighted_flow>0 AND e.daily_return IS NOT NULL
  AND (s.weighted_cash_flow IS NULL OR s.cumulative_return IS NULL OR ABS(s.external_cash_flow-e.external_flow)>0.01
       OR (s.weighted_cash_flow IS NOT NULL AND ABS(s.weighted_cash_flow-e.weighted_flow)>0.000000000001)
       OR (s.daily_return IS NULL OR ABS(s.daily_return-e.daily_return)>0.000000000001)
       OR (s.cumulative_return IS NOT NULL AND ABS(s.cumulative_return-
           (COALESCE(e.base_cumulative,0)+(1+COALESCE(e.base_cumulative,0))*e.daily_return))>0.000000000001));

-- R17 additional diagnostics. Returns on incomplete valuation or nonpositive denominators stay NULL.
SELECT 'R17_INVALID_RETURN_PRESENT' AS check_name,id,account_id,valuation_date
FROM account_asset_snapshot
WHERE (valuation_status IN ('PARTIAL','UNAVAILABLE')
       AND (daily_return IS NOT NULL OR cumulative_return IS NOT NULL))
   OR (basis_snapshot_id IS NULL AND daily_return IS NOT NULL)
   OR (basis_snapshot_id IS NOT NULL AND (return_start_date IS NULL OR weighted_cash_flow IS NULL));
SELECT 'R10_PAYMENT',f.id FROM fund_flow f JOIN trade_execution e ON f.execution_id=e.id
WHERE f.settlement_amount<>IF(e.side='BUY',e.amount+e.commission,e.amount-e.commission);

SELECT 'R11_PRICE',p.id FROM position_valuation_snapshot p JOIN account_asset_snapshot a ON a.id=p.snapshot_id
LEFT JOIN security_daily_bar b ON b.security_id=p.security_id AND b.trade_date=p.price_date
LEFT JOIN market_sync_log l ON l.id=p.market_sync_log_id
WHERE (EXISTS (SELECT 1 FROM portfolio_snapshot_pointer ptr JOIN portfolio_snapshot_batch_item mi ON mi.batch_id=ptr.active_batch_id
        WHERE ptr.account_id=a.account_id AND mi.snapshot_id=a.id)
        OR (a.is_current=1 AND NOT EXISTS (SELECT 1 FROM portfolio_snapshot_batch bb WHERE bb.account_id=a.account_id))) AND p.valuation_status<>'UNAVAILABLE'
AND (NOT(b.adjustment_flag<=>'3') OR NOT(p.adjustment_flag<=>'3') OR NOT(b.close_price<=>p.valuation_price)
 OR b.trade_status<>1 OR NOT(l.status<=>'SUCCESS') OR p.price_date>a.valuation_date
 OR (p.valuation_status='COMPLETE' AND p.price_date<>a.valuation_date)
 OR (p.valuation_status='ESTIMATED' AND (p.valuation_reason IS NULL OR p.price_lag_sessions<>(
 SELECT COUNT(*) FROM market_trade_calendar c WHERE c.is_trading_day AND c.calendar_date>p.price_date AND c.calendar_date<=a.valuation_date)
 OR p.price_lag_sessions<>(SELECT COUNT(*) FROM security_daily_bar z WHERE z.security_id=p.security_id
 AND z.trade_date>p.price_date AND z.trade_date<=a.valuation_date AND z.trade_status=0))));

SELECT 'R14_NULL',id FROM account_asset_snapshot
WHERE (valuation_status IN ('COMPLETE','ESTIMATED') AND (total_pnl IS NULL OR realized_pnl IS NULL OR total_pnl<>total_assets-net_capital))
OR (valuation_status IN ('PARTIAL','UNAVAILABLE') AND COALESCE(total_assets,total_market_value,total_pnl,unrealized_pnl,daily_return,cumulative_return) IS NOT NULL);

WITH expected AS (
 SELECT s.id,e.security_id,SUM(IF(e.side='BUY',e.quantity,-e.quantity)) qty
 FROM account_asset_snapshot s JOIN trade_execution e ON s.account_id=e.account_id
 AND COALESCE(e.accounting_event_at,e.confirmed_at)<=s.valuation_cutoff_at
 GROUP BY s.id,e.security_id HAVING qty<>0
)
SELECT 'R15_MISSING',x.id,x.security_id FROM expected x LEFT JOIN position_valuation_snapshot p
 ON x.id=p.snapshot_id AND x.security_id=p.security_id WHERE NOT(x.qty<=>p.total_quantity)
UNION ALL SELECT 'R15_EXTRA',p.snapshot_id,p.security_id FROM position_valuation_snapshot p LEFT JOIN expected x
 ON x.id=p.snapshot_id AND x.security_id=p.security_id WHERE x.id IS NULL;

SELECT 'R16_TIME',s.id FROM account_asset_snapshot s JOIN trade_account a ON a.id=s.account_id
LEFT JOIN sys_user u ON u.id=a.user_id LEFT JOIN fund_account f ON f.account_id=a.id
WHERE u.id IS NULL OR f.account_id IS NULL OR f.create_time>s.valuation_cutoff_at OR a.create_time>s.valuation_cutoff_at
OR a.close_time<=s.valuation_cutoff_at OR TIME_TO_SEC(TIME(s.valuation_cutoff_at))<>54000
UNION ALL SELECT 'R16_ORDER',o.id FROM trade_order o LEFT JOIN trade_account a ON a.id=o.account_id
WHERE a.id IS NULL OR o.create_time<a.create_time OR o.create_time>=a.close_time
UNION ALL SELECT 'R16_POSITION',p.id FROM trade_position p LEFT JOIN fund_account f ON f.account_id=p.account_id WHERE f.account_id IS NULL
UNION ALL SELECT 'R16_FILL',e.id FROM trade_execution e JOIN trade_order o ON e.order_id=o.id
WHERE e.accounting_event_at<o.expire_time OR e.side<>o.side OR e.market_trade_date<>o.target_trade_date;

SELECT 'R15_SPLIT',id FROM position_valuation_snapshot
WHERE (sellable_quantity IS NULL)+(locked_quantity IS NULL)+(frozen_quantity IS NULL) NOT IN (0,3)
 OR total_quantity<>sellable_quantity+locked_quantity+frozen_quantity;
