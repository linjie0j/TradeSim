from seed import *
import ctypes
pid=int((root/'app.pid').read_text())
k=ctypes.windll.kernel32
h=k.OpenProcess(0x0410,False,pid)
assert h
with open(root/f'monitor{pid}.csv','w') as out:
 print('time,freeMB,rssMB,waits,transactions,connected,running,slow,deadlocks,bytes',file=out)
 while True:
  buf=(ctypes.c_ulonglong*8)();buf[0]=64;k.GlobalMemoryStatusEx(ctypes.byref(buf))
  counters=(ctypes.c_ulonglong*10)()
  if not ctypes.windll.psapi.GetProcessMemoryInfo(h,ctypes.byref(counters),80):break
  waits=q('select count(*) from performance_schema.data_lock_waits')[0][0]
  trx=q('select count(*) from information_schema.innodb_trx')[0][0]
  states=dict(q("show global status where variable_name in ('Threads_connected','Threads_running','Slow_queries','Innodb_deadlocks')"))
  size=sum(p.stat().st_size for p in (data(11973)/db).glob('*.ibd'))
  print(round(time.time()),buf[2]//1048576,counters[2]//1048576,waits,trx,*[states.get(x,'NA') for x in ['Threads_connected','Threads_running','Slow_queries','Innodb_deadlocks']],size,sep=',',file=out,flush=True)
  if (root/'stop').exists():break
  time.sleep(4)