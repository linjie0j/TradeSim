"""Small SVG charts from measured intervals (no raw account data)."""
from lab import root
import csv
data=list(csv.DictReader((root/'results.csv').open()))
def chart(rows,title,x,output):
 width=930
 s=['<svg xmlns="http://www.w3.org/2000/svg" width="930" height="480" viewBox="0 0 930 480" font-family="Segoe UI, sans-serif" fill="#13243e">',
 '<rect width="930" height="480" fill="#f7fafc"/>',f'<text x="34" y="38" font-size="21" font-weight="bold">{title}</text>']
 for j,(field,label,color) in enumerate([('effective','Successful requests / second','#006d77'),('p95','P95 latency (ms)','#b25216')]):
  y=206+j*205
  v=[float(r[field]) for r in rows]
  def xy(i,r):return 66+806*i/(len(v)-1),y-102*r/max(1,max(v))
  s.append(f'<text x="34" y="{y-132}" fill="{color}" font-size="16">{label}</text>')
  for k in (0,.5,1):
   s.append(f'<path stroke="#d8e2ec" d="M66 {y-k*102} h806"/>')
  points=' '.join('%g,%g'%xy(i,r) for i,r in enumerate(v))
  s.append(f'<polyline points="{points}" stroke="{color}" stroke-width="3" fill="none"/>')
  for i,r in enumerate(v):
   a,b=xy(i,r)
   s.append(f'<circle cx="{a}" cy="{b}" r="3" fill="{color}"/>')
   if len(v)<8 or i%5==0 or i==len(v)-1:
    s.append(f'<text x="{a}" y="{b-10}" font-size="12" text-anchor="middle">{r:g}</text>')
    s.append(f'<text x="{a}" y="{y+20}" font-size="12" text-anchor="middle">{x(rows[i])}</text>')
 s.append('</svg>')
 (root/output).write_text('\n'.join(s))
chart(sorted([r for r in data if r['name'].startswith('step') and r['api']=='ALL'],key=lambda r:int(r['n'])),'TradeSim / load steps    ·    100 threads uses portfolio endpoints only',lambda r:r['n']+' threads','steps.svg')
mins=[r for r in data if r['api'].startswith('minute')]
if len(mins)>1:chart(mins,'TradeSim / 6 threads    ·    600 ms think time',lambda r:r['api'][-2:]+' min','stability.svg')