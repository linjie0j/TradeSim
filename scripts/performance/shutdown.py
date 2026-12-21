from lab import *
import ctypes,hashlib
def shutdown(port,db):
 d=data(port)
 assert d.resolve()==root/str(port) and not d.is_symlink() and not d.is_junction()
 pid=int((root/f'pid{port}').read_text())
 import json
 cmd="Get-NetTCPConnection -LocalPort "+str(port)+" -State Listen | Select-Object LocalAddress,OwningProcess | ConvertTo-Json -Compress"
 info=json.loads(subprocess.check_output(['powershell.exe','-NoProfile','-Command',cmd],creationflags=subprocess.CREATE_NO_WINDOW))
 assert info['LocalAddress']=='127.0.0.1'
 child=int(info['OwningProcess'])
 cmd=f"(Get-CimInstance Win32_Process -Filter \"ProcessId={child} AND Name='mysqld.exe'\").ParentProcessId"
 parent=int(subprocess.check_output(['powershell.exe','-NoProfile','-Command',cmd],creationflags=subprocess.CREATE_NO_WINDOW))
 assert child==pid or parent==pid
 print('listener',child,'parent',parent)
 with connect(port,db) as c:
  x=c.cursor()
  print(verify(x,port,db))
  x.execute("show databases")
  names={r[0] for r in x.fetchall()}
  user_databases=names-{'mysql','information_schema','performance_schema','sys'}
  if root.name=='tradesim_p62':
   expected={db} if port in (11982,11984) else {db,'ts6_old','ts6_restore','ts6_rollback',
                                              'ts62_nonempty','ts62_trial','ts62_restored','ts62_trial2','ts62_restored2'}
   assert db in user_databases and user_databases<=expected
  else:
   assert user_databases==({db} if port==11972 or root.name=='tradesim_p61' else {db,'ts6_restore','ts6_old'})
  for q in ['select count(*) from information_schema.innodb_trx','select count(*) from performance_schema.data_lock_waits',"select count(*) from information_schema.processlist where id<>connection_id() and user not in ('event_scheduler','system user')"]:
   x.execute(q)
   assert x.fetchone()==(0,),q
  if port in (11972,11982,11984):
   x.execute('show tables')
   ts=x.fetchall()
   assert len(ts)==21
   for t, in ts:
    x.execute('select count(*) from '+t)
    assert x.fetchone()==(int('watermark' in t),)
   x.execute('select * from portfolio_legacy_sell_cost_watermark')
   print('watermark',x.fetchall())
  else:
   if root.name!='tradesim_p62':
    assert 'v0.10.0-snapshot 3 0' in (root/'finalaudit').read_text('utf8')
  print('verified',pid,port,identity(port),flush=True)
  x.execute('shutdown')
 for i in range(90):
  if subprocess.run(['powershell.exe','-NoProfile','-Command',f'if(Get-Process -Id {pid} -ErrorAction SilentlyContinue){{exit 1}}'],creationflags=subprocess.CREATE_NO_WINDOW).returncode==0:
   (root/f'stopped{port}').write_text(identity(port))
   print('stopped',pid)
   return
  time.sleep(1)
 raise TimeoutError()
if __name__=='__main__':
 port=int(sys.argv[1])
 shutdown(port,'trade_sim_test' if port in (11972,11982,11984) else 'trade_sim_perf')
