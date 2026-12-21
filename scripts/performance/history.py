from seed import *
def row(t,**values):return dict(d[t][0],**values)
def make(n,k,width,sales):
 now=time.monotonic()
 c.begin()
 key=2000000000+k*1000000
 insert('sys_user',[row('sys_user',id=key,username='bench'+str(k))])
 insert('trade_account',[row('trade_account',id=key,user_id=key)])
 count=n//2 if sales else n
 balance=1000000-14*count+(6*count if sales else 0)
 insert('fund_account',[row('fund_account',account_id=key,available_balance=balance,frozen_balance=0)])
 insert('fund_flow',[row('fund_flow',id=key,account_id=key)])
 if not sales:
  insert('trade_position',[row('trade_position',id=key+i,account_id=key,security_id=500000+i,total_quantity=100,available_quantity=100,t1_locked_quantity=0,frozen_quantity=0,cost_amount=14) for i in range(width)])
 else:
  insert('trade_position',[row('trade_position',id=key,account_id=key,security_id=500000,total_quantity=0,available_quantity=0,t1_locked_quantity=0,frozen_quantity=0,cost_amount=0)])
 so=next(r for r in d['trade_order'] if r['side']=='SELL')
 se=next(r for r in d['trade_execution'] if r['side']=='SELL')
 for low in range(0,n,1000):
  orders=[];fills=[];releases=[];flows=[]
  for j in range(low,min(n,low+1000)):
   sell=j>=count
   x=key+j
   common=dict(account_id=key,security_id=500000+j%width)
   orders.append(dict(so if sell else d['trade_order'][0],**common,id=x,request_id=str(uuid.UUID(int=x)),order_quantity=100,order_price='0.10',order_amount=10,estimated_fee=5,frozen_amount=0 if sell else 15))
   fills.append(dict(se if sell else d['trade_execution'][0],**common,id=x,order_id=x,quantity=100,price='0.11' if sell else '0.09',amount=11 if sell else 9,commission=5,allocated_sell_cost=14 if sell else None))
   if not sell:releases.append(row('position_t1_release',**common,id=x,execution_id=x,quantity=100))
   def flow(code,typ,i,amt,before,fb,fa,payment,at):
    flows.append(row('fund_flow',account_id=key,id=key+1+j*3+i,order_id=x,execution_id=x if payment else None,flow_type=typ,amount=amt,settlement_amount=payment,request_id=code+':'+str(x),balance_before=before,balance_after=before+amt,frozen_before=fb,frozen_after=fa,accounting_event_at=at))
   if sell:flow('SS','SELL_SETTLEMENT',0,6,1000000-count*14+(j-count)*6,0,0,6,se['confirmed_at'])
   else:
    flows.append(row('fund_flow',account_id=key,id=key+1+j,order_id=x,flow_type='ORDER_FREEZE',amount=-15,request_id='OF:'+str(x),balance_before=1000000-15*j,balance_after=1000000-15*(j+1),frozen_before=15*j,frozen_after=15*(j+1),accounting_event_at=orders[-1]['create_time']))
    b=1000000-15*count+j
    f=(count-j)*15
    flow('BS','BUY_SETTLEMENT',0,0,b,f,f-14,14,fills[-1]['confirmed_at'])
    flows[-1]['id']=key+count+1+2*j
    flow('OU','ORDER_UNFREEZE',1,1,b,f-14,f-15,0,fills[-1]['confirmed_at'])
    flows[-1]['id']=key+count+2+2*j
  insert('trade_order',orders);insert('trade_execution',fills);insert('position_t1_release',releases);insert('fund_flow',flows)
 c.commit()
 print(k,n,width,round(time.monotonic()-now,2),flush=True)
if __name__=='__main__':
 if not q('select 1 from security where id=500000'):
  c.begin()
  insert('security',[row('security',id=500000+i,code=str(605000+i)) for i in range(500)])
  for day,p in [('2026-12-11','0.09'),('2026-12-15','0.11'),('2026-12-18','0.10')]:
   insert('security_daily_bar',[row('security_daily_bar',security_id=500000+i,trade_date=day,open_price=p,high_price=p,low_price=p,close_price=p) for i in range(500)])
  c.commit()
 for i,n in enumerate([1,10,50,100,500,1000,10000,100000]):
  if not q("select 1 from sys_user where username=%s",('bench'+str(1200+i),)):make(n,1200+i,n if i<5 else 1,i>=5)
 stats()
