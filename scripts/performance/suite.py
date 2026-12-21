from bench import *
import ctypes
def memory():
 buf=(ctypes.c_ulonglong*8)()
 buf[0]=64
 ctypes.windll.kernel32.GlobalMemoryStatusEx(ctypes.byref(buf))
 return buf[2]//1048576
def test(name,n,*args):
 if (root/(name+'.json')).exists():return
 print('free MB',memory(),flush=True)
 if n>50 and memory()<1400:return
 run(name,n,*args)
 time.sleep(3)
if __name__=='__main__':
 for n in [1,10,50,100]:
  test('step'+str(n),n,allpaths if n<=50 else ['P001','P002','P003','P004','P005'])
 test('mix',10,mix)
 test('soak',6,mix,20,1800,240,600)
