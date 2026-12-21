"""Isolated MySQL acceptance. Run base, test or plans from the repository root.
test and plans require P21_BACKUP pointing at the original pre-v0.10 SQL dump.
The old and migrate modes are historical and must not be used for the Phase 3 upgrade.
"""
import pymysql,os,json,re,sys,time,threading,datetime as dt
from pathlib import Path
from decimal import Decimal as D,getcontext,ROUND_HALF_UP
getcontext().prec=50
getcontext().rounding=ROUND_HALF_UP
def query(c,s,a=None):
    with c.cursor() as q:
        q.execute(s,a)
        return list(q.fetchall()) if q.description else q.lastrowid
def connect():
    c=pymysql.connect(host='127.0.0.1',port=3306,user='root',password=os.environ['DB_PASSWORD'],database='trade_sim_test',autocommit=True)
    i=query(c,'select database(),@@port,version(),@@server_uuid,@@foreign_key_checks,@@unique_checks,@@sql_mode')[0]
    if i[:6]!=('trade_sim_test',3306,'26.10.0','2616e2a2-e407-11f1-becf-00ff2aee923e',1,1) or 'STRICT' not in i[-1] or query(c,"select 1 from information_schema.key_column_usage where (table_schema=database() and referenced_table_schema<>database()) or (table_schema<>database() and referenced_table_schema=database())"):
        raise RuntimeError(i)
    query(c,"set time_zone='+08:00'")
    return c
c=connect()
def q(s,a=None):return query(c,s,a)
def baseline():
    print('jdbc:mysql://127.0.0.1:3306/trade_sim_test',q('select database(),@@port,version(),@@server_uuid,@@foreign_key_checks,@@unique_checks,@@sql_mode'),q('select trx_id,trx_mysql_thread_id from information_schema.innodb_trx'),q("select id,command from information_schema.processlist where db=database()"),q('show triggers'))
    tables=q('show tables')
    print({t:q('select count(*) from '+t)[0][0] for t, in tables},q('select * from portfolio_legacy_sell_cost_watermark'))
    for t, in tables:print(q('show create table '+t)[0][1])
if sys.argv[1]=='base':
    baseline()
    sys.exit()
import uuid
def ins(t,**kw):
    return q('insert into '+t+' ('+','.join(kw)+') values ('+','.join(['%s']*len(kw))+')',tuple(kw.values()))
def sec(code):
    return ins('security',code=code,name='p21',exchange='SSE',board='MAIN',security_type='STOCK',listing_status='LISTED',current_st_status='NORMAL',st_status_date='2026-11-30')
def reject(sql,codes=(3819,1452,1062,1048,1264)):
    q('savepoint probe')
    try:q(sql)
    except pymysql.Error as ex:
        q('get diagnostics condition 1 @state=RETURNED_SQLSTATE')
        print(sql,ex.args,q('select @state'))
        assert ex.args[0] in codes
    else:raise AssertionError(sql)
    finally:q('rollback to probe')
bar="insert into security_daily_bar(security_id,trade_date,open_price,high_price,low_price,close_price,volume,amount,trade_status,is_st) values (%s,'2026-11-30',10,11,9,10,100,1000,1,0)"
migration=Path('sql/v0.10.0-market-price-basis.sql').read_text(encoding='utf8')
if not __debug__:raise RuntimeError('assertions required')
if sys.argv[1]=='migrate':
    assert len(q('show tables'))==18 and not q('show triggers') and not q('select * from information_schema.innodb_trx')
    assert all(not q('select 1 from '+t+' limit 1') for t, in q('show tables') if 'watermark' not in t)
    ddl=' '.join(q('show create table '+t)[0][1] for t, in q('show tables'))
    assert all(k in ddl for k in re.findall(r'(?:CONSTRAINT|KEY|CREATE TABLE) (\w+)',Path('sql/v0.10.0-portfolio.sql').read_text()) if k!='REFERENCES')
    assert not q("show columns from security_daily_bar like 'adjustment_flag'")
    c.begin()
    x=sec('600099')
    q(bar%x)
    before=q('select * from security_daily_bar')
    try:
        q(migration)
        print(x,before,q('select * from security_daily_bar'))
        assert q('select * from security_daily_bar')==[before[0]+(None,)]
        c.begin()
        q(bar%x+' on duplicate key update close_price=11')
        for flag in (1,2,3,3):
            q(bar.replace('is_st)','is_st,adjustment_flag)').replace('1,0)',f'1,0,{flag})')%x+f' on duplicate key update close_price=10,adjustment_flag={flag}')
            assert q('select adjustment_flag from security_daily_bar')==[(str(flag),)]
        reject('update security_daily_bar set adjustment_flag=4')
        reject('update security_daily_bar set close_price=0')
        reject(bar%x)
        q(bar%x+' on duplicate key update close_price=11')
        print('legacy hazard',q('select close_price,adjustment_flag from security_daily_bar'))
        c.rollback()
    finally:
        c.rollback()
        c.begin()
        q(f"delete from security_daily_bar where security_id={x} and trade_date='2026-11-30'")
        q(f"delete from security where id={x} and code='600099'")
        c.commit()
    sys.exit()
