"""Independent rational oracle, times measured in microseconds from prior cutoff."""
from fractions import Fraction as F
from decimal import Decimal as D,localcontext,ROUND_HALF_UP
import csv,sys
T=86400000000
cases=[
('large',99999999,99999998,[]),('immediate',99999999,0,[(1,-99999999)]),
('last',99999999,0,[(T,-99999999)]),
('multiple',1000000,1300123,[(T//4,500000),(T//2,-700000),(T*3//4,500000)]),
('zero',100,0,[(T//2,-200)]),('negative',100,0,[(T//2,-300)]),
('epsilon',100,1,[(1,-100)]),('flat',1,1,[]),('nearLoss',1000000,'0.01',[]),
('belowLoss',100,0,[(T,10)]),('overflow','0.01',1,[(1,'-0.01')]),
('restart',0,100,[(T,100)]),('gain',100,110,[])]
def expected(a,b,f):
 start=F(a)
 den=start+sum(F(v)*F(T-t,T) for t,v in f)
 if start<=0 or den<=0:return '-'
 r=(F(b)-start-sum(F(v) for _,v in f))/den
 with localcontext() as ctx:
  ctx.prec=60
  return str((D(r.numerator)/D(r.denominator)).quantize(D('0.000000000001'),rounding=ROUND_HALF_UP))
if __name__=='__main__':
 for name,a,b,f in cases:
  print(name,a,b,';'.join(str(t)+':'+str(v) for t,v in f) or '-',expected(a,b,f),sep=',')