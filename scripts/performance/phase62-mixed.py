"""Fixed loopback load with separate ordinary and replay workers."""
import collections, concurrent.futures, ctypes, json, os, runpy, subprocess, sys, time, uuid
from http.client import HTTPConnection
from contextlib import closing
from pathlib import Path
from lab import connect, root
from probe import pw

http=runpy.run_path(str(Path(__file__).with_name('phase62-batch-bench.py')))
request,percentile=http['request'],http['percentile']
db_port=int(os.environ['P6_PERF_PORT'])
assert root.name=='tradesim_p62' and db_port==11983
base='/api/v1/'
summary='portfolio/summary'
realized='portfolio/realized-pnl?page=1&pageSize=20'
basic=['funds/me','positions','orders']

def client():
    return HTTPConnection('127.0.0.1',11974,timeout=40)

def login(conn,user):
    result,_,cookie=request(conn,'POST',base+'auth/login',{'username':f'bench{user}','password':pw()})
    if result['kind']!='success' or not cookie:raise RuntimeError(result)
    return cookie.split(';')[0]

def state():
    raw=subprocess.check_output(['netstat.exe','-ano','-p','tcp'],text=True)
    counts=collections.Counter()
    for line in raw.splitlines():
        parts=line.split()
        if len(parts)==5 and (parts[1].endswith(':11974') or parts[2].endswith(':11974')):
            counts[parts[3]]+=1
    memory=(ctypes.c_ulonglong*8)()
    memory[0]=64
    ctypes.windll.kernel32.GlobalMemoryStatusEx(ctypes.byref(memory))
    with connect(db_port,'trade_sim_perf') as c,c.cursor() as x:
        x.execute('select (select count(*) from information_schema.innodb_trx),(select count(*) from performance_schema.data_lock_waits)')
        trx,waits=x.fetchone()
    values=(ctypes.c_ulonglong*3)()
    assert ctypes.windll.kernel32.GetSystemTimes(*(ctypes.byref(values,8*i) for i in range(3)))
    usage=(ctypes.c_ulonglong*10)()
    usage[0]=80
    ctypes.windll.kernel32.GetCurrentProcess.restype=ctypes.c_void_p
    assert ctypes.windll.psapi.GetProcessMemoryInfo(ctypes.c_void_p(ctypes.windll.kernel32.GetCurrentProcess()),ctypes.byref(usage),80)
    return dict(epoch=time.time(),clientCpuSeconds=time.process_time(),clientRssMiB=usage[3]//1048576,
                systemIdleTicks=values[0],systemKernelTicks=values[1],systemUserTicks=values[2],freeMemoryMiB=memory[2]//1048576,
                timeWait=counts['TIME_WAIT'],established=counts['ESTABLISHED'],transactions=trx,lockWaits=waits)

def artifact(name):
    suffix=os.environ.get('P62_MIX_SUFFIX','')
    assert suffix in ('','-candidate','-retry2','-retry3')
    return root/(name+suffix+'.json')

def write_probe():
    path=artifact('G11')
    if path.exists():return
    with closing(client()) as conn:
        cookie=login(conn,30)
        def call(method,route,body=None,headers=None):
            result,obj,_=request(conn,method,base+route,body,cookie,headers)
            if result['kind']!='success':raise RuntimeError((route,result))
            events.append(dict(result,route=route))
            return obj['data']
        events=[]
        original=call('GET','funds/me')
        owner=original.get('accountId')
        assert call('GET','accounts/me').get('id')==owner
        assert owner
        for action in ('deposits','withdrawals'):
            call('POST','funds/me/'+action,{'amount':'1.00'},
                 {'Idempotency-Key':str(uuid.uuid4()),'X-Expected-Account-Id':owner})
        final=call('GET','funds/me')
        for key in ('availableBalance','frozenBalance','totalBalance'):
            assert final.get(key)==original.get(key),key
    path.write_text(json.dumps(events),encoding='utf8')
    print('G11',json.dumps(events),flush=True)

