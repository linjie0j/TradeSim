from seed import *
import base64,http.client
PERF_PORT=int(os.environ.get('P6_PERF_PORT','11973'))
admin=connect(PERF_PORT,None)
def create(name):
 assert name in ['ts6_old','ts6_restore','ts6_rollback']
 with admin.cursor() as x:
  verify(x,PERF_PORT,None)
  x.execute('create database '+name+' character set utf8mb4')
def use(name):
 global con,sql
 con=connect(PERF_PORT,name)
 def sql(s,args=None):
  with con.cursor() as x:
   verify(x,PERF_PORT,name)
   x.execute(s,args)
   return x.fetchall()
def statements(src):
 return [s.strip() for s in re.sub('--[^\n]*','',Path('sql/'+src+'.sql').read_text('utf8')).split(';') if s.strip()]
def recon(full=False):
 sets=['v0.9.0-position','v0.9.0-trade']+(['v0.10.0-portfolio','v0.10.0-snapshot'] if full else [])
 for name in sets:
  for i,s in enumerate(statements(name+'-reconcile')):
   r=sql(s)
   assert not r,(name,i,str(r[:1])[:90])
 print('reconciled',sets)
tables='sys_user security market_sync_log market_trade_calendar security_daily_bar trade_account fund_account trade_order trade_execution trade_position position_t1_release fund_flow user_watchlist_item auth_jwt_revocation'.split()
def snapshot():
 return {t:[sql('show create table '+t)[0][1],[r[0] for r in sql('show columns from '+t)],sql('select * from '+t+' order by 1,2')] for t in tables}
def digest(x):
 return hashlib.sha256(json.dumps(x,default=str).encode()).hexdigest()
def init():
 create('ts6_old')
 schema(PERF_PORT,'ts6_old')
 use('ts6_old')
 d['auth_jwt_revocation']=[dict(jti=str(uuid.uuid4()),expires_at=1800000000,revoked_at=1790000000)]
 d['user_watchlist_item']=[dict(id=1,user_id=u,security_id=sec,create_time='2026-12-09 09:00:00')]
 pending=next(r for r in d['trade_order'] if r['side']=='SELL' and r['status']=='PENDING')
 for i,(status,at) in enumerate([('EXPIRED','2026-12-18 15:00:00'),('CANCELED','2026-12-17 10:01:00')]):
  d['trade_order'].append(dict(pending,id=900001+i,request_id=str(uuid.uuid4()),status=status,trade_date='2026-12-17',target_trade_date='2026-12-18',expire_time='2026-12-18 15:00:00',create_time='2026-12-17 10:00:00',close_time=at,update_time=at))
 con.begin()
 for t in tables:
  cols=[r[0] for r in sql('show columns from '+t)]
  for r in d[t]:
   sql('insert into '+t+' values('+','.join(['%s']*len(cols))+')',tuple(r[k] for k in cols))
 con.commit()
 recon()
 b=snapshot()
 path=root/'old.json'
 path.write_text(json.dumps(b,default=str),'utf8')
 print(path.stat().st_size,digest(b),[(k,len(v[2])) for k,v in b.items()])
def restore(name):
 create(name)
 use(name)
 b=json.loads((root/'old.json').read_text('utf8'))
 for t,(ddl,cols,rows) in b.items():
  sql(ddl)
  for vals in rows:sql('insert into '+t+' values('+','.join(['%s']*len(cols))+')',vals)
 restored=snapshot()
 for t in tables:
  if digest(restored[t])!=digest(b[t]):raise RuntimeError(t)
 assert len(sql('show tables'))==14
 recon()
 print('restore',name,digest(b))
def verify_new():
 b=json.loads((root/'old.json').read_text('utf8'))
 for t,(_,cols,rows) in b.items():
  assert digest(sql('select '+','.join(cols)+' from '+t+' order by 1,2'))==digest(rows),t
 assert len(sql('show tables'))==21
 assert sql('select legacy_max_execution_id from portfolio_legacy_sell_cost_watermark')==sql('select max(id) from trade_execution')
 for t,col in [('trade_execution','allocated_sell_cost'),('security_daily_bar','adjustment_flag'),('trade_execution','accounting_event_at'),('fund_flow','accounting_event_at')]:
  assert not sql(f'select 1 from {t} where {col} is not null')
 print('original values exact',sql('select legacy_max_execution_id from portfolio_legacy_sell_cost_watermark'))
 recon(True)
