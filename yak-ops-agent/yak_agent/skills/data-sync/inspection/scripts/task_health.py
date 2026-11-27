"""Task-level health report for recent data-sync instances.

Detection is deterministic: per-task failure rate, p50/p95 duration, stuck
instances, short-lived failures and a baseline comparison against the previous
window. The model only explains the findings and writes the narrative report;
it never pages through instances or logs itself.
"""

import json
import math
from datetime import UTC, datetime, timedelta, timezone

import yak_agent_sdk as sdk

ARGS = globals().get("ARGS", {})

_UTC = UTC
_CST = timezone(timedelta(hours=8))
_MAX_INSTANCES = 500
_PAGE_SIZE = 50
_MAX_OUTPUT_CHARS = 4000
_SHORT_FAILURE_SECONDS = 60

_STUCK_STATUSES = frozenset({"RUNNING_EXECUTION", "NEED_FAULT_TOLERANCE"})


def _bounded(value, default, low, high):
    try:
        return max(low, min(high, int(value)))
    except (TypeError, ValueError):
        return default


def _parse_utc(value):
    try:
        return datetime.strptime(str(value), "%Y-%m-%d %H:%M:%S").replace(tzinfo=_UTC)
    except (TypeError, ValueError):
        return None


def _format_cst(value):
    return value.astimezone(_CST).strftime("%Y-%m-%d %H:%M:%S") if value else None


def _percentile(values, ratio):
    if not values:
        return None
    index = min(len(values) - 1, max(0, math.ceil(ratio * len(values)) - 1))
    return int(values[index])


def _emit(payload, list_keys):
    """Trim list fields until the JSON conclusion fits the output budget."""
    for key in list_keys:
        items = payload.get(key) or []
        while items and len(json.dumps(payload, ensure_ascii=False)) > _MAX_OUTPUT_CHARS:
            items.pop()
            payload["truncated"] = True
    print(json.dumps(payload, ensure_ascii=False))


def _bucket():
    return {
        "runs": 0,
        "success": 0,
        "failure": 0,
        "other": 0,
        "unfinished": 0,
        "stuck": 0,
        "shortFailures": 0,
        "durations": [],
        "lastSuccess": None,
        "taskName": None,
    }


days = _bounded(ARGS.get("days"), 7, 1, 30)
limit = _bounded(ARGS.get("limit"), 20, 1, 50)
stuck_minutes = _bounded(ARGS.get("stuckMinutes"), 60, 1, 10080)
task_code = ARGS.get("taskCode")
try:
    task_code = int(task_code) if task_code else None
except (TypeError, ValueError):
    print(json.dumps({"error": "taskCode 必须是整数"}, ensure_ascii=False))
    raise SystemExit(0) from None

now = datetime.now(_UTC)
current_since = now - timedelta(days=days)
baseline_since = current_since - timedelta(days=days)

rows = []
fetched = 0
total = None
page_no = 1
while fetched < _MAX_INSTANCES:
    page = (
        sdk.list_sync_instances(
            task_code=task_code,
            page_no=page_no,
            page_size=_PAGE_SIZE,
        )
        or {}
    )
    if isinstance(page.get("total"), int):
        total = page["total"]
    batch = page.get("totalList") or []
    if not batch:
        break
    budget = _MAX_INSTANCES - fetched
    for row in batch[:budget]:
        fetched += 1
        rows.append(row)
    if len(batch) < _PAGE_SIZE:
        break
    page_no += 1

truncated = total > fetched if total is not None else fetched >= _MAX_INSTANCES

current = {}
baseline = {}
for row in rows:
    start = _parse_utc(row.get("startTime"))
    if start is None or start < baseline_since:
        continue
    key = str(row.get("definitionId") or row.get("taskName") or "unknown")
    bucket = current if start >= current_since else baseline
    stats = bucket.setdefault(key, _bucket())
    stats["taskName"] = row.get("taskName") or stats["taskName"]
    stats["runs"] += 1
    end = _parse_utc(row.get("endTime"))
    status = str(row.get("status") or "")
    if end is None:
        stats["unfinished"] += 1
        elapsed = (now - start).total_seconds()
        if elapsed >= stuck_minutes * 60 and status in _STUCK_STATUSES:
            stats["stuck"] += 1
        continue
    seconds = (end - start).total_seconds()
    if seconds < 0:
        continue
    if status == "SUCCESS":
        # Only successful runs shape the duration baseline; stopped/failed
        # runs are short for unrelated reasons and would skew p95.
        stats["durations"].append(seconds)
        stats["success"] += 1
        if stats["lastSuccess"] is None or end > stats["lastSuccess"]:
            stats["lastSuccess"] = end
    elif status == "FAILURE":
        stats["failure"] += 1
        if seconds < _SHORT_FAILURE_SECONDS:
            stats["shortFailures"] += 1
    else:
        stats["other"] += 1