if sys.argv[1]=='old':
    import v010_portfolio_acceptance as old
    c.begin()
    c.cursorclass=pymysql.cursors.DictCursor
    pymysql.connect=lambda **kw:c
    c.commit=lambda:sys.exit('commit prevented')
    try:old.main()
    except Exception as ex:print(ex,getattr(ex,'sqlstate',None))
    sys.exit()

if not __debug__ or sys.argv[1] not in ('test','plans'):raise RuntimeError('use test or plans, without -O')
assert all(not q('select 1 from '+t+' limit 1') for t, in q('show tables') if 'watermark' not in t)
days=[dt.date(2026,12,i) for i in range(1,24)]
d=[x for x in days if x.weekday()<5]
def at(i,h=10):return dt.datetime.combine(d[i],dt.time(h))
def key():return str(uuid.uuid4())
def log(kind,i,j,n,when):
    return ins('market_sync_log',task_type=kind,trigger_type='MANUAL',target_start_date=d[i],target_end_date=d[j],status='SUCCESS',source_record_count=n,imported_count=n,started_at=when,finished_at=when)
c.begin()
for day in days:ins('market_trade_calendar',market_code='CN_A',calendar_date=day,is_trading_day=int(day in d))
log('TRADE_CALENDAR',0,len(d)-1,len(days),at(0,8))
X,Y,Z,W=[sec('60000'+str(i)) for i in range(4)]
logs={}
def price(s,i,p,flag='3',status=1):
    when=at(5 if i==3 else i,16)
    ins('security_daily_bar',security_id=s,trade_date=d[i],open_price=p,high_price=p,low_price=p,close_price=p,volume=1000*status,amount=p*1000*status,trade_status=status,is_st=0,adjustment_flag=flag)
    logs[s,i]=log('DAILY_BAR',i,i,1,when)
for i,p in [(1,10),(3,8),(4,12),(6,9),(8,10),(9,10),(10,11),(11,12)]:price(X,i,p)
for i in [1,9,10,11]:price(Y,i,20 if i==1 else D('20.05'))
for i in [1,9,10,11]:price(Z,i,10,status=int(i<10))
price(W,10,7)
price(W,11,7,None)
def account(name):
    u=ins('sys_user',username='phase21'+name,password_hash='dummy',status='ACTIVE',create_time=at(0,8))
    a=ins('trade_account',user_id=u,account_name=name,create_time=at(0,8))
    ins('fund_account',account_id=a,available_balance=0,frozen_balance=0,create_time=at(0,9))
    flow(a,'INIT',1000000,at(0,9),'INIT')
    return a
def flow(a,t,m,h,k=None,o=None,e=None,p=0):
    b,f=q(f'select available_balance,frozen_balance from fund_account where account_id={a}')[0]
    g=f-m if t.startswith('ORDER') else f-p if t=='BUY_SETTLEMENT' else f
    ins('fund_flow',account_id=a,flow_type=t,amount=m,balance_before=b,balance_after=b+m,frozen_before=f,frozen_after=g,settlement_amount=p,request_id=k or key(),order_id=o,execution_id=e,create_time=h,accounting_event_at=h)
    q('update fund_account set available_balance=%s,frozen_balance=%s where account_id=%s',(b+m,g,a))
A,B,C=[account(x) for x in 'ABC']
def order(a,s,i,p,n=100,sell=False):
    h=at(i-1)
    r=0 if sell else p*n+5
    o=ins('trade_order',account_id=a,security_id=s,side='SELL' if sell else 'BUY',order_type='LIMIT',order_price=p,order_quantity=n,order_amount=p*n,estimated_fee=5,frozen_amount=r,status='PENDING',request_id=key(),trade_date=d[i-1],target_trade_date=d[i],expire_time=at(i,15),create_time=h,update_time=h)
    if sell:
        q(f'update trade_position set available_quantity=available_quantity-{n},frozen_quantity=frozen_quantity+{n} where account_id={a} and security_id={s}')
        assert q('select row_count()')==[(1,)]
    else:flow(a,'ORDER_FREEZE',-r,h,'OF:'+str(o),o)
    return a,s,i,n,sell,r,o
