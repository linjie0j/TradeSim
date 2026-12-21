from seed import *
import http.client
def pw():
 return re.search(r'String PASSWORD = "([^"]+)"',Path('src/test/java/com/tradesim/fund/FundDatabaseTestSupport.java').read_text('utf8'))[1]
def call(path,body=None,cookie='',account=None):
 h={'Origin':'http://localhost:5173','Cookie':cookie,'Content-Type':'application/json','Idempotency-Key':str(uuid.uuid4())}
 if account:h['X-Expected-Account-Id']=str(account)
 conn=http.client.HTTPConnection('127.0.0.1',11974,timeout=40)
 conn.request('GET' if body==None else 'POST','/api/v1/'+path,json.dumps(body) if body else None,h)
 r=conn.getresponse()
 x=json.loads(r.read())
 if x['code'] or r.status>=400:print(path,r.status,x['code'],x.get('message','')[:100])
 return x.get('data'),(r.getheader('set-cookie') or '').split(';')[0]
def login(i):
 x,cookie=call('auth/login',dict(username='bench'+str(i),password=pw()))
 assert cookie
 return cookie
if __name__=='__main__':
 ck=login(2)
 for path in ['securities?pageNum=1&pageSize=10','securities/'+str(sec)+'/daily-bars?startDate=2026-12-09&endDate=2026-12-18','positions','orders','trades','portfolio/summary','portfolio/positions','portfolio/history?startDate=2026-12-01&endDate=2026-12-18','portfolio/realized-pnl','portfolio/allocation','funds/me/flows','watchlist/me/items']:
  x,_=call(path,None,ck)
  print(path,list(x)[:4] if isinstance(x,dict) else bool(x))
 b={'securityId':str(sec),'orderPrice':'10.00','orderQuantity':100}
 for p in ['orders','orders/sell']:
  x,_=call(p+'/preview',b,ck)
  print('preview',x and x.get('canSubmit'),x and x.get('reasonMessage'))
  x,_=call(p,b,ck,a+2000000)
  if x:print(list(x)[:6]);call('orders/'+str(x['orderId'])+'/cancel',{},ck)
