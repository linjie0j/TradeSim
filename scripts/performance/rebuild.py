from lab import *
import base64,socket
connect(11973,'trade_sim_perf').close()
with socket.socket() as test:test.bind(('127.0.0.1',11974))
os.environ.update(P6_UUID=identity(11973),P6_POOL='5',DB_PASSWORD=secret(11973),TRADESIM_JWT_SECRET=base64.b64encode(secrets.token_bytes(32)).decode())
args='@'+str(root/'cp.args')
subprocess.run(['javac','-encoding','UTF-8','-d',str(root),args,'scripts/performance/PerformanceLab.java','scripts/performance/HistoryBench.java'],check=True)
subprocess.run(['java','-Dlab.history=true','-Dlab.resumeCalendar='+str('calendar' in sys.argv).lower(),'-Xmx640m','-XX:ActiveProcessorCount=5',args,'HistoryBench'],check=True)