def application(name,old,fail=False):
 use(name)
 env=dict(os.environ,DB_PASSWORD=secret(PERF_PORT),TRADESIM_JWT_SECRET=base64.b64encode(secrets.token_bytes(32)).decode())
 jar=(root/'old'/'target/tradesim-0.9.0.jar' if old else Path.cwd()/'target/tradesim-0.10.0.jar')
 with open(root/(name+str(old)+str(fail)+'.log'),'w') as f:
  proc=subprocess.Popen(['java','-Xmx256m','-XX:ActiveProcessorCount=3','-jar',str(jar),f'--spring.datasource.url=jdbc:mysql://127.0.0.1:{PERF_PORT}/'+name,'--server.address=127.0.0.1','--server.port='+('invalid' if fail else '11975'),'--tradesim.orders.expiry-enabled=false','--tradesim.positions.t1-release-enabled=false'],env=env,stdout=f,stderr=f)
  try:
   if fail:
    assert proc.wait(60)!=0
    return
   for i in range(60):
    assert proc.poll()==None
    try:
     h=http.client.HTTPConnection('127.0.0.1',11975,timeout=5)
     h.request('GET','/api/v1/users/me')
     r=h.getresponse()
     body=r.read()
     assert r.status in (401,403) or json.loads(body)['code']!=0
     print('boot',name,old,proc.pid,r.status)
     if not old and name=='ts6_old':
      from probe import pw
      headers={'Content-Type':'application/json','Origin':'http://localhost:5173'}
      h.request('POST','/api/v1/auth/login',json.dumps(dict(username=d['sys_user'][0]['username'],password=pw())),headers)
      auth=h.getresponse()
      assert json.loads(auth.read())['code']==0
      headers['Cookie']=auth.getheader('Set-Cookie').split(';')[0]
      for i in range(3):
       start=time.perf_counter()
       h.request('GET','/api/v1/portfolio/realized-pnl?page=1&pageSize=10',headers=headers)
       response=h.getresponse()
       result=json.loads(response.read())
       assert response.status==200 and result['code']==0
       items=result['data']['items']
       assert len(items)==6 and all(r['allocationSource']=='LEGACY_REPLAY' and r['allocatedSellCost']=='900.2700' for r in items)
       print('legacy',len(items),round(1000*(time.perf_counter()-start),2))

     return
    except OSError:time.sleep(1)
   raise TimeoutError()
  finally:
   if proc.poll()==None:proc.terminate();proc.wait(20)
def failure(i):
 restore('ts6_rollback')
 for j,name in enumerate(['portfolio','market-price-basis','portfolio-constraints','snapshot-publication','phase62-return-reasons'],1):
  if j>i:break
  stmts=statements('v0.10.0-'+name)
  for s in (stmts[:1] if j==i and i!=2 else [] if j==i else stmts):sql(s)
 if i==5:application('ts6_rollback',False,True)
 else:
  try:sql(['alter table trade_execution add column id bigint', 'alter table fund_flow add column id bigint','alter table security_daily_bar add column trade_date date','alter table account_asset_snapshot add column id bigint','alter table portfolio_snapshot_run add column id bigint'][i])
  except pymysql.MySQLError as ex:assert ex.args[0]==1060
  else:raise AssertionError()
 print('injected',i,'tables',len(sql('show tables')))
 con.close()
 with admin.cursor() as x:
  verify(x,PERF_PORT,None)
  x.execute('drop database ts6_rollback')
 restore('ts6_rollback')
 print('recovered',i)
 con.close()
 with admin.cursor() as x:
  verify(x,PERF_PORT,None)
  x.execute('drop database ts6_rollback')
if __name__=='__main__':
 if sys.argv[1]=='init':init()
 if sys.argv[1]=='rehearse':
  restore('ts6_restore')
  application('ts6_restore',True)
  for i in range(6):failure(i)
  migrate(PERF_PORT,'ts6_old')
  use('ts6_old')
  verify_new()
  application('ts6_old',False)

 if sys.argv[1]=='legacy':application('ts6_old',False)
