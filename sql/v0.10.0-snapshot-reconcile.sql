-- R18. A pointer must denote the last published generation of its owner.
SELECT 'R18_OWNER',p.account_id FROM portfolio_snapshot_pointer p
LEFT JOIN portfolio_snapshot_batch b ON b.id=p.active_batch_id AND b.account_id=p.account_id
WHERE b.id IS NULL OR b.status<>'PUBLISHED'
 OR p.version<>(SELECT COUNT(*) FROM portfolio_snapshot_batch x WHERE x.account_id=p.account_id AND x.status='PUBLISHED')
 OR EXISTS(SELECT 1 FROM portfolio_snapshot_batch x WHERE x.parent_batch_id=b.id AND x.status='PUBLISHED')
UNION ALL
SELECT 'R18_ORPHAN',b.account_id FROM portfolio_snapshot_batch b
LEFT JOIN portfolio_snapshot_pointer p ON p.account_id=b.account_id
WHERE b.status='PUBLISHED' AND p.account_id IS NULL;

-- R19. Check manifests including retained parents and all eligible dates in the active range.
SELECT 'R19_MANIFEST',b.id FROM portfolio_snapshot_batch b
LEFT JOIN portfolio_snapshot_batch_item i ON i.batch_id=b.id
LEFT JOIN account_asset_snapshot s ON s.id=i.snapshot_id AND s.account_id=b.account_id AND s.valuation_date=i.valuation_date
GROUP BY b.id,b.completed_count,b.status,b.expected_count,b.start_date,b.end_date
HAVING COUNT(s.id)<>b.completed_count OR (b.status='PUBLISHED' AND
 (COUNT(s.id)<>b.expected_count OR MIN(i.valuation_date)<>b.start_date OR MAX(i.valuation_date)<>b.end_date))
UNION ALL
SELECT 'R19_GAP',b.id FROM portfolio_snapshot_pointer p JOIN portfolio_snapshot_batch b ON b.id=p.active_batch_id
JOIN market_trade_calendar c ON c.market_code='CN_A' AND c.is_trading_day=1 AND c.calendar_date BETWEEN b.start_date AND b.end_date
LEFT JOIN portfolio_snapshot_batch_item i ON i.batch_id=b.id AND i.valuation_date=c.calendar_date
WHERE i.snapshot_id IS NULL;

-- R20. Chain identity and estimate provenance. Decimal separately rebuilds cash weights and chain products.
WITH history AS (
 SELECT s.*,LAG(s.id) OVER w prior_id,LAG(s.valuation_status) OVER w prior_status,
 LAG(s.cumulative_estimated) OVER w prior_quality,LAG(s.return_start_date) OVER w prior_start
 FROM portfolio_snapshot_pointer p JOIN portfolio_snapshot_batch_item i ON i.batch_id=p.active_batch_id
 JOIN account_asset_snapshot s ON s.id=i.snapshot_id
 WINDOW w AS (PARTITION BY s.account_id ORDER BY s.valuation_date)
)
SELECT 'R20_CHAIN',id FROM history
WHERE (daily_return IS NULL)<>(cumulative_return IS NULL)
 OR (daily_return IS NULL AND NOT (return_start_date<=>IF(total_assets>0,valuation_date,NULL)))
 OR (daily_return IS NOT NULL AND (NOT (basis_snapshot_id<=>prior_id) OR prior_id IS NULL
 OR NOT (return_start_date<=>prior_start) OR daily_estimated<>(valuation_status='ESTIMATED' OR prior_status='ESTIMATED')
 OR cumulative_estimated<>(daily_estimated OR prior_quality)));

-- R21. Token upper bound, expired owners and inconsistent run counters.
SELECT 'R21_TOKEN',b.id FROM portfolio_snapshot_batch b JOIN portfolio_snapshot_run r ON r.id=b.run_id
WHERE b.fencing_token>r.fencing_token OR b.end_date>r.valuation_date
UNION ALL
SELECT 'R21_RUN',id FROM portfolio_snapshot_run WHERE
 (status='RUNNING' AND (lease_expires_at<=NOW(6) OR heartbeat_at IS NULL OR fencing_token=0 OR TRIM(lease_owner)=''))
 OR (status='COMPLETE' AND (cursor_account_id<>0 OR failure_count+waiting_market_count>0))
 OR success_count+failure_count+waiting_market_count+skipped_count<>candidate_account_count;