def _score_task(cur, base):
    finished = len(cur["durations"])
    counted = cur["success"] + cur["failure"]
    failure_rate = cur["failure"] / counted if counted else 0.0
    base_counted = (base["success"] + base["failure"]) if base else 0
    base_rate = base["failure"] / base_counted if base_counted else None
    durations = sorted(cur["durations"])
    p50 = _percentile(durations, 0.5)
    p95 = _percentile(durations, 0.95)
    base_p95 = _percentile(sorted(base["durations"]), 0.95) if base and base["durations"] else None

    score = 100
    findings = []
    if failure_rate:
        score -= min(40, max(1, round(failure_rate * 40)))
        findings.append("FAILURE_RATE")
    if base_rate is not None and failure_rate - base_rate > 0.10:
        score -= 10
        findings.append("FAILURE_RATE_UP")
    if base_p95 is not None and p95 is not None:
        if p95 > base_p95 * 1.5:
            score -= 15
            findings.append("DURATION_REGRESSION")
        elif p95 > base_p95 * 1.2:
            score -= 8
            findings.append("DURATION_REGRESSION")
    if cur["stuck"]:
        score -= min(20, cur["stuck"] * 10)
        findings.append("STUCK")
    if cur["runs"] and (
        cur["lastSuccess"] is None or (now - cur["lastSuccess"]).total_seconds() >= 24 * 3600
    ):
        score -= 20
        findings.append("NO_SUCCESS")
    if cur["shortFailures"] >= 3:
        score -= min(10, (cur["shortFailures"] - 2) * 3)
        findings.append("FLAPPING")
    if finished and finished < 3:
        findings.append("LOW_SAMPLE")

    score = max(0, min(100, score))
    grade = "healthy" if score >= 90 else "watch" if score >= 70 else "risk"
    return {
        "taskCode": None,
        "taskName": cur["taskName"],
        "score": score,
        "grade": grade,
        "runs": cur["runs"],
        "successes": cur["success"],
        "failures": cur["failure"],
        "failureRate": round(failure_rate, 3),
        "p50Seconds": p50,
        "p95Seconds": p95,
        "baselineFailureRate": None if base_rate is None else round(base_rate, 3),
        "baselineP95Seconds": base_p95,
        "stuck": cur["stuck"],
        "lastSuccess": _format_cst(cur["lastSuccess"]),
        "findings": sorted(set(findings)),
        "sample": finished < 3,
    }


tasks = []
for key, cur in current.items():
    item = _score_task(cur, baseline.get(key))
    item["taskCode"] = key
    tasks.append(item)

# A task that only ran in the baseline window has gone silent.
for key, base in baseline.items():
    if key in current or base["runs"] == 0:
        continue
    tasks.append(
        {
            "taskCode": key,
            "taskName": base["taskName"],
            "score": 60,
            "grade": "watch",
            "runs": 0,
            "successes": 0,
            "failures": 0,
            "failureRate": 0.0,
            "p50Seconds": None,
            "p95Seconds": None,
            "baselineFailureRate": None,
            "baselineP95Seconds": None,
            "stuck": 0,
            "lastSuccess": _format_cst(base["lastSuccess"]),
            "findings": ["NO_RUNS"],
            "sample": True,
        }
    )

summary = {"healthy": 0, "watch": 0, "risk": 0}
for item in tasks:
    summary[item["grade"]] += 1

if len(tasks) > limit:
    truncated = True
tasks.sort(key=lambda item: (item["score"], item["taskName"] or ""))
_emit(
    {
        "windowDays": days,
        "since": _format_cst(current_since),
        "baselineSince": _format_cst(baseline_since),
        "stuckMinutes": stuck_minutes,
        "scanned": fetched,
        "truncated": truncated,
        "summary": summary,
        "tasks": tasks[:limit],
    },
    ["tasks"],
)
