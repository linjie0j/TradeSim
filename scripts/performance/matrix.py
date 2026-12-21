from bench import *
from suite import memory
import statistics
def matrix():
 for number in [1,10,50,100,500]:
  i=[1,10,50,100,500].index(number)+1200
  ck=login(i)
  for api in ['P002','P005']:
   for r in range(3):
    start=time.perf_counter()
    x,_=call(routes[api],None,ck)
    if api=='P002':assert x['page']['total']==number
    print('WIDTH',number,api,r,round(1000*(time.perf_counter()-start),2),x.get('valuationStatus'),flush=True)
 ck=login(400)
 for days in [7,30,90,365,366]:
  for r in range(3):
   start=time.perf_counter()
   x,_=call(routes['D'+str(days)],None,ck)
   print('DAYS',days,r,round(1000*(time.perf_counter()-start),2),len(x['points']),flush=True)
 for n,uid in [(1000,1205),(10000,1206),(100000,1207)]:
  ck=login(uid)
  for label,path in [('first','page=1'),('mid','page='+str(n//80)),('deep','page='+str(n//40)),('stock','securityId=500000'),('date','startDate=2026-12-15&endDate=2026-12-15')]:
   start=time.perf_counter()
   response,_=call(routes['P004']+'?pageSize=20&'+path,None,ck)
   assert response['total']==n//2 and len(response['items'])==20
   print('SELL',n,label,round(1000*(time.perf_counter()-start),2),response['items'][0]['allocationSource'],flush=True)
def core():
 for uid,nfill in [(1205,1000),(1206,10000),(1207,100000)]:
  for n in [1,10,50]:
   name=f'H{nfill}x{n}'
   if (root/(name+'.json')).exists():continue
   if memory()<1000:
    print('low memory',memory());return
   run(name,n,['P001','P004'],20,60,uid)
   time.sleep(3)
   with open(root/(name+'.jtl')) as f:
    elapsed=sorted(int(x['elapsed']) for x in csv.DictReader(f) if x['label']!='login')
   if elapsed[int(len(elapsed)*.95)]>15000:
    print('stop ramp',name,flush=True);break
if __name__=='__main__':
 if sys.argv[1]=='matrix':matrix()
 if sys.argv[1]=='core':core()
 if sys.argv[1]=='pool':
  run('pool'+sys.argv[2],10,['P001','P002','P003','P004','P005'],20,60,420)
