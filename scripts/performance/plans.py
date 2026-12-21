from seed import *
from statistics import median
H=3207000000
ids=[a+1000000,sec,H]
queries=[
"select id,status from sys_user where username='bench1'",
f"select * from trade_account where user_id={u+1000000}",
"select * from fund_account where account_id={a}",
"select * from fund_flow where account_id={h} order by id desc limit 10",
"select count(*) from fund_flow where account_id={h}",
"select id,code from security order by code,id limit 20",
"select id from security where exchange='SSE' and code like '605%' order by code limit 20",
"select * from security_daily_bar where security_id={s} order by trade_date desc limit 1",
"select * from security_daily_bar where security_id={s} and trade_date between '2026-12-09' and '2026-12-18'",
"select * from trade_order where account_id={h} order by trade_date desc,id desc limit 10",
"select id from trade_order where account_id={a} and request_id='00000000-0000-0000-0000-000000000001'",
"select id from trade_order where status='PENDING' and target_trade_date='2026-12-21' and id>0 order by id limit 100",
"select * from trade_position where account_id=3204000000 and total_quantity>0 order by id limit 20",
"select * from trade_execution where account_id={h} order by confirmed_at desc,id desc limit 10",
"select id from position_t1_release where status='PENDING' and release_date<='2026-12-21' order by release_date,id limit 100",
"select sum(amount) from fund_flow where account_id={h} and flow_type in ('INIT','DEPOSIT','WITHDRAW') having sum(flow_type='INIT')=1",
"select id,security_id,side,quantity,amount,commission,allocated_sell_cost from trade_execution where account_id={h} and id>3207050000 order by id limit 1024",
"select b.security_id,b.trade_date,b.close_price,b.trade_status,b.adjustment_flag,b.data_source from trade_position p join security_daily_bar b on b.security_id=p.security_id where p.account_id=3204000000 and p.total_quantity>0 and b.trade_date between '2026-09-01' and '2026-12-18'",
"select e.*,s.code from trade_execution e join security s on s.id=e.security_id where e.account_id={h} and e.side='SELL' order by e.confirmed_at desc,e.id desc limit 49990,10",
"select account_id from fund_account where account_id>0 order by account_id limit 100",
"select * from account_asset_snapshot where account_id={a} and valuation_date between '2026-08-05' and '2026-12-18' order by valuation_date",
"select s.* from portfolio_snapshot_pointer p join portfolio_snapshot_batch_item i on i.batch_id=p.active_batch_id join account_asset_snapshot s on i.snapshot_id=s.id where p.account_id={a} and i.valuation_date between '2026-08-05' and '2026-12-18' order by i.valuation_date",
"select * from portfolio_snapshot_pointer where account_id={a}",
"select p.*,s.name from trade_position p join security s on s.id=p.security_id where p.account_id=3204000000 and p.total_quantity>0",
"select id,amount,accounting_event_at from fund_flow where account_id={h} and accounting_event_at<='2026-12-18 15:00:00' order by id limit 1024"]
def plans():
 out=[]
 for query in queries:
  query=query.format(a=ids[0],s=sec,h=H)
  plan=q('explain '+query)
  fields=[x[0] for x in cur.description]
  samples=[]
  for _ in range(3):
   start=time.perf_counter()
   result=q(query)
   samples.append(round((time.perf_counter()-start)*1000,3))
  out.append([query,[dict(zip(fields,r)) for r in plan],len(result),samples])
  print(len(out),len(result),median(samples),[(r[2],r[4],r[6],r[9]) for r in plan])
 (root/'plans.json').write_text(json.dumps(out,default=str))
if __name__=='__main__':plans()