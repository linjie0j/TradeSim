-- Read-only. Run all statements in one repeatable-read consistent snapshot.
-- R1: one row per account with a reserve, ownership or closure anomaly.
WITH pending AS (
    SELECT account_id, COUNT(*) AS n, SUM(frozen_amount) AS reserved
    FROM trade_order WHERE status='PENDING' GROUP BY account_id
)
SELECT a.id, a.status, f.available_balance, f.frozen_balance, COALESCE(p.reserved,0) AS expected
FROM trade_account a
LEFT JOIN fund_account f ON f.account_id=a.id
LEFT JOIN pending p ON p.account_id=a.id
WHERE (p.n IS NOT NULL AND f.account_id IS NULL)
   OR f.available_balance < 0 OR f.frozen_balance < 0
   OR f.available_balance + f.frozen_balance > 1000000000.00
   OR f.frozen_balance <> COALESCE(p.reserved,0)
   OR (a.status='CLOSED' AND (p.n IS NOT NULL OR f.available_balance <> 0 OR f.frozen_balance <> 0));

-- R2: existence, amounts, order of postings and snapshot links.
SELECT o.id, o.status, b.id AS freeze_id, r.id AS release_id
FROM trade_order o
LEFT JOIN fund_flow b ON b.account_id=o.account_id AND b.order_id=o.id AND b.flow_type='ORDER_FREEZE'
LEFT JOIN fund_flow r ON r.account_id=o.account_id AND r.order_id=o.id AND r.flow_type='ORDER_UNFREEZE'
WHERE b.id IS NULL OR b.amount <> -o.frozen_amount
   OR (o.status='PENDING') <> (r.id IS NULL)
   OR r.amount <> o.frozen_amount OR r.id <= b.id
   OR b.request_id <> CONCAT('OF:',o.id) OR r.request_id <> CONCAT('OU:',o.id);

-- R3: both balance chains, initialization, and final ledger vs. account.
WITH chain AS (
    SELECT f.*,
           LAG(balance_after) OVER w AS prev_a,
           LAG(frozen_after) OVER w AS prev_f,
           LEAD(id) OVER w AS next_id
    FROM fund_flow f WINDOW w AS (PARTITION BY account_id ORDER BY id)
)
SELECT a.account_id, c.id FROM fund_account a LEFT JOIN chain c USING (account_id)
WHERE c.id IS NULL OR (c.prev_a IS NULL) <> (c.flow_type='INIT')
   OR c.balance_before <> COALESCE(c.prev_a,0) OR c.frozen_before <> COALESCE(c.prev_f,0)
   OR c.balance_after <> c.balance_before+c.amount
   OR c.frozen_after <> c.frozen_before-IF(c.order_id IS NULL,0,c.amount)
   OR (c.next_id IS NULL AND (a.available_balance <> c.balance_after OR a.frozen_balance <> c.frozen_after));

-- R4: detect orphaned or duplicate links even if an external load bypassed keys.
SELECT f.account_id, f.order_id, f.flow_type, COUNT(*) AS n
FROM fund_flow f LEFT JOIN trade_order o ON o.id=f.order_id AND o.account_id=f.account_id
WHERE f.order_id IS NOT NULL
GROUP BY f.account_id, f.order_id, f.flow_type
HAVING COUNT(*) <> 1 OR COUNT(o.id) <> 1;
