from lab import *
import json,datetime,hashlib
d=json.loads((root/'reference.json').read_text('utf8'))
PERF_PORT=int(os.environ.get('P6_PERF_PORT','11973'))
a=d['fund_account'][0]['account_id']
u=d['trade_account'][0]['user_id']
sec=d['security'][0]['id']
db='trade_sim_perf'
c=connect(PERF_PORT,db)
cur=c.cursor()
def q(s,args=None):
 cur.execute(s,args)
 return cur.fetchall()
def insert(t,rs):
 if not rs:return
 ks=[k for k in rs[0] if k not in ('parent_key','current_slot')]
 cur.executemany(f"insert into {t} ({','.join(ks)}) values ({','.join(['%s']*len(ks))})",[tuple(r[k] for k in ks) for r in rs])
base='sys_user trade_account fund_account trade_order trade_execution trade_position position_t1_release fund_flow account_asset_snapshot position_valuation_snapshot portfolio_snapshot_batch portfolio_snapshot_batch_item portfolio_snapshot_pointer'.split()
def start():
 c.begin()
 for t in 'security security_daily_bar market_trade_calendar market_sync_log portfolio_snapshot_run'.split()+base:
  insert(t,d[t])
  for row in d[t]:
   fields=[k for k in row if k not in ('parent_key','current_slot')]
   assert q('select 1 from '+t+' where '+' and '.join(k+' <=> %s' for k in fields),tuple(row[k] for k in fields)),t
 c.commit()
 print('reference exact',a,u,sec)
def clone(lo,hi):
 q('create temporary table nums(n int primary key)')
 cur.executemany('insert into nums values(%s)',[(i,) for i in range(lo,hi+1)])
 c.begin()
 for t in base:
  ks=[k for k in d[t][0] if k not in ('parent_key','current_slot')]
  expr=[]
  for k in ks:
   v=k
   if k in ['id','user_id','account_id','order_id','execution_id','basis_snapshot_id','snapshot_id','batch_id','active_batch_id']:v=k+'+n*1000000'
   if k=='username':v="concat('bench',n)"
   if k=='request_id' and t=='fund_flow':v="""case when flow_type in ('ORDER_FREEZE','ORDER_UNFREEZE') then concat(left(request_id,3),order_id+n*1000000)
     when flow_type in ('BUY_SETTLEMENT','SELL_SETTLEMENT') then concat(left(request_id,3),execution_id+n*1000000) else request_id end"""
   expr.append(v)
  pred={'sys_user':f'id={u}','trade_account':f'id={a}'}.get(t,f'account_id={a}')
  q(f"insert into {t} ({','.join(ks)}) select {','.join(expr)} from {t} cross join nums where {pred}"+(" order by n,id" if "id" in ks else ""))
 c.commit()
def stats():
 print('scale',[(t,q('select count(*) from '+t)[0][0]) for t in base], 'bytes',q("select sum(data_length+index_length) from information_schema.tables where table_schema=database()"))
def check(stream_cost=False):
 stream_checked=False
 for name in ['v0.9.0-position','v0.9.0-trade','v0.10.0-portfolio','v0.10.0-snapshot','v0.10.0-phase62-return']:
  for i,s in enumerate(re.sub('--[^\n]*','',Path('sql/'+name+'-reconcile.sql').read_text('utf8')).split(';')):
   if not s.strip():continue
   is_cost_replay=(name=='v0.9.0-position' and i==3) or (name=='v0.10.0-portfolio' and ("'R12_POSITION_COST'" in s or "'R12_SELL_ALLOCATION'" in s))
   if stream_cost and is_cost_replay:
    assert 'WITH RECURSIVE' in s and ('final_cost AS' in s or 'expected_sell AS' in s)
    if not stream_checked:
     subprocess.run([sys.executable,'scripts/performance/stream.py'],check=True)
     stream_checked=True
    print(name,i,'SQL NOT RUN; independent Decimal stream covers quantity, remaining cost and SELL allocations',flush=True)
    continue
   now=time.monotonic()
   r=q(s)
   print(name,i,len(r),round(time.monotonic()-now,3),str(r[:1])[:120],flush=True)
   assert not r
if __name__=='__main__':
 now=time.monotonic()
 if sys.argv[1]=='start':start()
 if sys.argv[1]=='clone':clone(int(sys.argv[2]),int(sys.argv[3]))
 print('seconds',time.monotonic()-now)
 stats()
 if sys.argv[1]=='check':check('--stream' in sys.argv)
