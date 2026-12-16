-- R1
SELECT account_id,security_id FROM trade_position
WHERE total_quantity<>available_quantity+frozen_quantity+t1_locked_quantity
   OR LEAST(total_quantity,available_quantity,frozen_quantity,t1_locked_quantity)<0;

-- R2
WITH pending AS (
 SELECT account_id,security_id,SUM(quantity) qty FROM position_t1_release
 WHERE status='PENDING' GROUP BY account_id,security_id
)
SELECT p.account_id,p.security_id FROM trade_position p LEFT JOIN pending r USING(account_id,security_id)
WHERE p.t1_locked_quantity<>COALESCE(r.qty,0)
UNION
SELECT r.account_id,r.security_id FROM position_t1_release r
LEFT JOIN trade_position p USING(account_id,security_id)
LEFT JOIN trade_execution e ON e.id=r.execution_id AND e.account_id=r.account_id AND e.security_id=r.security_id
WHERE p.id IS NULL OR e.id IS NULL OR e.side<>'BUY' OR e.quantity<>r.quantity;

-- R3 net shares
WITH net AS (
 SELECT account_id,security_id,SUM(IF(side='BUY',quantity,-quantity)) qty
 FROM trade_execution GROUP BY account_id,security_id
)
SELECT p.account_id,p.security_id FROM trade_position p LEFT JOIN net n USING(account_id,security_id)
WHERE n.qty IS NULL OR p.total_quantity<>n.qty
UNION ALL
SELECT n.account_id,n.security_id FROM net n LEFT JOIN trade_position p USING(account_id,security_id)
WHERE p.id IS NULL;

-- R4 replay in actual account-serialized execution order. Units are 0.0001 yuan.
-- Use integer remainder to avoid rounding a repeating quotient twice.
WITH RECURSIVE ranked AS (
 SELECT account_id,security_id,side,quantity,(amount+commission)*10000 units,
        ROW_NUMBER() OVER(PARTITION BY account_id,security_id ORDER BY id) seq,
        COUNT(*) OVER(PARTITION BY account_id,security_id) last_seq
 FROM trade_execution
), replay(account_id,security_id,seq,qty,cost) AS (
 SELECT account_id,security_id,0,CAST(0 AS SIGNED),CAST(0 AS DECIMAL(40,0))
 FROM ranked WHERE seq=1
 UNION ALL
 SELECT r.account_id,r.security_id,e.seq,r.qty+IF(e.side='BUY',e.quantity,-e.quantity),
   CASE WHEN r.cost IS NULL THEN NULL
        WHEN e.side='BUY' THEN r.cost+e.units
        WHEN r.qty<e.quantity THEN NULL
        WHEN r.qty=e.quantity THEN 0
        ELSE r.cost-(r.cost*e.quantity-MOD(r.cost*e.quantity,r.qty))/r.qty
                   -IF(2*MOD(r.cost*e.quantity,r.qty)>=r.qty,1,0) END
 FROM replay r JOIN ranked e ON e.account_id=r.account_id AND e.security_id=r.security_id AND e.seq=r.seq+1
), final_cost AS (
 SELECT r.* FROM replay r JOIN ranked e USING(account_id,security_id,seq) WHERE e.seq=e.last_seq
)
SELECT /*+ SET_VAR(cte_max_recursion_depth=1000000) */ p.account_id,p.security_id
FROM trade_position p LEFT JOIN final_cost c USING(account_id,security_id)
WHERE c.cost IS NULL OR p.cost_amount*10000<>c.cost
UNION ALL
SELECT c.account_id,c.security_id FROM final_cost c LEFT JOIN trade_position p USING(account_id,security_id)
WHERE p.id IS NULL;

-- R5
SELECT e.id FROM trade_execution e LEFT JOIN position_t1_release r ON r.execution_id=e.id
WHERE e.side='BUY' GROUP BY e.id HAVING COUNT(r.id)<>1
UNION
SELECT r.execution_id FROM position_t1_release r
LEFT JOIN trade_execution e ON e.id=r.execution_id
LEFT JOIN trade_position p ON p.account_id=r.account_id AND p.security_id=r.security_id
WHERE e.id IS NULL OR p.id IS NULL OR e.side<>'BUY' OR e.account_id<>r.account_id
   OR e.security_id<>r.security_id OR e.quantity<>r.quantity
   OR r.status NOT IN ('PENDING','RELEASED') OR (r.status='PENDING')<>(r.released_at IS NULL);
