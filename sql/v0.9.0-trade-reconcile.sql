-- R6 reserved shares
WITH pending AS (
 SELECT account_id,security_id,SUM(order_quantity) qty FROM trade_order
 WHERE side='SELL' AND status='PENDING' GROUP BY account_id,security_id
)
SELECT p.account_id,p.security_id FROM trade_position p LEFT JOIN pending s USING(account_id,security_id)
WHERE p.frozen_quantity<>COALESCE(s.qty,0)
UNION ALL
SELECT s.account_id,s.security_id FROM pending s LEFT JOIN trade_position p USING(account_id,security_id)
WHERE p.id IS NULL;

-- R7 reserved cash
WITH pending AS (
 SELECT account_id,SUM(frozen_amount) cash FROM trade_order
 WHERE side='BUY' AND status='PENDING' GROUP BY account_id
)
SELECT f.account_id FROM fund_account f LEFT JOIN pending b USING(account_id)
WHERE f.frozen_balance<>COALESCE(b.cash,0)
UNION ALL
SELECT b.account_id FROM pending b LEFT JOIN fund_account f USING(account_id) WHERE f.account_id IS NULL;

-- R8 all order, execution, reserve and settlement links
WITH postings AS (
 SELECT account_id,order_id,
   SUM(flow_type='ORDER_FREEZE') nf,SUM(flow_type='ORDER_UNFREEZE') nu,
   SUM(IF(flow_type='ORDER_FREEZE',-amount,0)) reserved,
   SUM(IF(flow_type='ORDER_UNFREEZE',amount,0)) refund,
   COUNT(execution_id) ns,MAX(execution_id) eid,MAX(IF(execution_id IS NOT NULL,flow_type,NULL)) kind,
   SUM(settlement_amount) paid
 FROM fund_flow WHERE order_id IS NOT NULL GROUP BY account_id,order_id
)
SELECT o.id FROM trade_order o LEFT JOIN trade_execution e ON e.order_id=o.id
LEFT JOIN postings f ON f.account_id=o.account_id AND f.order_id=o.id
WHERE (o.status='FILLED')<>(e.id IS NOT NULL)
 OR (e.id IS NOT NULL AND (e.account_id<>o.account_id OR e.security_id<>o.security_id OR e.side<>o.side
      OR e.quantity<>o.order_quantity OR NOT(e.market_trade_date<=>o.target_trade_date)
      OR IF(o.side='BUY',e.price>o.order_price,e.price<o.order_price)
      OR NOT(f.eid<=>e.id) OR f.kind<>CONCAT(e.side,'_SETTLEMENT')
      OR f.paid<>IF(o.side='BUY',e.amount+e.commission,e.amount-e.commission)))
 OR COALESCE(f.ns,0)<>(o.status='FILLED')
 OR COALESCE(f.nf,0)<>(o.side='BUY') OR COALESCE(f.reserved,0)<>o.frozen_amount
 OR COALESCE(f.nu,0)<>(COALESCE(f.refund,0)>0)
 OR COALESCE(f.refund,0)<>CASE WHEN o.side='SELL' OR o.status='PENDING' THEN 0
      WHEN o.status='FILLED' THEN o.frozen_amount-e.amount-e.commission ELSE o.frozen_amount END
UNION
SELECT e.order_id FROM trade_execution e LEFT JOIN trade_order o ON e.order_id=o.id WHERE o.id IS NULL;

-- R9 balance continuity, endpoints and ownership
WITH chain AS (
 SELECT f.*,LAG(balance_after) OVER w prev_a,LAG(frozen_after) OVER w prev_f,
   LEAD(id) OVER w next_id FROM fund_flow f WINDOW w AS (PARTITION BY account_id ORDER BY id)
)
SELECT c.account_id FROM chain c LEFT JOIN fund_account a USING(account_id)
LEFT JOIN trade_order o ON o.id=c.order_id AND o.account_id=c.account_id
LEFT JOIN trade_execution e ON e.id=c.execution_id AND e.order_id=c.order_id AND e.account_id=c.account_id
WHERE a.account_id IS NULL OR (c.order_id IS NOT NULL AND o.id IS NULL)
 OR (c.execution_id IS NOT NULL AND e.id IS NULL)
 OR (c.prev_a IS NULL)<>(c.flow_type='INIT')
 OR COALESCE(c.prev_a,0)<>c.balance_before OR COALESCE(c.prev_f,0)<>c.frozen_before
 OR c.balance_after<>c.balance_before+c.amount
 OR c.frozen_after-c.frozen_before<>CASE WHEN c.flow_type='BUY_SETTLEMENT' THEN -c.settlement_amount
     WHEN c.flow_type IN ('ORDER_FREEZE','ORDER_UNFREEZE') THEN -c.amount ELSE 0 END
 OR LEAST(c.balance_after,c.frozen_after)<0 OR c.balance_after+c.frozen_after>1000000000
 OR (c.next_id IS NULL AND (a.available_balance<>c.balance_after OR a.frozen_balance<>c.frozen_after))
UNION
SELECT a.account_id FROM fund_account a LEFT JOIN fund_flow f USING(account_id) WHERE f.id IS NULL;
