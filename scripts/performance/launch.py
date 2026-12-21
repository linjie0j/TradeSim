from lab import *
import base64,xml.etree.ElementTree as ET
port=int(os.environ.get('P6_PERF_PORT','11973'))
c=connect(port,'trade_sim_perf')
c.close()
stop='stop_'+sys.argv[2] if len(sys.argv)>3 else 'stop'
assert not (root/stop).exists()
cp=ET.parse(next(Path('target/surefire-reports').glob('TEST-*.xml'))).find(".//property[@name='java.class.path']").attrib['value']
cp=';'.join([str(root)]+[x for x in cp.split(';') if 'test-classes' not in x])
(root/'cp.args').write_text('-cp "'+cp.replace(chr(92),'/')+'"')
batch=int(sys.argv[3]) if len(sys.argv)>3 else 1024
os.environ.update(P6_UUID=identity(port),P6_POOL=sys.argv[1],DB_PASSWORD=secret(port),TRADESIM_JWT_SECRET=base64.b64encode(secrets.token_bytes(32)).decode(),P6_STOP_NAME=stop)
subprocess.run(['javac','-encoding','UTF-8','-d',str(root),'@'+str(root/'cp.args'),'scripts/performance/PerformanceLab.java'],check=True)
with open(root/(sys.argv[2]+'.log'),'w') as f:
 proc=subprocess.Popen(['java','-Xms128m','-Xmx640m','-XX:ActiveProcessorCount=6','-Dfile.encoding=UTF-8',f'-Dtradesim.perf.mysql-port={port}',f'-Dtradesim.cost-replay.batch-size={batch}','@'+str(root/'cp.args'),'PerformanceLab'],stdout=f,stderr=f,creationflags=subprocess.CREATE_NO_WINDOW)
 (root/'app.pid').write_text(str(proc.pid))
 print('app',proc.pid,flush=True)
 sys.exit(proc.wait())
