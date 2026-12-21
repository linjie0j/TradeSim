"""Report measurements retained outside the repository by Phase 6.2."""
from collections import Counter
import json
from pathlib import Path
import statistics
import sys

root = Path(sys.argv[1])
app_logs = {
    'baseline': root / 'phase62-mix.log',
    'candidate': root / 'phase62-candidate.log',
    'paced-retry2': root / 'no-such-retry2-app.log',
    'paced-retry3': root / 'phase62-final.log',
}

def read_app(path):
    if path is None or not path.exists():
        return []
    return [tuple(map(int, line.split()[1:]))
            for line in path.read_text(errors='replace').splitlines()
            if line.startswith('METRIC ')]

def max_total(rows, key):
    return max((row.get(key, 0) for row in rows), default=0)

def pct(nums, p):
    nums = sorted(nums)
    if not nums:
        return None
    return round(nums[min(len(nums)-1, max(0, __import__('math').ceil(len(nums)*p)-1))], 2)

def pool_metrics(samples, osc):
    if not osc:
        return {}
    start, end = osc[0]['epoch'], osc[-1]['epoch']
    rows = [r for r in samples if start <= r[0]/1000 <= end]
    data = dict(max_time_wait=max_total(osc, 'timeWait'), max_established=max_total(osc, 'established'),
                max_trx=max_total(osc, 'transactions'), max_lock_wait=max_total(osc, 'lockWaits'),
                max_client_rss_mib=max_total(osc, 'clientRssMiB'))
    if end > start:
        data['client_avg_cores'] = round((osc[-1]['clientCpuSeconds'] - osc[0]['clientCpuSeconds'])/(end-start), 3)
        if 'systemIdleTicks' in osc[-1]:
            idle, kernel, user = (osc[-1][k] - osc[0][k] for k in
                                  ('systemIdleTicks', 'systemKernelTicks', 'systemUserTicks'))
            data['host_cpu_pct'] = round(100 * (1-idle/(kernel+user)), 2) if kernel+user else None
    if len(rows) >= 2:
        a, b = rows[0], rows[-1]
        data.update(hikari_peak_active=max(r[4] for r in rows), hikari_peak_waiting=max(r[6] for r in rows),
                    hikari_final_active=b[4], hikari_final_waiting=b[6],
                    app_avg_cores=round((b[1]-a[1])/1_000_000/(b[0]-a[0]), 3),
                    heap_peak_mib=round(max(r[2] for r in rows)/2**20, 2),
                    gc_count=sum(b[i]-a[i] for i in range(10, len(b), 2)),
                    gc_ms=sum(b[i]-a[i] for i in range(11, len(b), 2)))
    return data

summary = {}
for profile, app in app_logs.items():
    samples = read_app(app)
    result = {}
    for i in range(1, 11):
        name = f'G{i:02d}'
        suffix = {
            'candidate': '-candidate',
            'paced-retry2': '-retry2',
            'paced-retry3': '-retry3',
        }.get(profile, '')
        path = root / (name + suffix + '.json')
        if not path.exists():
            continue
        d = json.loads(path.read_text('utf8'))
        by_path = {}
        for row in d['observations']:
            if not row['warmup']:
                by_path.setdefault(row['role'] + ':' + row['route'], []).append(row)
        result[name] = dict(metrics=d['metrics'], system=pool_metrics(samples, d['monitor']),
                            routes={k: dict(n=len(v), outcomes=Counter(r['kind'] for r in v),
                                            p50=pct([r['elapsedMs'] for r in v if r['kind']=='success'], .50),
                                            p95=pct([r['elapsedMs'] for r in v if r['kind']=='success'], .95))
                                    for k,v in by_path.items()})
    summary[profile] = result
print(json.dumps(summary, indent=2))
