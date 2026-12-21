from history import *
# Independent synthetic constant-price cohort. No changes to application clocks.
def ledger():
 c.begin()
 for i in range(1000,1045):
  rows=[]
  for j in range(1000):
   deposit=j%2==0
   rows.append(row('fund_flow',id=4000000000+i*1000+j,account_id=a+i*1000000,flow_type='DEPOSIT' if deposit else 'WITHDRAW',amount=1 if deposit else -1,balance_before=475098+j%2,balance_after=475099-j%2,frozen_before=1005,frozen_after=1005,request_id=str(uuid.UUID(int=6000000+i*1000+j)),accounting_event_at='2026-12-18 16:00:00'))
  insert('fund_flow',rows)
 c.commit()
def deep():
 c.begin()
 k=3204000000
 day=datetime.date(2026,12,23)
 dates=[]
 days=[]
 while len(dates)<940:
  if day.weekday()<5:dates.append(str(day))
  days.append(row('market_trade_calendar',calendar_date=str(day),is_trading_day=int(day.weekday()<5)))
  day+=datetime.timedelta(days=1)
 insert('market_trade_calendar',days)
 insert('market_sync_log',[dict(d['market_sync_log'][1],id=900000,target_start_date=dates[0],target_end_date=dates[-1],started_at=dates[-1]+' 15:00:00',finished_at=dates[-1]+' 15:01:00')])
 insert('portfolio_snapshot_run',[row('portfolio_snapshot_run',id=900000,valuation_date=dates[-1])])
 insert('portfolio_snapshot_batch',[row('portfolio_snapshot_batch',id=k,account_id=k,run_id=900000,start_date=dates[0],end_date=dates[-1],expected_count=940,completed_count=940,published_at=dates[-1]+' 16:00:00')])
 for i,dt in enumerate(dates):
  insert('account_asset_snapshot',[row('account_asset_snapshot',id=k+i,account_id=k,valuation_date=dt,available_balance=993000,cash_assets=993000,total_market_value=5000,known_market_value=5000,total_assets=998000,remaining_cost=7000,unrealized_pnl=-2000,total_pnl=-2000,external_cash_flow=0,weighted_cash_flow=0 if i else None,daily_return=0 if i else None,cumulative_return=0 if i else None,return_start_date=dates[0],position_count=500,valuation_cutoff_at=dt+' 15:00:00',calculated_at=dt+' 15:05:00',basis_snapshot_id=k+i-1 if i else None)])
  insert('portfolio_snapshot_batch_item',[row('portfolio_snapshot_batch_item',batch_id=k,account_id=k,snapshot_id=k+i,valuation_date=dt,day_digest=hashlib.sha256(dt.encode()).hexdigest())])
 q("""insert into security_daily_bar(security_id,trade_date,open_price,high_price,low_price,close_price,volume,amount,trade_status,is_st,adjustment_flag)
 select security_id,valuation_date,0.1,0.1,0.1,0.1,100000,10000,1,0,'3' from trade_position p join account_asset_snapshot s using(account_id) where p.account_id=3204000000""")
 q("""insert into position_valuation_snapshot(snapshot_id,account_id,security_id,total_quantity,remaining_cost,valuation_status,valuation_price,price_date,price_lag_sessions,price_source,adjustment_flag,price_basis,market_value,unrealized_pnl,market_sync_log_id)
 select s.id,p.account_id,p.security_id,100,14,'COMPLETE',0.10,s.valuation_date,0,'BAOSTOCK','3','UNADJUSTED',10,-4,900000 from trade_position p join account_asset_snapshot s using(account_id) where p.account_id=3204000000""")
 insert('portfolio_snapshot_pointer',[row('portfolio_snapshot_pointer',account_id=k,active_batch_id=k)])
 c.commit()
if not q('select 1 from fund_flow where id=4001000000'):ledger()
if not q('select 1 from portfolio_snapshot_pointer where account_id=3204000000'):deep()
stats()
