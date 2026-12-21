import os,sys,subprocess,time,secrets,re,uuid
from pathlib import Path
import pymysql
root=Path(os.environ["P6_HOME"]).resolve()
assert root in (Path("C:/Temp/tradesim_p6"),Path("C:/Temp/tradesim_p61"),Path("C:/Temp/tradesim_p62")) and __debug__
def data(port):
 assert port in ((11982,11983,11984) if root.name=='tradesim_p62' else (11972,11973))
 return root/str(port)
def identity(port):
 return re.search(r'server-uuid=([\w-]+)',(data(port)/'auto.cnf').read_text()).group(1)
def secret(port):
 return (root/f'pass{port}').read_text()
def verify(cur,port,db):
 cur.execute("select database(),@@port,@@server_uuid,version(),@@datadir,@@foreign_key_checks,@@unique_checks,@@bind_address")
 v=cur.fetchone()
 assert v[:4]==(db,port,identity(port),'8.0.46') and Path(v[4]).resolve()==data(port) and v[5:]==(1,1,'127.0.0.1'),v
 assert v[2]!='2616e2a2-e407-11f1-becf-00ff2aee923e'
 cur.execute("select count(*) from information_schema.key_column_usage where referenced_table_schema<>table_schema")
 assert cur.fetchone()[0]==0
 return v
def connect(port,db):
 data(port)
 assert (port in (11973,11983) and db in (None,'trade_sim_perf','ts6_old','ts6_restore','ts6_rollback',
                                        'ts62_nonempty','ts62_trial','ts62_restored','ts62_trial2','ts62_restored2')) or (port in (11972,11982,11984) and db in (None,'trade_sim_test'))
 c=pymysql.connect(host='127.0.0.1',port=port,user='root',password=secret(port),database=db,autocommit=True)
 with c.cursor() as cur:verify(cur,port,db)
 return c
def boot(port):
 import socket
 with socket.socket() as s:s.bind(('127.0.0.1',port))
 d=data(port)
 assert not d.exists()
 exe=Path(os.environ['P6_BIN'])/'mysqld.exe'
 p=secrets.token_hex(22)
 (root/f'pass{port}').write_text(p)
 args=[str(exe),'--no-defaults',f'--datadir={d}','--innodb-buffer-pool-size=128M','--performance-schema=ON','--max-connections=64','--mysqlx=OFF',f'--port={port}','--bind-address=127.0.0.1','--console']
 f=open(root/f'server{port}.log','wb')
 subprocess.run(args+['--initialize-insecure'],check=True,stdout=f,stderr=f)
 init=root/f'init{port}'
 init.write_text("ALTER USER 'root'@'localhost' IDENTIFIED WITH mysql_native_password BY '"+p+"';\n")
 proc=subprocess.Popen(args+['--init-file='+str(init)],stdout=f,stderr=f,creationflags=subprocess.CREATE_NO_WINDOW)
 (root/f'pid{port}').write_text(str(proc.pid))
 for i in range(60):
  time.sleep(1)
  if proc.poll()!=None:raise RuntimeError('server')
  try:c=connect(port,None);break
  except pymysql.err.OperationalError:continue
 else:raise TimeoutError()
 init.unlink()
 db='trade_sim_test' if port in (11972,11982,11984) else 'trade_sim_perf'
 with c.cursor() as cur:
  cur.execute('create database '+db+' character set utf8mb4')
 print(verify(connect(port,db).cursor(),port,db))
def schema(port,db):
 c=connect(port,db)
 cur=c.cursor()
 cur.execute('show tables')
 assert not cur.fetchall()
 ddl=re.findall(r'CREATE TABLE .*?ENGINE=InnoDB[^;]*;',Path('C:/Temp/tradesim_v010/trade_sim_test.pre-v010.sql').read_text(encoding='utf8'),re.S)
 assert len(ddl)==14
 while ddl:
  n=len(ddl)
  for s in ddl.copy():
   try:cur.execute(s)
   except pymysql.MySQLError as ex:
    if ex.args[0]!=1824:raise
   else:ddl.remove(s)
  assert len(ddl)<n
def migrate(port,db,include_return_reasons=None):
 if include_return_reasons is None:include_return_reasons=root.name=='tradesim_p62'
 c=connect(port,db)
 cur=c.cursor()
 kinds=['portfolio','market-price-basis','portfolio-constraints','snapshot-publication']
 if include_return_reasons:kinds.append('phase62-return-reasons')
 for kind in kinds:
  for s in re.sub('--[^\n]*','',Path('sql/v0.10.0-'+kind+'.sql').read_text(encoding='utf8')).split(';'):
   if s.strip():
    verify(cur,port,db)
    cur.execute(s)
  print(kind,'OK')
if __name__=='__main__':
 port=int(sys.argv[1])
 db='trade_sim_test' if port in (11972,11982,11984) else 'trade_sim_perf'
 boot(port)
 schema(port,db)
 migrate(port,db)