def fill(row,p,cost=None,pending=False):
    a,s,i,n,sell,r,o=row
    h=at(5 if i==3 else i,17)
    e=ins('trade_execution',account_id=a,security_id=s,order_id=o,side='SELL' if sell else 'BUY',quantity=n,price=p,amount=n*p,commission=5,allocated_sell_cost=cost,market_trade_date=d[i],market_sync_log_id=logs[s,i],confirmed_at=h,accounting_event_at=h)
    where=f' where account_id={a} and security_id={s}'
    if sell:
        flow(a,'SELL_SETTLEMENT',p*n-5,h,'SS:'+str(e),o,e,p*n-5)
        q(f'update trade_position set frozen_quantity=frozen_quantity-{n},total_quantity=total_quantity-{n},cost_amount=cost_amount-{cost}'+where)
    else:
        m=p*n+5
        flow(a,'BUY_SETTLEMENT',0,h,'BS:'+str(e),o,e,m)
        if r>m:flow(a,'ORDER_UNFREEZE',r-m,h,'OU:'+str(o),o)
        q(f'insert into trade_position(account_id,security_id,total_quantity,available_quantity,frozen_quantity,t1_locked_quantity,cost_amount) values({a},{s},{n},0,0,{n},{m}) on duplicate key update total_quantity=total_quantity+{n},cost_amount=cost_amount+{m},t1_locked_quantity=t1_locked_quantity+{n}')
        release=at(i+1,9) if i!=3 else at(5,18)
        ins('position_t1_release',account_id=a,security_id=s,execution_id=e,quantity=n,release_date=d[i+1],status='PENDING' if pending else 'RELEASED',released_at=None if pending else release,create_time=h)
        if not pending:q(f'update trade_position set available_quantity=available_quantity+{n},t1_locked_quantity=t1_locked_quantity-{n}'+where)
    q("update trade_order set status='FILLED',close_time=%s,update_time=%s where id=%s",(h,h,o))
    return e
ax=order(A,X,1,11,200)
ay=order(A,Y,1,20)
first=fill(ax,10)
fill(ay,20)
late=order(A,X,3,8)
sell1=fill(order(A,X,4,12,100,True),12,D('1002.5'))
fill(late,8)
fill(order(A,X,6,9),9)
sell2=fill(order(A,X,8,10,100,True),10,D('904.1667'))
order(A,X,12,12,100,True)
bx=order(B,X,1,10)
bz=order(B,Z,1,10)
fill(bx,10)
fill(bz,10)
flow(B,'DEPOSIT',2000,at(7))
flow(B,'WITHDRAW',-500,at(8))
bw=order(B,W,10,7)
fill(bw,7,pending=True)
order(B,Y,12,20)
fill(order(C,X,1,10),10)
cs=fill(order(C,X,4,12,100,True),12,1005)
flow(C,'WITHDRAW',-1000190,at(6))
q("update trade_account set status='CLOSED',close_time=%s where id=%s",(at(10),C))
flow(A,'DEPOSIT',1200,at(10,9))
flow(A,'WITHDRAW',-240,at(11,14))
print('owners',A,B,C,'executions',q('select id,account_id,security_id,side,quantity,price,allocated_sell_cost from trade_execution order by id'))
def statements(path):
    return [x.strip() for x in re.sub('--[^\n]*','',Path('sql/'+path+'.sql').read_text(encoding='utf8')).split(';') if x.strip()]
old=statements('v0.9.0-position-reconcile')+statements('v0.9.0-trade-reconcile')
raw=statements('v0.10.0-portfolio-reconcile')
print('R1-9',[q(s) for s in old])

def task(i,count):
    return ins('portfolio_snapshot_run',valuation_date=d[i],status='COMPLETE',candidate_account_count=count,success_count=count,created_at=at(i,18),started_at=at(i,18),finished_at=at(i,19))
runs={i:task(i,3 if i==9 else 2) for i in (9,10,11)}
def detail(sid,a,s,n,cost,i,p,freeze=0,lock=0,lag=0):
    status='UNAVAILABLE' if not p else 'ESTIMATED' if lag else 'COMPLETE'
    return ins('position_valuation_snapshot',snapshot_id=sid,account_id=a,security_id=s,total_quantity=n,sellable_quantity=n-freeze-lock,frozen_quantity=freeze,locked_quantity=lock,remaining_cost=cost,valuation_status=status,valuation_reason='PRICE_BASIS_UNKNOWN' if not p else 'HALTED_STALE' if lag else None,valuation_price=p,price_date=d[i-lag] if p else None,price_lag_sessions=lag if p else None,price_source='BAOSTOCK' if p else None,adjustment_flag='3' if p else None,price_basis='UNADJUSTED' if p else 'UNKNOWN',market_value=n*p if p else None,unrealized_pnl=n*p-cost if p else None,market_sync_log_id=logs[s,i-lag])
def snapshot(a,i,cash,capital,cost,real,mv,count,status='COMPLETE',f=0,prior=None,ext=0,w=None,r=None,chain=None,rev=None,current=1):
    ok=status in ('COMPLETE','ESTIMATED')
    return ins('account_asset_snapshot',account_id=a,snapshot_run_id=runs[i],valuation_date=d[i],revision=2 if rev else 1,supersedes_snapshot_id=rev,revision_reason='recheck' if rev else None,is_current=current,valuation_status=status,available_balance=cash-f,frozen_balance=f,cash_assets=cash,total_market_value=mv if ok else None,known_market_value=mv,total_assets=cash+mv if ok else None,remaining_cost=cost,realized_pnl=real,unrealized_pnl=mv-cost if ok else None,total_pnl=real+mv-cost if ok else None,net_capital=capital,external_cash_flow=ext,weighted_cash_flow=w,daily_return=r,cumulative_return=chain,basis_snapshot_id=prior,return_start_date=d[i-1] if prior else None,position_count=count,unpriced_position_count=int(not ok),valuation_cutoff_at=at(i,15),calculated_at=at(i,19),calculation_version='p21')
