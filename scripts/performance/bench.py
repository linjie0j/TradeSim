from probe import *
import csv
import datetime as dt
home=root/'apache-jmeter-5.6.3'
routes=dict(me='users/me',account='accounts/me',balance='funds/me',flows='funds/me/flows?page=1&pageSize=10',stocks='securities?pageNum=1&pageSize=10',detail=f'securities/{sec}',bars=f'securities/{sec}/daily-bars?startDate=2026-12-09&endDate=2026-12-18',watch='watchlist/me/items',orders='orders',order='orders/@',positions='positions',trades='trades',P001='portfolio/summary',P002='portfolio/positions',P003='portfolio/history?startDate=2026-09-20&endDate=2026-12-18',P004='portfolio/realized-pnl',P005='portfolio/allocation',deposit='funds/me/deposits',withdraw='funds/me/withdrawals',quote='orders/preview',ask='orders/sell/preview',buy='orders',sell='orders/sell',cancel='orders/#/cancel')
for days in [7,30,90,365,366]:
 routes['D'+str(days)]='portfolio/history?startDate='+str(dt.date(2026,12,18)-dt.timedelta(days=days-1))+'&endDate=2026-12-18'
mix='me P001 stocks detail bars quote buy balance orders cancel P005 P003 positions trades P002 flows detail bars stocks P004'.split()
allpaths=list(routes)[:21]+['buy','cancel','sell','cancel']
def counts():
 return q("select (select count(*) from fund_flow where flow_type in ('DEPOSIT','WITHDRAW')),(select count(*) from trade_order),(select count(*) from trade_order where status='CANCELED')")[0]
def run(name,n,cycle,warm=20,seconds=60,user=20,think=0):
 verify(cur,11973,db)
 assert 1<=n<=200 and not (root/(name+'.jtl')).exists()
 assert all(x in routes for x in cycle)
 ramp=max(1,n//8)
 os.environ.update(BENCH_PASSWORD=pw(),CYCLE=','.join(cycle),ROUTES=json.dumps(routes),ACCOUNT=str(a),ORDER=str(d['trade_order'][0]['id']),SEC=str(sec))
 cmd=['java','-Xms64m','-Xmx384m','-XX:ActiveProcessorCount=4','-Dfile.encoding=UTF-8','-jar',str(home/'bin/ApacheJMeter.jar'),'-n','-t','scripts/performance/local.jmx','-l',str(root/(name+'.jtl')),'-j',str(root/(name+'.log')),f'-Jn={n}',f'-Jramp={ramp}',f'-Jduration={ramp+warm+seconds}',f'-Juser={user}',f'-Jthink={think}']
 before=counts()
 with open(root/(name+'.out'),'w') as f:
  proc=subprocess.Popen(cmd,stdout=f,stderr=f)
  print(name,proc.pid,n,warm,seconds,time.time(),flush=True)
  assert proc.wait()==0
 del os.environ['BENCH_PASSWORD']
 after=counts()
 with open(root/(name+'.jtl'),encoding='utf8') as f:
  rows=csv.DictReader(f)
  errs={};ok={};total=0
  for r in rows:
   total+=1
   if r['success']=='true':ok[r['label']]=ok.get(r['label'],0)+1
   else:
    key=str((r['label'],r['responseCode'],r['responseMessage'][:40]))
    errs[key]=errs.get(key,0)+1
 delta=[x-y for x,y in zip(after,before)]
 match=delta==[ok.get('deposit',0)+ok.get('withdraw',0),ok.get('buy',0)+ok.get('sell',0),ok.get('cancel',0)]
 meta=dict(pid=proc.pid,n=n,ramp=ramp,warm=warm,seconds=seconds,user=user,think=think,cycle=cycle,ok=ok,errors=errs,delta=delta,match=match)
 (root/(name+'.json')).write_text(json.dumps(meta))
 print(total,errs,delta,match,flush=True)
 assert match and ok.get('login')==n and total>n and sum(errs.values())/total<0.03
if __name__=='__main__':run(sys.argv[1],1,allpaths,4,6)
