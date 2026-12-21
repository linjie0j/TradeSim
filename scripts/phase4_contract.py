"""Validate only explicitly marked, cookie-free Spring HTTP responses."""
import sys,json
from pathlib import Path
from jsonschema import Draft202012Validator,FormatChecker
from openapi_spec_validator import validate
if not __debug__: raise RuntimeError("assertions required")
doc=json.loads(Path('docs/api/v0.10.0-portfolio-api.openapi.json').read_text(encoding='utf8'))
validate(doc)
seen=set()
count=0
for line in Path(sys.argv[1]).read_text(encoding='utf8',errors='replace').splitlines():
    if not line.startswith('P4HTTP '):continue
    _,path,raw=line.split(' ',2)
    endpoint=path.split('?')[0]
    schema=doc['paths']['/api/v1'+endpoint]['get']['responses']['200']['content']['application/json']['schema']
    response=json.loads(raw)
    Draft202012Validator(dict(doc,**schema),format_checker=FormatChecker()).validate(response)
    d=response['data']
    count+=1
    if endpoint.endswith('history'):
        points=d['points']
        if not points:seen.add('empty')
        if any(x['dataGap'] for x in points):seen.add('gap')
        if any(x['dailyEstimated'] for x in points):seen.add('estimated')
        if any(x['returnStartDate'] and x['dailyReturn'] is None for x in points):seen.add('baseline')
        if any(x['dailyReturn'] for x in points):seen.add('curve')
    elif endpoint.endswith('allocation'):
        seen.add('zero' if d['totalAssets']=='0.0000' else 'complete' if d['allocationComplete'] else 'missing')
    elif d['dailyReturn'] is not None:seen.add('summary')
print('HTTP',count,sorted(seen))
assert len(seen)==9
