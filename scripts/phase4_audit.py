"""Run only against the service fixture in SnapshotTest, from repository root."""
import os,sys
from pathlib import Path
import datetime as dt
if not __debug__: raise RuntimeError('Assertions required')
exec(Path('scripts/phase21.py').read_text(encoding='utf8').split("if sys.argv[1]=='base'")[0].replace("\nc=connect()\n","\n"))
port=os.environ.get('TRADESIM_TEST_DB_PORT','3306')
if port in ('11972','11982','11984'):
    from lab import connect as isolated,root
    import json
    c=isolated(int(port),'trade_sim_test')
    if os.environ.get('P6_CAPTURE')=='1':
        tables=[r[0] for r in q("show tables")]
        data={}
        for t in tables:
            with c.cursor() as cur:
                cur.execute("select * from `"+t+"`")
                data[t]=[dict(zip([d[0] for d in cur.description],row)) for row in cur]
        (root/'reference.json').write_text(json.dumps(data,default=str),encoding='utf8')
elif port=='3306':
    c=connect()
elif port in ('11986','11987'):
    c=pymysql.connect(host='127.0.0.1',port=int(port),user='root',password=os.environ['DB_PASSWORD'],
                      database='trade_sim_test',autocommit=True)
    identity=q('select database(),@@port,version(),@@server_uuid,@@bind_address,@@foreign_key_checks,@@unique_checks,@@sql_mode')[0]
    if identity[:5]!=('trade_sim_test',int(port),'8.0.46',os.environ.get('TRADESIM_TEST_DB_EXPECTED_UUID'),'127.0.0.1') \
            or identity[5:7]!=(1,1) or 'STRICT' not in identity[7]:
        raise RuntimeError('isolated audit database identity verification failed')
elif port=='11988':
    c=pymysql.connect(host='127.0.0.1',port=11988,user='root',password=os.environ['DB_PASSWORD'],
                      database='trade_sim_test',autocommit=True)
    identity=q('select database(),@@port,version(),@@server_uuid,@@foreign_key_checks,@@unique_checks,@@sql_mode')[0]
    if identity[:4]!=('trade_sim_test',11988,'8.4.13',os.environ.get('TRADESIM_TEST_DB_EXPECTED_UUID')) \
            or not identity[3] or identity[4:6]!=(1,1) or 'STRICT' not in identity[6]:
        raise RuntimeError('isolated MySQL 8.4 audit database identity verification failed')
else:
    raise RuntimeError('unrecognized test database port')
account=int(sys.argv[1])
assert q("select 1 from portfolio_snapshot_pointer where account_id=%s",(account,))
def statements(name):
    sql=Path(f'sql/{name}.sql').read_text(encoding='utf8')
    return [s.strip() for s in re.sub('--[^\n]*','',sql).split(';') if s.strip()]
checks=sum([statements(name) for name in ['v0.9.0-position-reconcile','v0.9.0-trade-reconcile',
                                         'v0.10.0-portfolio-reconcile','v0.10.0-snapshot-reconcile']],[])
q('start transaction with consistent snapshot, read only')
def audit():
    return [
        row for s in checks if not s.startswith('SET') for row in q(s)]
for s in checks:
    if s.startswith('SET'):q(s)
print('R1-21',len(checks),audit())
assert not audit()
visible="""select s.id,s.account_id,s.valuation_date,s.cash_assets,s.total_assets,s.daily_return,s.cumulative_return,
s.net_capital,s.remaining_cost,s.realized_pnl,s.valuation_cutoff_at from portfolio_snapshot_pointer p
join portfolio_snapshot_batch_item i on i.batch_id=p.active_batch_id join account_asset_snapshot s on i.snapshot_id=s.id"""
prev={}
round12=lambda x:x.quantize(D('0.000000000001'))
def micros(td):return td//dt.timedelta(microseconds=1)
rows=q(visible+' order by s.account_id,s.valuation_date')
assert len(rows)>3 and len({r[1] for r in rows})>=3
for sid,a,day,cash,assets,daily,cumulative,capital,cost,real,end in rows:
    flows=q("""select flow_type,amount,settlement_amount,coalesce(accounting_event_at,create_time)
        from fund_flow where account_id=%s and coalesce(accounting_event_at,create_time)<=%s order by id""",(a,end))
    external=[(x,t) for kind,x,_,t in flows if kind in ('INIT','DEPOSIT','WITHDRAW')]
    assert sum(x for x,t in external)==capital
    assert capital+sum(val if k=='SELL_SETTLEMENT' else -val if k=='BUY_SETTLEMENT' else 0 for k,_,val,_ in flows)==cash
    lots={}
    gain=D(0)
    for sec,side,n,m,fee in q("""select security_id,side,quantity,amount,commission from trade_execution
            where account_id=%s and coalesce(accounting_event_at,confirmed_at)<=%s order by id""",(a,end)):
        num,amt=lots.get(sec,(0,D(0)))
        if side=='BUY':lots[sec]=(num+n,amt+m+fee)
        else:
            sold=round(amt*n/num,4)
            gain+=m-fee-sold
            lots[sec]=(num-n,amt-sold)
    assert gain==real and sum(v for _,v in lots.values())==cost
    assert {k:v for k,v in lots.items() if v[0]}=={k:(n,m) for k,n,m in q(
        'select security_id,total_quantity,remaining_cost from position_valuation_snapshot where snapshot_id=%s',(sid,))}
    r=chain=None
    if a in prev:
        start,opening,last=prev[a]
        interval=[(x,t) for x,t in external if start<t<=end]
        if opening and assets is not None:
            den=opening+sum(x*micros(end-t)/micros(end-start) for x,t in interval)
            if den>0:
                r=round12((assets-opening-sum(x for x,t in interval))/den)
                chain=round12((1+(last or 0))*(1+r)-1)
    assert (r,chain)==(daily,cumulative),(sid,r,chain,daily,cumulative)
    prev[a]=end,assets,chain
    print('Decimal',sid,day,cash,assets,daily,cumulative)