def scale_probe():
    measurements=[]
    for size,user in [(100,1203),(1000,1205),(10000,1206),(50000,1208),(100000,1207)]:
        with closing(client()) as conn:
            cookie=login(conn,user)
            routes=[summary,realized] if size>100 else [summary]
            for route in routes:
                warm,_,_=request(conn,'GET',base+route,cookie=cookie)
                assert warm['kind']=='success',warm
                for sample in range(3):
                    row,_,_=request(conn,'GET',base+route,cookie=cookie)
                    measurements.append(dict(row,executions=size,route=route,sample=sample))
    artifact('scale').write_text(json.dumps(measurements),encoding='utf8')

def run(name,ordinary,heavy,routes,users=(1207,),warm=20,seconds=60,pause=.1):
    path=artifact(name)
    if path.exists():return
    jobs=[('ordinary',20+i,routes) for i in range(ordinary)]
    jobs.extend(('heavy',users[i%len(users)],[summary,realized]) for i in range(heavy))
    sessions=[]
    samples=[]
    try:
        for role,user,paths in jobs:
            conn=client()
            sessions.append((role,conn,login(conn,user),paths))
        start=time.monotonic()+.25
        begin=start+warm
        stop=begin+seconds
        def worker(i,role,conn,cookie,paths):
            time.sleep(max(0,start-time.monotonic())+(i%10)*.005)
            rows=[]
            j=0
            while (sent:=time.monotonic())<stop:
                route=paths[j%len(paths)]
                r,_,_=request(conn,'GET',base+route,cookie=cookie)
                rows.append(dict(r,role=role,route=route,startOffset=sent-begin,warmup=sent<begin))
                if r['kind']!='success':conn.close()
                j+=1
                # Ordinary cohorts have a separate fixed request cadence. Replay
                # workers can fall behind without suppressing ordinary arrivals.
                interval=.75 if role=='ordinary' and os.environ.get('P62_PACED')=='1' else 0
                time.sleep(max(pause,sent+interval-time.monotonic()))
            return rows
        with concurrent.futures.ThreadPoolExecutor(max_workers=len(jobs)) as pool:
            running=[pool.submit(worker,i,*s) for i,s in enumerate(sessions)]
            while any(not f.done() for f in running):
                samples.append(state())
                time.sleep(5)
            all_rows=[r for f in running for r in f.result()]
    finally:
        for _,c,_,_ in sessions:c.close()
    metrics={}
    formal=[r for r in all_rows if not r['warmup']]
    for role in ('ordinary','heavy'):
        rows=[r for r in formal if r['role']==role]
        if not rows:continue
        outcome=collections.Counter(r['kind'] for r in rows)
        ok=[r['elapsedMs'] for r in rows if r['kind']=='success']
        durations=[r['elapsedMs'] for r in rows]
        metrics[role]=dict(n=len(rows),share=len(rows)/len(formal),successQps=len(ok)/seconds,
                           requestRate=len(rows)/seconds,counts=outcome,
                           p50Ms=percentile(ok,.5),p90Ms=percentile(ok,.9),p95Ms=percentile(ok,.95),
                           p99Ms=percentile(ok,.99),maxMs=max(durations),allP95Ms=percentile(durations,.95))
    data=dict(name=name,warmSeconds=warm,formalSeconds=seconds,threads={'ordinary':ordinary,'heavy':heavy},
              ordinaryCadenceSeconds=.75 if os.environ.get('P62_PACED')=='1' else None,
              keepAlive=True,metrics=metrics,monitor=samples,observations=all_rows)
    path.write_text(json.dumps(data),encoding='utf8')
    print(name,json.dumps(metrics),flush=True)

if __name__=='__main__':
    scenarios=[
        ('G01',10,0,[summary],(1207,)), ('G02',10,0,basic,(1207,)),
        ('G03',0,1,[],(1207,)), ('G04',9,1,[summary],(1207,)),
        ('G05',8,2,[summary],(1207,)), ('G06',5,5,[summary],(1207,)),
        ('G07',8,2,basic,(1207,)), ('G08',0,10,[],(1207,)),
        ('G09',0,4,[],(1207,1209)), ('G10',1,0,basic,(1207,))]
    selected=set(sys.argv[1:] or [x[0] for x in scenarios]+['G11'])
    if 'scale' in selected:scale_probe()
    for name,o,h,r,owners in scenarios:
        if name in selected:run(name,o,h,r,owners)
    if 'G11' in selected:write_probe()
