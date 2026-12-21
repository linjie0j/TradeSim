"""Independent streaming R4 + SELL cost oracle. Decimal precision is not inherited from Java."""
from seed import *
from decimal import Decimal as D,ROUND_HALF_UP,getcontext
getcontext().prec=50
q('start transaction with consistent snapshot, read only')
positions={(a,s):(n,cost) for a,s,n,cost in q('select account_id,security_id,total_quantity,cost_amount from trade_position')}
lots={}
total=sales=0
with c.cursor(pymysql.cursors.SSCursor) as stream:
 stream.execute('select account_id,security_id,side,quantity,amount,commission,allocated_sell_cost from trade_execution order by account_id,id')
 for a1,s,side,n,amount,fee,allocated in stream:
  total+=1
  units,cost=lots.get((a1,s),(0,D(0)))
  if side=='BUY':
   assert allocated is None
   lots[a1,s]=units+n,cost+amount+fee
  else:
   assert side=='SELL' and 0<n<=units
   sales+=1
   part=cost if units==n else (cost*n/units).quantize(D('0.0001'),rounding=ROUND_HALF_UP)
   assert part==allocated
   lots[a1,s]=units-n,cost-part
assert lots==positions
c.rollback()
print('R4 stream',total,'executions',sales,'sales',len(lots),'positions, discrepancies 0')