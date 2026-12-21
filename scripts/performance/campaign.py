from matrix import *
import socket
def wait_for(port,on):
 for i in range(90):
  with socket.socket() as sock:
   sock.settimeout(2)
   if (sock.connect_ex(('127.0.0.1',port))==0)==on:return
  time.sleep(1)
 raise TimeoutError()
def stop():
 (root/'stop').touch()
 wait_for(11974,False)
 time.sleep(5)
 (root/'stop').unlink()
def launch(n,label):
 assert not (root/'stop').exists()
 proc=subprocess.Popen([sys.executable,'scripts/performance/launch.py',str(n),label])
 wait_for(11974,True)
 time.sleep(3)
 assert proc.poll() is None
 pid=(root/'app.pid').read_text()
 print('started',pid,label,flush=True)
 monitor=subprocess.Popen([sys.executable,'scripts/performance/monitor.py'])
 return proc,monitor
def finish(pair):
 stop()
 for p in pair:assert p.wait(45)==0
if __name__=='__main__':
 until=time.time()+1800
 while not (root/'soak.json').is_file():
  assert time.time()<until
  time.sleep(5)
 time.sleep(6)
 print('after soak',q('select count(*) from information_schema.innodb_trx'),q('select count(*) from performance_schema.data_lock_waits'),flush=True)
 assert call('portfolio/summary',None,login(222))[0]['totalAssets']
 stop()
 for n in [10,5,20]:
  while memory()<1300:time.sleep(10)
  pair=launch(n,'guard'+str(n))
  try:
   if n==10:
    matrix()
    subprocess.run([sys.executable,'scripts/performance/race.py','race'],check=True)
   if n==5:subprocess.run([sys.executable,'scripts/performance/race.py','replay'],check=True)
   run('pool'+str(n),10,['P001','P002','P003','P004','P005'],20,60,420)
   if n==10:core()
  finally:finish(pair)
