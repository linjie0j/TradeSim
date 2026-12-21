"""Run from repository root with Phase 2 validation packages."""
from decimal import Decimal as D, getcontext, ROUND_HALF_UP
from fractions import Fraction as F
from pathlib import Path
import json,sys
from openapi_spec_validator import validate
from jsonschema import Draft202012Validator,FormatChecker
getcontext().prec=50
getcontext().rounding=ROUND_HALF_UP
def period(name,a,b,h=24,flows=(),prior=0,missing=False,estimated=False):
    # Relative hours from the previous Shanghai cutoff. Independent rational oracle.
    f=[(t,m) for t,m in flows if 0<t<=h]
    net=sum(m for t,m in f)
    weighted=sum((D(m)*(h-t)/h for t,m in f),D(0))
    den=a+weighted
    oracle=a+sum((F(m*(h-t),h) for t,m in f),F())
    expected=F(b-a-net)/oracle if a>0 and oracle>0 and not missing else None
    actual=(D(b)-a-net)/den if den>0 and not missing and a>0 else None
    chain=None if actual is None else (1+D(prior))*(1+actual)-1
    if expected is None:assert actual is None and chain is None
    else:
        assert round(actual,12)==round(D(expected.numerator)/expected.denominator,12)
        product=(1+F(prior))*(1+expected)-1
        assert round(chain,12)==round(D(product.numerator)/product.denominator,12)
    print(name,a,b,h,flows,net,weighted,den,expected,round(actual,12) if actual is not None else None,round(chain,12) if chain is not None else None,'ESTIMATED' if estimated else '')
    return chain
for b in [100,110,90]:period('flat/gain/loss',100,b)
period('start',120,121,24,[(0,20),(25,100)])
period('end',100,121,24,[(24,20)])
period('mid+',100,121,24,[(12,20)])
period('mid-',100,81,24,[(12,-20)])
period('multi',100000,106100,24,[(18,10000),(23,-4000)])
assert round(period('weekend',100000,121000,72,[(18,20000)],'0.01'),12)==D('0.018782608696')
period('holiday',100000,90100,168,[(42,-10000)])
period('zero',100,0,24,[(12,-200)])
period('negative',100,0,24,[(12,-300)])
period('negative capital',190,91,24,[(12,-100)])
period('exit',190,0,24,[(24,-190)])
period('restart',0,100,24,[(24,100)])
period('gap',100,101,missing=True)
period('estimated',100,101,estimated=True)
for a in (100,105):
    period('rechain',110,120,prior=period('revise',a,110))
cost=D(0)
qty=pnl=0
for n,p in [(200,10),(-100,12),(100,8),(100,9),(-100,10)]:
    m=abs(n)*p
    fee=max(D('5'),(m*D('0.0003')).quantize(D('.01'),rounding='ROUND_UP'))
    allocated=round(-n*cost/qty,4) if n<0 else 0
    cost+=m+fee if n>0 else -allocated
    pnl+=m-fee-allocated if n<0 else 0
    qty+=n
    print('22',qty,m,fee,allocated,cost,pnl)
assert (qty,cost,pnl)==(200,D('1808.3333'),D('283.3333'))
api=Path('docs/api/v0.10.0-portfolio-api.openapi.json')

def verify(doc):
    validate(doc)
    def walk(x):
        if isinstance(x,dict):
            if '$ref' in x:
                y=doc
                assert x['$ref'].startswith('#/')
                for k in x['$ref'][2:].split('/'):y=y[k]
            for v in x.values():walk(v)
        elif isinstance(x,list):
            for v in x:walk(v)
    walk(doc)
    print('OpenAPI',doc['openapi'],len(doc['paths']),len(doc['components']['schemas']))
doc=json.loads(api.read_text(encoding='utf8'))
verify(doc)
schemas=doc['components']['schemas']
pos=schemas['Position']
full,partial=[e['data'] for e in schemas['SummaryResult']['examples'][:2]]
for name,schema in schemas.items():
    validator=Draft202012Validator(dict(doc,**{'$ref':'#/components/schemas/'+name}),format_checker=FormatChecker())
    for x in schema.get('examples',[]):validator.validate(x);print('valid',name)
    if name=='Summary':
        for x in [dict(full,cashAssets='1'),dict(partial,totalAssets='0.0000'),dict(full,dailyReturn='0.1'),dict(full,valuationStatus='BAD')]:assert not validator.is_valid(x)
    if name=='Position':assert not validator.is_valid(dict(pos['examples'][1],adjustmentFlag=None))

# Optional Maven output. Read only explicit, cookie-free response evidence lines.
if len(sys.argv)>1:
    assert len(sys.argv)==2
    targets={'P001':'SummaryResult','P002':'PositionsResult','P004':'RealizedPnlResult'}
    for line in Path(sys.argv[1]).read_text(encoding='utf8',errors='replace').splitlines():
        label,_,body=line.partition(' ')
        if label not in targets:continue
        name=targets.pop(label)
        schema=dict(doc,**{'$ref':'#/components/schemas/'+name})
        Draft202012Validator(schema,format_checker=FormatChecker()).validate(
            dict(code=0,message='success',data=json.loads(body)))
        print('HTTP valid',name)
    assert not targets,targets
