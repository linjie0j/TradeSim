"""Summarize measured requests only and retain all failures separately."""
from lab import root
import statistics as stats,math,csv,json,itertools
from collections import Counter,defaultdict
def percentile(values,q):
 return sorted(values)[max(0,math.ceil(len(values)*q/100)-1)]
def summary(name):
 meta=json.loads((root/(name+'.json')).read_text())
 with open(root/(name+'.jtl'),encoding='utf8') as f:
  data=list(csv.DictReader(f))
 begin=min(int(x['timeStamp']) for x in data)
 start=begin+(meta['warm']+meta['ramp'])*1000
 end=min(start+meta['seconds']*1000,max(int(x['timeStamp'])+int(x['elapsed']) for x in data))
 seconds=(end-start)/1000
 groups=defaultdict(list)
 for r in data:
  t=int(r['timeStamp'])
  if t<start or t>=end or r['label']=='login':continue
  groups[r['label']].append(r)
  groups['ALL'].append(r)
  if name=='soak':groups['minute%02d'%((t-start)//60000+1)].append(r)
 for key,rows in groups.items():
  ms=[int(x['elapsed']) for x in rows]
  count=len(ms);fail=[x for x in rows if x['success']!='true']
  http=sum(not x['responseCode'].startswith('2') for x in fail)
  timeout=sum('Timeout' in x['responseMessage'] for x in fail)
  d=seconds if not key.startswith('minute') else min(60,seconds-60*(int(key[-2:])-1))
  yield [name,key,meta['n'],start,end,round(d,3),count,count-len(fail),http,len(fail)-http,timeout,round(stats.mean(ms),2),min(ms),max(ms),*[percentile(ms,x) for x in (50,90,95,99)],round(count/d,3),round((count-len(fail))/d,3),round(100*len(fail)/count,4)]
def main():
 rows=[]
 for path in sorted(root.glob('*.jtl')):
  if (root/(path.stem+'.json')).is_file():rows.extend(summary(path.stem))
 with open(root/'results.csv','w',encoding='utf8',newline='') as f:
  writer=csv.writer(f)
  writer.writerow('name api n start end duration requests ok non2xx business timeout mean min max p50 p90 p95 p99 qps effective errorPct'.split())
  writer.writerows(rows)
 for r in rows:
  if r[1]=='ALL':print(r[0],r[6],r[11],r[16:21])
if __name__=='__main__':main()