def adetail(s,i):
    detail(s,A,X,200,D('1808.3333'),i,i+1,100 if i>=11 else 0)
    detail(s,A,Y,100,2005,i,D('20.05'))
def baseA(i=9,**kw):
    return snapshot(A,i,996470,1000000,D('3813.3333'),D('283.3333'),4005,2,**kw)
h=baseA(current=0)
adetail(h,9)
a0=baseA(rev=h)
adetail(a0,9)
r1=D(200)/1000775
r2=D(200)/1001865
a1=snapshot(A,10,997670,1001200,D('3813.3333'),D('283.3333'),4205,2,prior=a0,ext=1200,w=300,r=r1,chain=r1)
adetail(a1,10)
a2=snapshot(A,11,997430,1000960,D('3813.3333'),D('283.3333'),4405,2,prior=a1,ext=-240,w=-10,r=r2,chain=(1+r1)*(1+r2)-1)
adetail(a2,11)
b0=snapshot(B,9,999490,1001500,2010,0,2000,2,f=705)
b1=snapshot(B,10,999490,1001500,2010,0,2100,2,'ESTIMATED',705,b0,0,0,D(100)/1001490,D(100)/1001490)
b2=snapshot(B,11,998785,1001500,2715,0,2200,3,'PARTIAL',2005)
for i,b in enumerate([b0,b1,b2],9):
    detail(b,B,X,100,1005,i,i+1)
    detail(b,B,Z,100,1005,i,10,lag=i-9)
detail(b2,B,W,100,705,11,None,lock=100)
cc=snapshot(C,9,0,-190,0,190,0,0)

