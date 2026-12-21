"""Run the Phase 6.1 read-only campaign on the guarded Phase 6 lab."""
import csv
import json
import math
import statistics
from collections import Counter

from bench import routes
from probe import call, login, pw
from seed import db, connect, q, root, subprocess, os, time


def step(group, label):
    return f"{group}:{label}:{routes[label]}"


def percentiles(values):
    values = sorted(values)
    if not values:
        return [None] * 6
    return [round(statistics.mean(values), 2), *[
        values[math.ceil(len(values) * percentile / 100) - 1]
        for percentile in (50, 90, 95, 99)
    ], values[-1]]


def run_case(jmeter, plan, name, n, steps):
    ramp, warm, window, think = max(2, n // 8), 8, 20, 30
    jtl = root / f"{name}.jtl"
    assert not jtl.exists()
    command = [
        "java", "-Xms64m", "-Xmx384m", "-XX:ActiveProcessorCount=4", "-jar", str(jmeter),
        "-n", "-t", str(plan), "-l", str(jtl), "-j", str(root / f"{name}.log"),
        f"-Jn={n}", f"-Jramp={ramp}", f"-Jduration={ramp + warm + window}", f"-Jthink={think}",
    ]
    env = dict(os.environ, BENCH_PASSWORD=pw(), P61_STEPS=",".join(steps))
    with (root / f"{name}.out").open("x") as output:
        subprocess.run(command, env=env, stdout=output, stderr=subprocess.STDOUT, check=True)
    with jtl.open(encoding="utf8") as source:
        rows = list(csv.DictReader(source))
    first = min(int(row["timeStamp"]) for row in rows)
    start = first + 1000 * (ramp + warm)
    stop = start + window * 1000
    formal = [r for r in rows if start <= int(r["timeStamp"]) < stop]
    groups = {}
    for group in ("ordinary", "heavy"):
        samples = [r for r in formal if r["label"].startswith(group + "/")]
        if not samples:
            continue
        success = [r for r in samples if r["success"] == "true"]
        groups[group] = dict(
            requests=len(samples), success=len(success), failed=len(samples) - len(success),
            qps=len(success) / window, ms=percentiles([int(r["elapsed"]) for r in success]),
            ms_all=percentiles([int(r["elapsed"]) for r in samples]),
            codes=dict(Counter(r["responseCode"] + " " + r["responseMessage"] for r in samples)),
            endpoints=dict(Counter(r["label"] for r in samples)),
        )
    errors = [r for r in rows if r["success"] != "true"]
    recovery = []
    try:
        cookie = login(20)
    except Exception as ex:
        cookie = None
        recovery.append(dict(label="login", ok=False, ms=None, error=type(ex).__name__))
    if cookie:
        for label in ("balance", "positions", "orders", "P001"):
            now = time.perf_counter()
            try:
                data, _ = call(routes[label], cookie=cookie)
            except Exception as ex:
                recovery.append(dict(label=label, ok=False,
                                     ms=round((time.perf_counter() - now) * 1000, 2),
                                     error=type(ex).__name__))
            else:
                recovery.append(dict(label=label, ok=data is not None,
                                     ms=round((time.perf_counter() - now) * 1000, 2),
                                     error=None))
    end = max(int(r["timeStamp"]) + int(r["elapsed"]) for r in rows)
    result = dict(name=name, n=n, ramp=ramp, warm=warm, window=window, think=think,
                  start_ms=start, stop_ms=stop, last_response_ms=end, observed_ms=int(time.time() * 1000),
                  groups=groups, full_errors=len(errors), recovery=recovery, steps=steps)
    (root / f"{name}.json").write_text(json.dumps(result, indent=2), encoding="utf8")
    print(name, {g: (x["requests"], x["failed"], x["ms"][3]) for g, x in groups.items()},
          recovery, flush=True)
    return bool(errors) or any(not item["ok"] for item in recovery)


def main():
    assert root.name == "tradesim_p61"
    connect(11973, db).close()
    assert q("select count(*) from trade_execution where account_id=3207000000") == ((100000,),)
    jmeter = root.parent / "tradesim_p6/apache-jmeter-5.6.3/bin/ApacheJMeter.jar"
    assert jmeter.is_file() and (root / "app.pid").is_file()
    from pathlib import Path
    labs = Path("scripts/performance")
    plan = root / "mixed61.jmx"
    with plan.open("x", encoding="utf8") as output:
        output.write((labs / "local.jmx").read_text("utf8").replace("http.groovy", "mixed61.groovy"))
    ordinary = [step("ordinary", x) for x in ("P001", "P004")]
    heavy = [step("heavy", x) for x in ("P001", "P004")]
    basic = [step("ordinary", x) for x in ("balance", "positions", "orders")]
    cases = {
        "B01": ordinary, "B01basic": basic, "B02": heavy,
        "B03": ordinary * 9 + heavy, "B04": ordinary * 4 + heavy,
        "B05": [value for pair in zip(ordinary, heavy) for value in pair],
        "B06": basic + heavy,
    }
    saturated = set()
    for n in (10, 20, 50):
        for name, steps in cases.items():
            if name in saturated:
                continue
            if run_case(jmeter, plan, f"{name}-{n}", n, steps):
                saturated.add(name)
                (root / "pressure-stop.txt").open("a", encoding="utf8").write(
                    f"{name} stopped above {n} threads after a sampler error or recovery failure\n"
                )


if __name__ == "__main__":
    main()
