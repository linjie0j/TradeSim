from probe import *
from concurrent.futures import ThreadPoolExecutor
from collections import Counter
def send(path,body,cookie,key,account):
 conn=http.client.HTTPConnection('127.0.0.1',11974,timeout=45)
 headers={'Origin':'http://localhost:5173','Cookie':cookie,'Content-Type':'application/json','Idempotency-Key':key,'X-Expected-Account-Id':str(account)}
 try:
  conn.request('POST','/api/v1/'+path,json.dumps(body),headers)
  r=conn.getresponse()
  return r.status,json.loads(r.read())['code']
 finally:conn.close()
def balances(account):
 return q("select available_balance,frozen_balance,(select count(*) from fund_flow where account_id=f.account_id) from fund_account f where account_id=%s",(account,))[0]
def race():
 account=a+801000000
 cookie=login(801)
 for n in (2,8,16,32,64):
  for kind in ('same','different','deposit','withdraw','mixed'):
   key=str(uuid.uuid4())
   before=balances(account)
   def operation(i):
    sign=kind=='withdraw' or (kind=='mixed' and i%2)
    intent='withdrawals' if sign else 'deposits'
    amount='2.00' if kind=='different' and i%2 else '1.00'
    return send('funds/me/'+intent,{'amount':amount},cookie,key if kind in ('same','different') else str(uuid.uuid4()),account)
   with ThreadPoolExecutor(n) as pool:results=list(pool.map(operation,range(n)))
   after=balances(account)
   print(n,kind,Counter(results),after[0]-before[0],after[2]-before[2],flush=True)
   assert all(s<500 for s,code in results)
   assert sum(code==0 for _,code in results)==(n//2 if kind=='different' else n)
   assert after[2]-before[2]==(1 if kind in ('same','different') else n)
   assert after[1]==before[1] and after[0]>=0
   assert after[0]-before[0] in {'same':[1],'different':[1,2],'deposit':[n],'withdraw':[-n],'mixed':[0]}[kind]
   assert not q("""select id from (select id,balance_before,lag(balance_after) over(order by id) prev from fund_flow where account_id=%s) x where prev<>balance_before""",(account,))
 key=str(uuid.uuid4())
 for uid in (802,803):
  acct=a+uid*1000000
  before=balances(acct)
  assert send('funds/me/deposits',{'amount':'1.00'},login(uid),key,acct)[1]==0
  assert balances(acct)[2]==before[2]+1
 (root/'restart-key').write_text(key)
 print('two owners one key OK')
def replay():
 key=(root/'restart-key').read_text()
 acct=a+802000000
 before=balances(acct)
 assert send('funds/me/deposits',{'amount':'1.00'},login(802),key,acct)[1]==0
 assert before==balances(acct)
 print('restart replay OK')
if __name__=='__main__':
 if sys.argv[1]=='race':race()
 else:replay()