print('snapshots',q('select id,account_id,valuation_date,total_assets,daily_return,cumulative_return from account_asset_snapshot'))
fixed=raw
def audit():
    hits=[r for s in fixed if not s.startswith('SET') for r in q(s)]
    prev={}
    for k,a,t,real,cost,net in q("select id,account_id,valuation_cutoff_at,realized_pnl,remaining_cost,net_capital from account_asset_snapshot"):
        lots={}
        pnl=D(0)
        for secid,side,n,m,fee in q("select security_id,side,quantity,amount,commission from trade_execution where account_id=%s and coalesce(accounting_event_at,confirmed_at)<=%s order by id",(a,t)):
            qty,left=lots.get(secid,(0,D(0)))
            if side=='BUY':lots[secid]=(qty+n,left+m+fee)
            else:
                allocated=left if n==qty else round(left*n/qty,4)
                pnl+=m-fee-allocated
                lots[secid]=(qty-n,left-allocated)
        if pnl!=real or cost!=sum(z for n,z in lots.values()):hits.append(('R12_REPLAY',k,pnl))
        if q("select sum(amount) from fund_flow where account_id=%s and flow_type in ('INIT','DEPOSIT','WITHDRAW') and accounting_event_at<=%s",(a,t))!=[(net,)]:hits.append(('R14_NET',k))
        for secid,mv,u in q(f"select security_id,market_value,unrealized_pnl from position_valuation_snapshot where snapshot_id={k}"):
            if secid not in lots or u!=(mv-lots[secid][1] if mv is not None else None):hits.append(('R13_REPLAY',k,secid))
    for a,k,t,v,b,ext,w,r,cr in q('select account_id,id,valuation_cutoff_at,total_assets,basis_snapshot_id,external_cash_flow,weighted_cash_flow,daily_return,cumulative_return from account_asset_snapshot where is_current=1 order by account_id,valuation_date'):
        if a in prev and v is not None and prev[a][2]:
            j,start,capital,chain=prev[a]
            fs=q("select amount,timestampdiff(microsecond,accounting_event_at,%s) from fund_flow where account_id=%s and flow_type in ('INIT','DEPOSIT','WITHDRAW') and accounting_event_at>%s and accounting_event_at<=%s",(t,a,start,t))
            net=sum((x for x,y in fs),D(0))
            weight=sum((x*y for x,y in fs),D(0))/((t-start)//dt.timedelta(microseconds=1))
            rate=(v-capital-net)/(capital+weight) if capital+weight>0 else None
            chain=(1+chain)*(1+rate)-1 if rate is not None else D(0)
            if (b,ext,w,r,cr)!=(j,net,round(weight,14),round(rate,12) if rate is not None else None,round(chain,12) if rate is not None else None):hits.append(('R17_DECIMAL',k,net,weight,rate,chain))
        else:
            chain=D(0)
            if any(x is not None for x in (b,r,cr)):hits.append(('R17_BASE',k))
        prev[a]=(k,t,v,chain)
        bal=q("select balance_after,frozen_after from fund_flow where account_id=%s and accounting_event_at<=%s order by id desc limit 1",(a,t))
        if bal!=q(f'select available_balance,frozen_balance from account_asset_snapshot where id={k}'):hits.append(('R10_BOUNDARY',k))
    return hits
for s in fixed:
    if s.startswith('SET'):q(s)

print('fixed',audit())
assert not audit()
S='account_asset_snapshot'
P='position_valuation_snapshot'
R='portfolio_snapshot_run'
def update(t,k,changes):return f'update {t} set {changes} where id={k}'
def clone(t,k,changes={},db=c):
    fields=[r[0] for r in query(db,'show columns from '+t) if r[0] not in ('id','current_slot')]
    return 'insert into '+t+' ('+','.join(fields)+') select '+','.join(str(changes.get(f,f)) for f in fields)+f' from {t} where id={k}'
pid=q(f'select min(id) from {P} where snapshot_id={a0}')[0][0]
for sql in [clone(S,h),clone(P,pid),clone(S,h,dict(account_id=-1)),update(P,pid,'security_id=-1'),update(P,pid,'snapshot_id=-1'),update(P,pid,f'account_id={B}'),f'update fund_flow set execution_id=-1 where execution_id={first}',f'update fund_flow set order_id={ay[-1]} where execution_id={first}',update('trade_execution',first,'allocated_sell_cost=1'),update('trade_execution',sell1,'allocated_sell_cost=-1'),clone(R,runs[9]),update(R,runs[9],'finished_at=null')]+[update(P,pid,x) for x in ['total_quantity=-1','locked_quantity=1','remaining_cost=-1','valuation_price=0','valuation_price=null']]+[update(S,a0,x) for x in ["valuation_status='NOPE'",'total_assets=null',"valuation_status='PARTIAL'",'revision=0','net_capital=1']]:
    reject(sql)
for field in ('total_pnl','realized_pnl','total_assets','unrealized_pnl','total_market_value'):
    reject(update(S,a0,field+'=null'),(3819,))
parts=['sellable_quantity','frozen_quantity','locked_quantity']
for mask in range(1,7):
    reject(update(P,pid,','.join(f+'=null' for j,f in enumerate(parts) if mask & (1<<j))),(3819,))
reject(update(P,pid,'sellable_quantity=201,frozen_quantity=-1'),(3819,))
q('savepoint valid')
q(update(P,pid,','.join(f+'=null' for f in parts)))
assert not audit()
print('NULL split accepted')
q(update(S,cc,'realized_pnl=-1,total_pnl=-1,net_capital=1'))
q(update(S,b2,"valuation_status='UNAVAILABLE',unpriced_position_count=3,known_market_value=0"))
print('shape only',q(f'select id,valuation_status,realized_pnl from {S} where id in ({cc},{b2})'))
q('rollback to savepoint valid')
for code,sql in [
(10,f'update fund_account set available_balance=1 where account_id={A}'),
(10,f'update fund_flow set settlement_amount=settlement_amount-1,frozen_after=frozen_after+1 where execution_id={first}'),
(10,f"update fund_flow set balance_before=balance_before+1,balance_after=balance_after+1 where account_id={B} and flow_type='DEPOSIT'"),
(11,update(S,a0,'known_market_value=0')),
(11,update(P,pid,"price_date='2026-12-16'")),
(11,f"update security_daily_bar set adjustment_flag=null where security_id={X} and trade_date='{d[9]}'"),
(12,update('trade_execution',sell1,'allocated_sell_cost=null')),
(12,update('trade_execution',sell2,'allocated_sell_cost=904')),
(13,update(P,pid,'remaining_cost=remaining_cost+1,unrealized_pnl=unrealized_pnl-1')),
(14,update(S,a0,'net_capital=net_capital+1,realized_pnl=realized_pnl-1,total_pnl=total_pnl-1')),
(15,update(S,a0,'revision=4')),
(15,update(S,a2,'is_current=0')),
(15,[f'delete from {P} where snapshot_id={a0} and security_id={Y}',update(S,a0,'known_market_value=2000,position_count=1,total_market_value=2000,total_assets=cash_assets+2000,remaining_cost=1808.3333,unrealized_pnl=191.6667,total_pnl=475,net_capital=997995')]),
(16,update(S,cc,"valuation_cutoff_at='2026-12-14 14:00:00'")),
(16,update('trade_account',C,"close_time='2026-12-14 13:00:00'")),
(17,update(S,a1,'daily_return=0')),
(17,update(S,a2,'cumulative_return=null'))]:
    q('savepoint fault')
    for stmt in sql if isinstance(sql,list) else [sql]:q(stmt)
    hits=[r for r in audit() if r[0].startswith('R'+str(code))]
    print('fault',code,sql,hits)
    assert hits
    q('rollback to savepoint fault')
    assert not audit()
    print('restored',code,0)
# Additional time-boundary, history and state-transition probes.
q('savepoint history')
q(update(S,a2,'basis_snapshot_id=null,daily_return=null,cumulative_return=null'))
q(f'delete from {P} where snapshot_id={a1}')
q(f'delete from {S} where id={a1}')
print('gap',audit())
assert any(hit[0]=='R15_MISSING_TRADING_DATE' for hit in audit())
q('rollback to history')
reject(f'delete from {S} where id={h}',(1451,))
reject(update(S,h,'is_current=1'),(1062,))
q('savepoint special')
# Prior snapshot is replaced by a new first-date valuation. Rates must be recomputed downstream.
q(update(S,a0,'known_market_value=4105,total_market_value=4105,total_assets=1000575,unrealized_pnl=291.6667,total_pnl=575'))
q(update(P,pid,'valuation_price=10.5,market_value=2100,unrealized_pnl=291.6667'))
q(f"update security_daily_bar set high_price=10.5,close_price=10.5 where security_id={X} and trade_date='{d[9]}'")
print('revision drift',audit())
assert len([r for r in audit() if r[0]=='R17_DECIMAL'])==2
q(update(S,a1,'daily_return=100/1000875,cumulative_return=100/1000875'))
q(update(S,a2,'cumulative_return=(1+100/1000875)*(1+200/1001865)-1'))
q(update(S,b0,'known_market_value=2050,total_market_value=2050,total_assets=1001540,unrealized_pnl=40,total_pnl=40'))
q(f'update {P} set valuation_price=10.5,market_value=1050,unrealized_pnl=45 where snapshot_id={b0} and security_id={X}')
q(update(S,b1,'daily_return=50/1001540,cumulative_return=50/1001540'))
print('repaired',audit())
assert not audit()
q('rollback to special')
q('savepoint cash')
cash_id=account('cash')
flow(cash_id,'WITHDRAW',-1000000,at(9,14))
flow(cash_id,'DEPOSIT',100,at(10,15))
snapshot(cash_id,9,0,0,0,0,0,0)
cashbase=snapshot(cash_id,10,100,100,0,0,0,0,ext=100)
snapshot(cash_id,11,100,100,0,0,0,0,prior=cashbase,w=0,r=0,chain=0)
print('restart',audit())
assert not audit()
q('rollback to cash')
q('savepoint absent')
q(f"update {P} set valuation_status='UNAVAILABLE',valuation_reason='BAR_MISSING',valuation_price=null,price_date=null,price_lag_sessions=null,price_source=null,adjustment_flag=null,price_basis='UNKNOWN',market_value=null,unrealized_pnl=null,market_sync_log_id=null where snapshot_id={b2} and security_id<>{W}")
q(update(S,b2,"valuation_status='UNAVAILABLE',known_market_value=0,unpriced_position_count=3"))
q(f"delete from security_daily_bar where trade_date='{d[11]}' and security_id in ({X},{Z})")
assert not [r for r in audit() if b2 in r]
print('unavailable B',q(f'select valuation_status,total_assets,unrealized_pnl,daily_return from {S} where id={b2}'))
q('rollback to absent')
assert not audit()
print('counts',{t:q('select count(*) from '+t)[0][0] for t, in q('show tables')})
def legacy():
    import hashlib
    backup=Path(os.environ['P21_BACKUP']).read_bytes()
    assert hashlib.sha256(backup).hexdigest()=='0514bc5ebdb91b584e897438452a26e99855ef40ef68ec42b3ef4181b362b0b1'
    ddl=re.search(r'CREATE TABLE `trade_execution` .*?ENGINE=InnoDB',backup.decode('utf8'),re.S)[0]
    ddl=re.sub('.*FOREIGN KEY.*\n','',ddl).replace('CREATE TABLE `trade_execution`','CREATE TEMPORARY TABLE hist_exec')
    db=connect()
    def run(s,args=None):return query(db,s.replace('chk_', 'p21_chk_').replace('trade_execution','hist_exec').replace('portfolio_legacy_sell_cost_watermark','hist_water'),args)
    run(ddl)
    cols=','.join(x[0] for x in run('show columns from hist_exec'))
    print('old columns',cols)
    data=q(f'select {cols} from trade_execution order by id')
    template='insert into hist_exec values ('+','.join(['%s']*len(data[0]))+')'
    for row in data:run(template,row)
    main=statements('v0.10.0-portfolio')
    run(main[0])
    run(main[2].replace('CREATE TABLE','CREATE TEMPORARY TABLE'))
    run(main[3])
    assert run('select legacy_max_execution_id from hist_water')==[(cs,)]
    print('legacy',run('select id,allocated_sell_cost from hist_exec where side="SELL"'))
    check=next(x for x in fixed if 'R12_SELL_ALLOCATION' in x)
    def replay():
        names=[x[0] for x in run('show columns from hist_exec')]
        rows=run('select * from hist_exec')
        body=' UNION ALL '.join('SELECT '+','.join(db.escape(v)+' AS '+k for k,v in zip(names,row)) for row in rows)
        return run(check.replace('trade_execution e','('+body+') e'))
    assert not replay()
    # Project additional execution-only rows for post-watermark replay.
    for j,(side,n,px) in enumerate([('BUY',200,10),('SELL',100,11),('SELL',100,12)]):
        i=cs+10+j*2
        row=dict(zip(cols.split(','),data[-1]))
        row.update(id=i,order_id=i+100000,side=side,quantity=n,price=px,amount=px*n)
        run(template.replace('hist_exec values',f'hist_exec ({cols}) values'),tuple(row.values()))
        if j:
            print('new missing',replay())
            assert replay()[0][1]==i
            run(f'update hist_exec set allocated_sell_cost=1002.5 where id={i}')
            assert not replay()
    try:run(main[3])
    except pymysql.Error as ex:assert ex.args[0]==1062
    else:raise AssertionError()
    print('unchanged watermark',run('select * from hist_water'))
    assert run('select legacy_max_execution_id from hist_water')==[(cs,)]
    db.close()
legacy()
if sys.argv[1]=='plans':
    # Execute the mapper SQL on these nonempty, uncommitted rows. Only fixture constants are substituted.
    source=Path('src/main/java/com/tradesim/portfolio/PortfolioMapper.java').read_text(encoding='utf8')
    for statement in re.findall('@Select\\("""(.*?)"""',source,re.S):
        text=re.sub('<if .*?</if>','',statement,flags=re.S)
        text=re.sub('<foreach .*?</foreach>',','.join(str(i) for i, in q(f'select id from trade_position where account_id={A}')),text)
        text=text.replace('<script>','').replace('</script>','')
        for field,value in dict(account=A,id=A,after=0,today=d[11],first=d[0],last=d[11]).items():
            text=text.replace('#{'+field+'}',c.escape(value))
        if 'FIELD(' in text or 'confirmed_at DESC' in text:text+=' LIMIT 20'
        result=q(text)
        assert result
        print('EXPLAIN',text.strip().splitlines()[0],len(result))
        for row in q('explain format=traditional '+text):print('plan',row[2],row[4],row[6],row[9],row[-1])
    # Counterexample: sorting the late buy by market date changes the allocation.
    check=next(x for x in fixed if 'R12_SELL_ALLOCATION' in x)
    bad=q(check.replace('ORDER BY id','ORDER BY market_trade_date,id'))
    print('wrong order',bad)
    assert bad and not q(check) and not audit()
    c.rollback()
    c.close()
    sys.exit()
observer=connect()
peer=connect()
def read(sql):return query(observer,sql)
def state(db):
    return [query(db,'select '+cols+' from '+t+' order by id') for t,cols in [(S,'id,revision,is_current'),(P,'id,snapshot_id'),(R,'id,status')]]
def report(db):
    return query(db,'select connection_id(),@@transaction_isolation,@@autocommit,now(6)')[0]
def values(t,k,changes={}):
    fields=[r[0] for r in q('show columns from '+t) if r[0] not in ('id','current_slot')]
    data=dict(zip(fields,q('select '+','.join(fields)+f' from {t} where id={k}')[0]))
    data.update(changes)
    return 'insert into '+t+' ('+','.join(fields)+') values ('+','.join(c.escape(x) for x in data.values())+')'
detail_ids=[k for k, in q(f'select id from {P} where snapshot_id={a2}')]
def revision(parent,j):
    return values(S,a2,dict(is_current=0,revision=j,supersedes_snapshot_id=parent,revision_reason='retry'))
def children(sid):
    return [values(P,k,dict(snapshot_id=sid)) for k in detail_ids]
def publish(parent,k):
    for sid,v in [(parent,0),(k,1)]:
        q(update(S,sid,f'is_current={v}')+f' and is_current={1-v}')
        assert q('select row_count()')==[(1,)]
def atomic():
    parent=a2
    print('reader',report(observer),'writer',report(c))
    for stage in range(5):
        before=state(observer)
        sql=revision(parent,stage+2)
        c.begin()
        try:
            k=q(sql)
            for s in children(k)[:[0,1,2,1,2][stage]]:q(s)
            if stage==4:publish(parent,k)
            after=state(c)
            assert after!=before and state(observer)==before
            print('injected',stage,k,after)
            raise ArithmeticError('fault')
        except ArithmeticError:c.rollback()
        assert state(observer)==before
        c.begin()
        parent2=q(sql)
        for s in children(parent2):q(s)
        publish(parent,parent2)
        c.commit()
        parent=parent2
        assert read(f'select id from {S} where is_current=1 and account_id={A} and valuation_date="{d[11]}"')==[(parent,)]
        print('restored and retried',stage,parent,state(observer))
    return parent
extra_runs=[]
def server_wait():
    rows=read(f"select id,command,state,time,left(info,70) from information_schema.processlist where id={peer.thread_id()} and command='Query'")
    locks=read("show global status like 'Innodb_row_lock_current_waits'")
    return rows+locks if rows and int(locks[0][1])>0 else []
def race(kind,commit,sql,details=False):
    c.begin()
    peer.begin()
    print('race start',kind,commit,report(c),report(peer))
    k=q(sql)
    if details:
        for s in children(k):q(s)
    contender=children(k)[0] if kind=='detail' else sql
    result=[]
    def compete():
        try:
            v=query(peer,contender)
            if details:
                for s in child_sql:query(peer,s.replace('P21KEY',str(v)))
            peer.commit()
            result.append((0,'00000',v))
        except pymysql.Error as ex:
            peer.rollback()
            result.append((ex.args[0],ex.sqlstate,str(ex)))
    child_sql=[values(P,j,dict(snapshot_id='P21KEY')) for j in detail_ids]
    t=threading.Thread(target=compete)
    t.start()
    end=time.monotonic()+6
    print('monitor',read('select @@performance_schema'),read('show global status like "Innodb_row_lock_current_waits"'))
    while time.monotonic()<end:
        wait=read(f"""select a.processlist_id,b.processlist_id,w.requesting_engine_lock_id from performance_schema.data_lock_waits w
        join performance_schema.threads a on w.requesting_thread_id=a.thread_id
        join performance_schema.threads b on w.blocking_thread_id=b.thread_id

        where a.processlist_id={peer.thread_id()} and b.processlist_id={c.thread_id()}""")

        if not wait and time.monotonic()>end-3:wait=server_wait()
        if wait or result:break
    if commit:c.commit()
    else:c.rollback()
    t.join()
    print('race end',wait,result,report(c),report(peer))
    if kind=='run':extra_runs.append(k if commit else result[0][2])
    assert wait and result[0][0]==(1062 if commit else 0)
    winner=k if commit else result[0][2]
    table=R if kind=='run' else S
    print('winner',winner,read(f'select count(*) from {table} where id={winner}'))
    if details:
        # Identical input is reused after verification, without allocating another revision.
        prior_id=q(f'select id from {S} where account_id={A} and valuation_date="{d[11]}" and revision=7')[0][0]
        assert prior_id==winner and revision(q(f'select supersedes_snapshot_id from {S} where id={winner}')[0][0],7)==sql
        assert read(f'select count(*) from {S} where account_id={A} and valuation_date="{d[11]}" and revision=7')==[(1,)]
        assert read(f'select count(*) from {P} where snapshot_id={winner}')==[(2,)]
    return winner
def concurrent(parent):
    for kind,commit in [("snapshot",True),("snapshot",False),("detail",True)]:
        k=race(kind,commit,revision(parent,7),True)
        assert read(f'select count(*) from {P} where snapshot_id={k}')==[(2,)]
        # Keep the database in its original publication state between probes.
        c.begin()
        q(f'delete from {P} where snapshot_id={k}')
        q(f'delete from {S} where id={k}')
        c.commit()
    for i,commit in [(12,True),(13,False)]:
        k=race('run',commit,f"insert into {R}(valuation_date) values ('{d[i]}')")
        assert read(f"select id from {R} where valuation_date='{d[i]}'")==[(k,)]
    for k in (b2,a1):
        c.begin()
        peer.begin()
        print('independent',report(c),report(peer),q(revision(parent,7)),query(peer,values(S,k,dict(is_current=0,revision=2,supersedes_snapshot_id=k,revision_reason='race'))))
        c.rollback()
        peer.rollback()
    c.begin()
    peer.begin()
    q(f'select id from trade_account where id={A} for update')
    out=[]
    def locked():
        query(peer,f'select id from trade_account where id={A} for update')
        out.append(query(peer,'select now(6)')[0][0])
        peer.rollback()
    th=threading.Thread(target=locked)
    th.start()
    limit=time.monotonic()+5
    while time.monotonic()<limit:
        waits=read(f'select 1 from performance_schema.data_lock_waits w join performance_schema.threads t on t.thread_id=w.requesting_thread_id where t.processlist_id={peer.thread_id()}')
        if not waits:waits=read(f"select trx_state from information_schema.innodb_trx where trx_mysql_thread_id={peer.thread_id()} and trx_state='LOCK WAIT'")
        if not waits:waits=server_wait()
        if waits:break
    stamp=q('select now(6)')[0][0]
    c.commit()
    th.join()
    assert waits and out[0]>=stamp
    print('post-lock clock',stamp,out)
def cleanup():
    c.rollback()
    peer.close()
    observer.close()
    c.begin()
    for t in [P,S,R,'fund_flow','position_t1_release','trade_execution','trade_order','trade_position','fund_account','trade_account','sys_user','security_daily_bar','security','market_sync_log','market_trade_calendar']:
        if t==S:
            for k, in q(f'select id from {S} where account_id in ({A},{B},{C}) order by id desc'):q(f'delete from {S} where id={k}')
        elif t==R:
            for k in list(runs.values())+extra_runs:q(f'delete from {R} where id={k}')
        else:
            field,keys=targets[t]
            for k in keys:q(f'delete from {t} where {field}=%s',(k,))
    c.commit()
targets={t:(field,[x for x, in q(f'select distinct {field} from {t}')]) for t,field in [('sys_user','id'),('trade_account','id'),('security','id'),('security_daily_bar','security_id'),('market_sync_log','id'),('market_trade_calendar','calendar_date')]+[(t,'account_id') for t in [P,'fund_flow','position_t1_release','trade_execution','trade_order','trade_position','fund_account']]}
print('fixture',targets,state(c),flush=True)
c.commit()
try:
    q('start transaction with consistent snapshot, read only')
    q('set session div_precision_increment=18')
    print('formal view',[(i,len(q(x))) for i,x in enumerate(raw) if not x.startswith('SET')])
    print('consistent',report(c),[q(s) for s in old],audit())
    assert not any(q(s) for s in old) and not audit()
    c.commit()
    parent=atomic()
    concurrent(parent)
    assert not audit()
    print('final',state(observer))
finally:cleanup()
