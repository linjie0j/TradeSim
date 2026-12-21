# Run from repository root on the empty guarded test schema. Reuse the nonempty P2.1 fixture.
from pathlib import Path
import sys
if not __debug__: raise RuntimeError("assertions required")
sys.argv=['fixture','test']
exec(Path('scripts/phase21.py').read_text(encoding='utf8').split("if sys.argv[1]=='plans':")[0])
batch='portfolio_snapshot_batch'
items=batch+'_item'
ptr='portfolio_snapshot_pointer'
def make(k):
    return ins(batch,account_id=A,run_id=runs[9],start_date=d[9],end_date=d[9],input_digest=str(k)*64,
               calculation_version='probe',expected_count=1,fencing_token=1)
x,y,z=map(make,[1,2,3])
reject(f'insert into {ptr}(account_id,active_batch_id,version) values ({A},{x},1)')
for k in [x,y,z]:
    ins(items,account_id=A,batch_id=k,valuation_date=d[9],snapshot_id=a0,day_digest='f'*64)
    reject(f"update {batch} set status='PUBLISHED',published_at=now(6) where id={k}")
    q(f"update {batch} set completed_count=1,status='PUBLISHED',published_at=now(6) where id={k}")
reject(f"insert into {items} select * from {items} where batch_id={x}")
reject(f"update {items} set snapshot_id={b0} where batch_id={x}")
reject(f"update {items} set snapshot_id={a1} where batch_id={x}")
reject(f"update {batch} set start_date=end_date+interval 1 day where id={x}")
reject(f"insert into {ptr}(account_id,active_batch_id,version) values ({B},{x},1)")
ins(ptr,account_id=A,active_batch_id=x,version=1)
c.commit()
try:
    gate=threading.Barrier(2)
    counts=[]
    def claim(k):
        conn=connect()
        try:
            gate.wait(5)
            with conn.cursor() as cursor:
                counts.append(cursor.execute(f'update {ptr} set active_batch_id={k},version=version+1 where account_id={A} and active_batch_id={x} and version=1'))
        finally: conn.close()
    workers=[threading.Thread(target=claim,args=(k,)) for k in [y,z]]
    for w in workers:w.start()
    for w in workers:w.join()
    print('CAS',counts)
    assert sorted(counts)==[0,1]
finally:
    c.begin()
    q(f'delete from {ptr} where account_id={A}')
    q(f'delete from {items} where account_id={A}')
    q(f'delete from {batch} where account_id={A}')
    # Fixture committed for CAS. Reuse the targeted cleanup from the same script.
    source=Path('scripts/phase21.py').read_text(encoding='utf8')
    observer,peer=connect(),connect()
    exec('def cleanup():'+source.split('def cleanup():')[1].split("print('fixture'")[0])
    c.commit()
    extra_runs=[]
    cleanup()
