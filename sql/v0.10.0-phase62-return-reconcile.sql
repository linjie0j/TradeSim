-- R22. Validate stored combinations, including superseded revisions.
SELECT 'R22_RETURN_FIELDS',id FROM account_asset_snapshot
WHERE (daily_estimated=1 AND daily_return IS NULL)
   OR (cumulative_estimated=1 AND cumulative_return IS NULL)
   OR (daily_estimated>cumulative_estimated AND cumulative_return_reason IS NULL)
   OR NOT CASE
      WHEN daily_return_reason IS NOT NULL THEN
        daily_return_reason='RETURN_OUT_OF_RANGE' AND daily_return IS NULL
        AND cumulative_return IS NULL AND cumulative_return_reason <=> 'RETURN_OUT_OF_RANGE'
        AND basis_snapshot_id IS NOT NULL AND valuation_status IN ('COMPLETE','ESTIMATED')
      WHEN cumulative_return_reason IS NOT NULL THEN
        cumulative_return_reason='RETURN_OUT_OF_RANGE' AND daily_return IS NOT NULL
        AND cumulative_return IS NULL AND basis_snapshot_id IS NOT NULL
        AND valuation_status IN ('COMPLETE','ESTIMATED')
      ELSE (daily_return IS NULL)=(cumulative_return IS NULL)
   END;

-- R23. Rebuild the weighted denominator independently for anomaly rows and
-- the first valid link after an anomaly. Use the active batch's actual prior row.
WITH history AS (
 SELECT s.*, LAG(s.id) OVER w AS prior_id,
        LAG(s.cumulative_return_reason) OVER w AS prior_reason
 FROM portfolio_snapshot_pointer p JOIN portfolio_snapshot_batch_item i ON i.batch_id=p.active_batch_id
 JOIN account_asset_snapshot s ON s.id=i.snapshot_id AND s.account_id=p.account_id
 WINDOW w AS (PARTITION BY s.account_id ORDER BY s.valuation_date)
), targets AS (
 SELECT h.*, b.total_assets AS prior_assets, b.cumulative_return AS prior_cumulative,
        b.return_start_date AS prior_start, b.valuation_status AS prior_status,
        b.valuation_cutoff_at AS prior_cutoff,
        TIMESTAMPDIFF(MICROSECOND,b.valuation_cutoff_at,h.valuation_cutoff_at) AS span_us
 FROM history h LEFT JOIN account_asset_snapshot b ON b.id=h.prior_id
 WHERE h.cumulative_return_reason IS NOT NULL OR (h.prior_reason IS NOT NULL AND h.daily_return IS NOT NULL)
), flow AS (
 SELECT t.id, COALESCE(SUM(f.amount),0) AS external_amount,
        COALESCE(SUM(f.amount*TIMESTAMPDIFF(MICROSECOND,COALESCE(f.accounting_event_at,f.create_time),t.valuation_cutoff_at)),0) AS moment
 FROM targets t LEFT JOIN fund_flow f ON f.account_id=t.account_id
     AND f.flow_type IN ('INIT','DEPOSIT','WITHDRAW')
     AND COALESCE(f.accounting_event_at,f.create_time)>t.prior_cutoff
     AND COALESCE(f.accounting_event_at,f.create_time)<=t.valuation_cutoff_at
 GROUP BY t.id
), rates AS (
 SELECT t.*, f.external_amount,
        ROUND(CAST(f.moment AS DECIMAL(65,18))/NULLIF(t.span_us,0),14) AS weight,
        CASE WHEN t.prior_assets>0 AND t.span_us>0 AND t.total_assets IS NOT NULL
                  AND t.prior_assets*t.span_us+f.moment>0
             THEN ROUND(CAST((t.total_assets-t.prior_assets-f.external_amount)*t.span_us AS DECIMAL(65,18))/
                 (t.prior_assets*t.span_us+f.moment),12) END AS expected_daily
 FROM targets t JOIN flow f USING(id)
), expected AS (
 SELECT r.*, CASE WHEN ABS(expected_daily)<=999999999999.999999999999 THEN
     ROUND((1+COALESCE(prior_cumulative,0))*(1+expected_daily)-1,12) END AS expected_cumulative
 FROM rates r
)
SELECT 'R23_RETURN_ARITHMETIC',id FROM expected
WHERE expected_daily IS NULL OR NOT (basis_snapshot_id <=> prior_id)
   OR NOT (external_cash_flow <=> external_amount) OR NOT (weighted_cash_flow <=> weight)
   OR CASE
     WHEN daily_return_reason IS NOT NULL THEN ABS(expected_daily)<=999999999999.999999999999
     WHEN cumulative_return_reason IS NOT NULL THEN
          NOT (daily_return <=> expected_daily) OR expected_cumulative IS NULL
          OR ABS(expected_cumulative)<=999999999999.999999999999
          OR daily_estimated<>(valuation_status='ESTIMATED' OR prior_status='ESTIMATED')
     ELSE NOT (daily_return <=> expected_daily) OR NOT (cumulative_return <=> expected_cumulative)
   END
   OR NOT (return_start_date <=> CASE WHEN cumulative_return_reason IS NULL THEN prior_start
                                     WHEN total_assets>0 THEN valuation_date ELSE NULL END);