b=q(f'select active_batch_id from portfolio_snapshot_pointer where account_id={account}')[0][0]
plans=[
 'select id from trade_account where id>0 order by id limit 100',
 f'select f.*,e.amount from fund_flow f left join trade_execution e on e.account_id=f.account_id and e.id=f.execution_id where f.account_id={account} and f.id>0 order by f.id limit 512',
 f'select * from trade_execution where account_id={account} and id>0 order by id limit 1024',
 "select b.* from security s join security_daily_bar b on b.security_id=s.id where s.id in ("+','.join(str(i) for i, in q('select id from security'))+") and trade_date between '2026-12-09' and '2026-12-18'",
 "select status from market_sync_log where task_type='DAILY_BAR' and '2026-12-14' between target_start_date and target_end_date order by started_at desc,id desc limit 1",
 f'select * from portfolio_snapshot_batch_item where batch_id={b} order by valuation_date',
 f'select active_batch_id from portfolio_snapshot_pointer where account_id={account}',
 visible+f" where p.account_id={account} and i.valuation_date between '2026-12-09' and '2026-12-18' order by i.valuation_date",
 'select p.*,s.name from trade_position p join security s on s.id=p.security_id where p.account_id='+str(q('select account_id from trade_position where total_quantity>0 limit 1')[0][0])+' and p.total_quantity>0']
for i,s in enumerate(plans,1):
    plan=q('explain format=traditional '+s)
    t=time.perf_counter()
    result=q(s)
    assert result
    print('PLAN',i,len(result),round((time.perf_counter()-t)*1000,3),[(r[2],r[4],r[6],r[9]) for r in plan])
c.rollback()
# Negative controls, all rolled back. Never touch accounts outside the caller's fixture.
sid=next(i for i,a,_,_,_,r,*_ in rows if a==account and r is not None)
rid=q(f'select run_id from portfolio_snapshot_batch where id={b}')[0][0]
for n,change in enumerate([
 f'update portfolio_snapshot_pointer set version=version+1 where account_id={account}',
 f'delete from portfolio_snapshot_batch_item where batch_id={b} order by valuation_date limit 1',
 f'update account_asset_snapshot set basis_snapshot_id=null where id={sid}',
 f'update portfolio_snapshot_run set candidate_account_count=candidate_account_count+1 where id={rid}'],18):
    c.begin()
    try:
        q(change)
        hits=q(checks[n-22])
        print('injected',n,hits)
        assert hits
    finally:c.rollback()
    assert not audit()
# A balanced but incomplete summary must still fail the execution-set comparison.
target=next(i for i,a,_,_,_,_,_,_,amount,*_ in rows if a==account and amount>0)
c.begin()
try:
    q("delete from position_valuation_snapshot where snapshot_id=%s and account_id=%s",(target,account))
    q("""update account_asset_snapshot set position_count=0,remaining_cost=0,known_market_value=0,
         total_market_value=0,total_assets=cash_assets,unrealized_pnl=0,realized_pnl=cash_assets-net_capital,
         total_pnl=cash_assets-net_capital where id=%s and account_id=%s""",(target,account))
    hits=q(next(s for s in checks if "'R15_MISSING'" in s))
    print('omitted detail and reduced total',hits)
    assert any(x[0]=='R15_MISSING' and x[1]==target for x in hits)
finally:c.rollback()
assert not audit()
print('RESTORED R1-21',audit())
c.close()
