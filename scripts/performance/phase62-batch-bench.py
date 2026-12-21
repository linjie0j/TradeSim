from lab import *
import hashlib, http.client, json, math, socket
from probe import pw

PORT=int(os.environ.get('P6_PERF_PORT','11973'))
CASE=sys.argv[1] if len(sys.argv)>1 else 'both'
USER_ID=1207
API_PORT=11974

def percentile(values,p):
    if not values:return None
    return sorted(values)[max(0,math.ceil(p*len(values))-1)]

def request(conn,method,path,body=None,cookie=None,extra=None):
    headers={'Origin':'http://localhost:5173','Content-Type':'application/json','Connection':'keep-alive'}
    if cookie:headers['Cookie']=cookie
    if extra:headers.update(extra)
    started=time.perf_counter()
    try:
        conn.request(method,path,json.dumps(body) if body is not None else None,headers)
        response=conn.getresponse()
        payload=response.read()
        elapsed=(time.perf_counter()-started)*1000
        try:decoded=json.loads(payload)
        except Exception:
            return {'kind':'invalid_response','status':response.status,'elapsedMs':elapsed,'bodyBytes':len(payload)},None,None
        if response.status in (429,503):kind='http_'+str(response.status)
        elif response.status>=500:kind='server_http_failure'
        elif response.status>=400:kind='http_client_failure'
        elif decoded.get('code')!=0:kind='application_failure'
        else:kind='success'
        return {'kind':kind,'status':response.status,'elapsedMs':elapsed,'bodyBytes':len(payload)},decoded,response.getheader('Set-Cookie')
    except (socket.timeout,TimeoutError) as ex:
        return {'kind':'client_read_timeout','detail':type(ex).__name__,'elapsedMs':(time.perf_counter()-started)*1000},None,None
    except ConnectionRefusedError as ex:
        return {'kind':'server_connection_refused','detail':type(ex).__name__,'elapsedMs':(time.perf_counter()-started)*1000},None,None
    except ConnectionResetError as ex:
        return {'kind':'network_connection_failure','detail':type(ex).__name__,'elapsedMs':(time.perf_counter()-started)*1000},None,None
    except OSError as ex:
        code=getattr(ex,'winerror',None)
        kind='client_initiation_failure' if code in (10048,10049,10055) else 'network_connection_failure'
        return {'kind':kind,'detail':type(ex).__name__,'winerror':code,'elapsedMs':(time.perf_counter()-started)*1000},None,None
    except http.client.HTTPException as ex:
        return {'kind':'client_protocol_failure','detail':type(ex).__name__,'elapsedMs':(time.perf_counter()-started)*1000},None,None

def digest_business(route,data):
    value=data.get('data') if isinstance(data,dict) else None
    if route=='summary' and isinstance(value,dict):
        keys='accountId accountStatus valuationDate valuationStatus availableBalance frozenBalance cashAssets totalMarketValue knownMarketValue totalAssets remainingCost realizedPnl unrealizedPnl totalPnl netCapital unpricedPositionCount dailyReturn cumulativeReturn dailyReturnReason cumulativeReturnReason returnStartDate returnValuationDate'.split()
        value={k:value.get(k) for k in keys}
    return hashlib.sha256(json.dumps(value,sort_keys=True,separators=(',',':')).encode()).hexdigest()

def run(batch):
    name=f'p62-batch-{batch}'+os.environ.get('P62_BENCH_SUFFIX','')
    stop=root/('stop_'+name)
    assert not stop.exists(),'existing stop marker'
    with socket.socket() as server:
        server.setsockopt(socket.SOL_SOCKET,socket.SO_REUSEADDR,1)
        try:server.bind(('127.0.0.1',API_PORT))
        except OSError as ex:raise RuntimeError(f'API port {API_PORT} occupied') from ex
    checker=connect(PORT,'trade_sim_perf');checker.close()
    env=dict(os.environ,P6_PERF_PORT=str(PORT),PYTHONUTF8='1')
    runner=subprocess.Popen([sys.executable,'scripts/performance/launch.py','10',name,str(batch)],env=env,stdout=subprocess.PIPE,stderr=subprocess.STDOUT,text=True)
    lines=[]
    try:
        pidfile=root/'app.pid'
        logfile=root/(name+'.log')
        ready=False
        deadline=time.time()+90
        while time.time()<deadline:
            if logfile.exists() and 'READY ' in logfile.read_text(errors='replace'):
                ready=True;break
            if runner.poll() is not None:break
            time.sleep(.5)
        if not ready:
            try:lines=runner.stdout.readlines()
            except Exception:pass
            raise RuntimeError(f'application failed to become ready {lines[-5:]}')
        pid=int(pidfile.read_text().strip())
        conn=http.client.HTTPConnection('127.0.0.1',API_PORT,timeout=120)
        login,body,cookie_header=request(conn,'POST','/api/v1/auth/login',{'username':'bench'+str(USER_ID),'password':pw()})
        if login['kind']!='success' or not cookie_header:
            raise RuntimeError(f'login failed {login}')
        cookie=cookie_header.split(';')[0]
        paths={'summary':'/api/v1/portfolio/summary','realized':'/api/v1/portfolio/realized-pnl?page=1&pageSize=20'}
        observations=[]
        digests={}
        for route,path in paths.items():
            for warm in range(2):
                record,data,_=request(conn,'GET',path,cookie=cookie)
                if record['kind']!='success':raise RuntimeError(f'warmup {route} failed {record}')
                digest=digest_business(route,data)
                if route in digests and digests[route]!=digest:raise RuntimeError(f'{route} changed across warmup')
                digests[route]=digest
            for repeat in range(5):
                record,data,_=request(conn,'GET',path,cookie=cookie)
                record.update(route=route,repeat=repeat)
                if record['kind']=='success':
                    digest=digest_business(route,data)
                    if digests[route]!=digest:record['businessEquivalent']=False
                    else:record['businessEquivalent']=True
                observations.append(record)
        conn.close()
        values={route:[r['elapsedMs'] for r in observations if r['route']==route and r['kind']=='success'] for route in paths}
        summary={route:{'n':len(xs),'p50Ms':percentile(xs,.50),'p95Ms':percentile(xs,.95),'p99Ms':percentile(xs,.99),'minMs':min(xs) if xs else None,'maxMs':max(xs) if xs else None} for route,xs in values.items()}
        output={'mysqlPort':PORT,'mysqlUuid':identity(PORT),'mysqlVersion':'8.0.46','javaPid':pid,'jvmHeapMiB':640,'processors':6,'batchSize':batch,'keepAlive':True,'warmupsPerRoute':2,'samplesPerRoute':5,'businessDigests':digests,'summary':summary,'observations':observations}
        (root/(name+'.json')).write_text(json.dumps(output,indent=2),encoding='utf8')
        print(json.dumps({'batchSize':batch,'javaPid':pid,'summary':summary,'results':[(x['route'],x['repeat'],x['kind'],round(x['elapsedMs'],2),x.get('businessEquivalent')) for x in observations]},indent=2))
    finally:
        stop.write_text('stop')
        try:runner.wait(timeout=60)
        except subprocess.TimeoutExpired:
            runner.terminate();runner.wait(timeout=10)

if __name__=='__main__':
    if CASE in ('1024','both'):run(1024)
    if CASE in ('8192','both'):run(8192)
