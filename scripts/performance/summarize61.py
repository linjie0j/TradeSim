"""Summarize Phase 6.1 JMeter results and time-aligned resource samples."""
import csv
import json
import sys
from collections import Counter
from pathlib import Path
from math import ceil
from statistics import mean


def whole_run(root, name):
    with (root / f"{name}.jtl").open(encoding="utf8") as source:
        rows = list(csv.DictReader(source))
    result = {}
    duration = (max(int(r["timeStamp"]) + int(r["elapsed"]) for r in rows)
                - min(int(r["timeStamp"]) for r in rows)) / 1000
    def stats(values):
        if not values:
            return [None] * 6
        ordered = sorted(values)
        return [round(mean(ordered), 2), *[ordered[ceil(len(ordered)*p/100)-1]
                                          for p in (50, 90, 95, 99)], ordered[-1]]
    for group in ("ordinary", "heavy"):
        selected = [row for row in rows if row["label"].startswith(group + "/")]
        successful = sorted(int(row["elapsed"]) for row in selected if row["success"] == "true")
        if selected:
            result[group] = dict(
                samples=len(selected), succeeded=len(successful),
                failed=len(selected)-len(successful), seconds=duration,
                qps=round(len(successful)/duration, 3) if duration else None,
                ms=stats(successful), ms_all=stats([int(row["elapsed"]) for row in selected]),
                p95=successful[(len(successful) * 95 + 99) // 100 - 1] if successful else None,
                codes=dict(Counter(row["responseCode"] + " " + row["responseMessage"] for row in selected)),
            )
    return result


def summarize(root):
    runs = [json.loads(path.read_text("utf8")) for path in sorted(root.glob("B*.json"))]
    baselines = {(run["name"].split("-")[0], run["n"]): run["groups"]["ordinary"]["ms"][3]
                 for run in runs if run["name"].startswith("B01")}
    sample_file = next(root.glob("monitor[0-9]*.csv"))
    with sample_file.open(encoding="utf8") as source:
        mysql = list(csv.DictReader(source))
    app = [list(map(int, line.split()[1:])) for line in
           (root / "phase61.log").read_text("utf8", errors="replace").splitlines()
           if line.startswith("METRIC ")]
    fields = ("time", "cpu", "heap", "threads", "active", "idle", "waiting", "calls", "acquire_ns", "timeouts")
    app = [dict(zip(fields, row)) for row in app]
    results = []
    whole = {run["name"]: whole_run(root, run["name"]) for run in runs}
    for run in runs:
        start, stop = run["start_ms"], run["stop_ms"]
        group = run["groups"]
        totals = sum(row["requests"] for row in group.values())
        heavy = group.get("heavy", {}).get("requests", 0)
        ordinary = group.get("ordinary")
        case = run["name"].split("-")[0]
        baseline = baselines.get(("B01basic" if case in ("B06", "B01basic") else "B01", run["n"]))
        delta = None if not ordinary or not baseline or ordinary["ms"][3] is None else round(
            100 * (ordinary["ms"][3] / baseline - 1), 2
        )
        session = [row for row in app if start <= row["time"] < stop]
        pre = [row for row in app if row["time"] <= start]
        post = [row for row in app if run["last_response_ms"] < row["time"] <= run["observed_ms"] + 1000]
        # Require a sample after the last response to bound pool drain time.
        drained = next((row["time"] - run["last_response_ms"] for row in post
                        if row["active"] == row["waiting"] == 0), None)
        checks = [row for row in mysql if start <= 1000 * int(row["time"]) < stop]
        complete = whole[run["name"]]
        base_name = ("B01basic" if case in ("B06", "B01basic") else "B01") + f"-{run['n']}"
        full_base = whole.get(base_name, {}).get("ordinary", {}).get("p95")
        full_p95 = complete.get("ordinary", {}).get("p95")
        results.append(dict(
            **run, ordinary_p95_delta=delta, heavy_pct=round(100 * heavy / totals, 2) if totals else None,
            whole_run=complete,
            warm_inclusive_p95_delta=round(100 * (full_p95 / full_base - 1), 2) if full_p95 and full_base else None,
            app_samples=len(session), mysql_samples=len(checks),
            active=max((m["active"] for m in session), default=None),
            waiting=max((m["waiting"] for m in session), default=None),
            timeouts=session[-1]["timeouts"] - pre[-1]["timeouts"] if session and pre else None,
            transactions=max((int(m["transactions"]) for m in checks), default=None),
            waits=max((int(m["waits"]) for m in checks), default=None),
            drain_ms=drained,
            probe_ms=run["observed_ms"] - run["last_response_ms"],
        ))
    return results


if __name__ == "__main__":
    root = Path(sys.argv[1])
    data = summarize(root)
    # A failed probe can leave a complete JTL without an accompanying case JSON.
    unmatched = {path.stem: whole_run(root, path.stem) for path in root.glob("B*.jtl")
                 if not path.with_suffix(".json").exists()}
    (root / "unmatched-jtl.json").write_text(json.dumps(unmatched, indent=2), "utf8")
    (root / "mixed-summary.json").write_text(json.dumps(data, indent=2), "utf8")
