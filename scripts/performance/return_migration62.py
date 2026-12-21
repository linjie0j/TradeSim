"""Rehearse Phase 6.2 against historical snapshots, including logical restore."""
import hashlib, json, re, sys
from lab import connect, migrate, root, schema, verify
from seed import d

PORT=11983
assert root.name=='tradesim_p62'
suffix=sys.argv[1] if len(sys.argv)>1 else ''
assert suffix in ('','2')
TABLES="""sys_user security market_sync_log market_trade_calendar security_daily_bar
trade_account fund_account trade_order trade_execution trade_position position_t1_release
fund_flow user_watchlist_item auth_jwt_revocation portfolio_legacy_sell_cost_watermark
portfolio_snapshot_run account_asset_snapshot position_valuation_snapshot
portfolio_snapshot_batch portfolio_snapshot_batch_item portfolio_snapshot_pointer""".split()
from pathlib import Path
DDL=Path('sql/v0.10.0-phase62-return-reasons.sql').read_text('utf8')

def create(name):
    assert name in ('ts62_trial'+suffix,'ts62_restored'+suffix)
    with connect(PORT,None) as c, c.cursor() as x:
        x.execute('CREATE DATABASE '+name+' CHARACTER SET utf8mb4')

def read(x,sql,args=None):
    x.execute(sql,args)
    return x.fetchall()

def dump(x):
    result={}
    for table in TABLES:
        ddl=read(x,'SHOW CREATE TABLE '+table)[0][1]
        fields=[r[0] for r in read(x,'SHOW COLUMNS FROM '+table) if 'GENERATED' not in r[5] or 'DEFAULT_GENERATED' in r[5]]
        rows=read(x,'SELECT '+','.join(fields)+' FROM '+table+' ORDER BY 1,2')
        result[table]=[ddl,fields,rows]
    return result

def insert(x,table,fields,rows):
    if rows:x.executemany('INSERT INTO '+table+' ('+','.join(fields)+') VALUES ('+','.join(['%s']*len(fields))+')',rows)

def quiescent(x,db):
    print(verify(x,PORT,db),read(x,'SELECT @@sql_mode'))
    for table in ['information_schema.innodb_trx','performance_schema.data_lock_waits']:
        assert read(x,'SELECT COUNT(*) FROM '+table)==((0,),)

trial='ts62_trial'+suffix
create(trial)
schema(PORT,trial)
migrate(PORT,trial,include_return_reasons=False)
with connect(PORT,trial) as c,c.cursor() as x:
    for t in TABLES:
        if t=='portfolio_legacy_sell_cost_watermark':continue
        rows=d.get(t,[])
        if rows:
            fields=[r[0] for r in read(x,'SHOW COLUMNS FROM '+t) if r[0] in rows[0] and r[0] not in ('current_slot','parent_key')]
            insert(x,t,fields,[tuple(r[k] for k in fields) for r in rows])
    quiescent(x,trial)
    backup=dump(x)
    backup_path=root/f'pre62-nonempty-logical{suffix}.json'
    assert not backup_path.exists()
    backup_path.write_text(json.dumps(backup,default=str),encoding='utf8')
    print('backup sha256',hashlib.sha256(backup_path.read_bytes()).hexdigest())
    print('rows',[(t,len(entry[2])) for t,entry in backup.items()])
    x.execute('ALTER TABLE account_asset_snapshot ADD daily_return_reason VARCHAR(32) NULL')
    try:
        x.execute(DDL)
    except Exception as ex:
        assert ex.args[0]==1060,ex
        print('injected DDL failure',ex.args[0])
    else:
        raise AssertionError('expected duplicate column rejection')
    assert not read(x,"SHOW COLUMNS FROM account_asset_snapshot LIKE 'cumulative_return_reason'")

restored='ts62_restored'+suffix
create(restored)
with connect(PORT,restored) as c,c.cursor() as x:
    for table,(ddl,fields,rows) in json.loads(backup_path.read_text('utf8')).items():
        x.execute(ddl)
        insert(x,table,fields,rows)
    assert dump(x)==backup
    print('restored schema and data exact')
    quiescent(x,restored)
    ddl=x.execute(DDL)
    assert read(x,"SELECT COUNT(*) FROM account_asset_snapshot WHERE daily_return_reason IS NOT NULL OR cumulative_return_reason IS NOT NULL")==((0,),)
    for table,(old_ddl,fields,rows) in backup.items():
        assert read(x,'SELECT '+','.join(fields)+' FROM '+table+' ORDER BY 1,2')==rows,table
        new_ddl=read(x,'SHOW CREATE TABLE '+table)[0][1]
        if table=='account_asset_snapshot':
            keys=lambda ddl: [line for line in ddl.splitlines() if re.search(r'\bKEY\b',line)]
            assert keys(old_ddl)==keys(new_ddl)
            (root/'snapshot-before62.sql').write_text(old_ddl,encoding='utf8')
            (root/'snapshot-after62.sql').write_text(new_ddl,encoding='utf8')
        else:assert new_ddl==old_ddl,table
    for s in re.sub(r'(?m)^--[^\n]*','',Path('sql/v0.10.0-phase62-return-reconcile.sql').read_text('utf8')).split(';'):
        if s.strip():assert not read(x,s)
    print('migration preserved every original column and unchanged keys, reconciliation zero')
