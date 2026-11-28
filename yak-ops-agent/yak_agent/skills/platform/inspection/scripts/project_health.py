"""Cross-domain health report: data-sync task instances and workflow instances.

Detection is deterministic. Each domain is aggregated separately (failure rate,
success-only p50/p95, stuck, retries, last success, previous-window baseline),
then one global summary and a cross-domain ranking are printed. The model only
explains findings and writes the narrative; it never pages through instances.
"""

import json
import math
from datetime import UTC, datetime, timedelta, timezone

import yak_agent_sdk as sdk

ARGS = globals().get("ARGS", {})

_UTC = UTC
_CST = timezone(timedelta(hours=8))
_MAX_INSTANCES = 2000
_PAGE_SIZE = 50
_MAX_OUTPUT_CHARS = 4000
_SHORT_FAILURE_SECONDS = 60
_SYNC_STUCK_STATES = frozenset({"RUNNING_EXECUTION", "NEED_FAULT_TOLERANCE"})
_WORKFLOW_STUCK_STATES = frozenset({"RUNNING_EXECUTION", "SUBMITTED_SUCCESS"})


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
    for key in list_keys:
        items = payload.get(key) or []
        while items and len(json.dumps(payload, ensure_ascii=False)) > _MAX_OUTPUT_CHARS:
            items.pop()
            payload["truncated"] = True
            payload["itemsTruncated"] = True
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
        "retries": 0,
        "durations": [],
        "lastSuccess": None,
        "name": None,
    }


def _fetch_sync_instances():
    rows = []
    fetched = 0
    total = None
    page_no = 1
    while fetched < _MAX_INSTANCES:
        page = sdk.list_sync_instances(page_no=page_no, page_size=_PAGE_SIZE) or {}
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
    return rows, fetched, total


def _fetch_workflow_instances(baseline_since):
    rows = []
    fetched = 0
    page_no = 1
    while fetched < _MAX_INSTANCES:
        page = sdk.list_workflow_instances(page_no=page_no, page_size=_PAGE_SIZE) or {}
        batch = page.get("totalList") or []
        if not batch:
            break
        budget = _MAX_INSTANCES - fetched
        for row in batch[:budget]:
            fetched += 1
            rows.append(row)
        if len(batch) < _PAGE_SIZE:
            break
        # Ordered by start_time desc: once the page is older than the baseline
        # the following pages cannot contribute. `total` counts the whole
        # history, so it cannot be used to detect window truncation.
        for row in reversed(batch):
            start = _parse_utc(row.get("startTime"))
            if start is not None:
                if start < baseline_since:
                    return rows, fetched, fetched >= _MAX_INSTANCES
                break
        page_no += 1
    return rows, fetched, fetched >= _MAX_INSTANCES


def _workflow_meta():
    """Map workflowDefinitionCode -> {name, owner} for display and alerts."""
    meta = {}
    fetched = 0
    page_no = 1
    while fetched < _MAX_INSTANCES:
        page = sdk.list_workflows(page_no=page_no, page_size=_PAGE_SIZE) or {}
        batch = page.get("totalList") or []
        if not batch:
            break
        for row in batch:
            code = str(row.get("code") or "")
            if code:
                meta[code] = {"name": row.get("name"), "owner": row.get("userName")}
        fetched += len(batch)
        if len(batch) < _PAGE_SIZE:
            break
        page_no += 1
    return meta


def _sync_task_owners(workflow_meta):
    """Map sync task id -> its workflow definition owner."""
    owners = {}
    fetched = 0
    page_no = 1
    while fetched < _MAX_INSTANCES:
        page = sdk.list_sync_tasks(page_no=page_no, page_size=_PAGE_SIZE) or {}
        batch = page.get("totalList") or []
        if not batch:
            break
        for row in batch:
            task_id = str(row.get("id") or "")
            code = str(row.get("workflowCode") or "")
            owner = (workflow_meta.get(code) or {}).get("owner")
            if task_id and owner:
                owners[task_id] = owner
        fetched += len(batch)
        if len(batch) < _PAGE_SIZE:
            break
        page_no += 1
    return owners


def _collect(rows, current_since, baseline_since, now, stuck_minutes, *, kind):
    current = {}
    baseline = {}
    for row in rows:
        start = _parse_utc(row.get("startTime"))
        if start is None or start < baseline_since:
            continue
        if kind == "workflow":
            key = str(row.get("workflowDefinitionCode") or "unknown")
            name = row.get("name")
            state = str(row.get("state") or "")
            retries = 1 if int(row.get("runTimes") or 0) > 1 else 0
            stuck_states = _WORKFLOW_STUCK_STATES
            count_short_failures = False
        else:
            key = str(row.get("definitionId") or row.get("taskName") or "unknown")
            name = row.get("taskName")
            state = str(row.get("status") or "")
            retries = 0
            stuck_states = _SYNC_STUCK_STATES
            count_short_failures = True
        stats = (current if start >= current_since else baseline).setdefault(key, _bucket())
        stats["name"] = name or stats["name"]
        stats["runs"] += 1
        if retries:
            stats["retries"] += 1
        end = _parse_utc(row.get("endTime"))
        if end is None:
            stats["unfinished"] += 1
            elapsed = (now - start).total_seconds()
            if elapsed >= stuck_minutes * 60 and state in stuck_states:
                stats["stuck"] += 1
            continue
        seconds = (end - start).total_seconds()
        if seconds < 0:
            continue
        if state == "SUCCESS":
            stats["durations"].append(seconds)
            stats["success"] += 1
            if stats["lastSuccess"] is None or end > stats["lastSuccess"]:
                stats["lastSuccess"] = end
        elif state == "FAILURE":
            stats["failure"] += 1
            if count_short_failures and seconds < _SHORT_FAILURE_SECONDS:
                stats["shortFailures"] += 1
        else:
            stats["other"] += 1
    return current, baseline


def _score(stats, base, *, now, kind):
    finished = len(stats["durations"])
    counted = stats["success"] + stats["failure"]
    failure_rate = stats["failure"] / counted if counted else 0.0
    base_counted = (base["success"] + base["failure"]) if base else 0
    base_rate = base["failure"] / base_counted if base_counted else None
    durations = sorted(stats["durations"])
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
    if stats["stuck"]:
        score -= min(20, stats["stuck"] * 10)
        findings.append("STUCK")
    if stats["runs"] and (
        stats["lastSuccess"] is None or (now - stats["lastSuccess"]).total_seconds() >= 24 * 3600
    ):
        score -= 20
        findings.append("NO_SUCCESS")
    if kind == "sync" and stats["shortFailures"] >= 3:
        score -= min(10, (stats["shortFailures"] - 2) * 3)
        findings.append("FLAPPING")
    if kind == "workflow" and stats["retries"] >= 3:
        score -= 10
        findings.append("RETRY_HEAVY")
    if finished and finished < 3:
        findings.append("LOW_SAMPLE")

    score = max(0, min(100, score))
    return {
        "score": score,
        "grade": "healthy" if score >= 90 else "watch" if score >= 70 else "risk",
        "runs": stats["runs"],
        "successes": stats["success"],
        "failures": stats["failure"],
        "failureRate": round(failure_rate, 3),
        "p50Seconds": p50,
        "p95Seconds": p95,
        "baselineFailureRate": None if base_rate is None else round(base_rate, 3),
        "baselineP95Seconds": base_p95,
        "stuck": stats["stuck"],
        "retries": stats["retries"],
        "lastSuccess": _format_cst(stats["lastSuccess"]),
        "findings": sorted(set(findings)),
        "sample": finished < 3,
    }


def _items(current, baseline, *, domain, kind, now, names=None, owners=None):
    names = names or {}
    owners = owners or {}
    items = []
    for key, stats in current.items():
        item = _score(stats, baseline.get(key), now=now, kind=kind)
        meta = names.get(key) or {}
        item.update(
            {
                "domain": domain,
                "objectId": key,
                "name": meta.get("name") or stats["name"],
                "owner": owners.get(key) or meta.get("owner"),
            }
        )
        items.append(item)
    for key, stats in baseline.items():
        if key in current or stats["runs"] == 0:
            continue
        meta = names.get(key) or {}
        item = {
            "domain": domain,
            "objectId": key,
            "name": meta.get("name") or stats["name"],
            "owner": owners.get(key) or meta.get("owner"),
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
            "retries": 0,
            "lastSuccess": _format_cst(stats["lastSuccess"]),
            "findings": ["NO_RUNS"],
            "sample": True,
        }
        items.append(item)
    return items


days = _bounded(ARGS.get("days"), 7, 1, 30)
limit = _bounded(ARGS.get("limit"), 20, 1, 50)
stuck_minutes = _bounded(ARGS.get("stuckMinutes"), 60, 1, 10080)
_MAX_INSTANCES = _bounded(ARGS.get("maxInstances"), _MAX_INSTANCES, 100, 5000)
_MAX_OUTPUT_CHARS = _bounded(ARGS.get("maxOutputChars"), _MAX_OUTPUT_CHARS, 2000, 16000)

now = datetime.now(_UTC)
current_since = now - timedelta(days=days)
baseline_since = current_since - timedelta(days=days)

sync_rows, sync_scanned, sync_total = _fetch_sync_instances()
workflow_rows, workflow_scanned, workflow_capped = _fetch_workflow_instances(baseline_since)
workflow_meta = _workflow_meta()
sync_task_owners = _sync_task_owners(workflow_meta)

# Data-sync runs are workflow instances too; the sync section reports their
# task instances, so exclude the parent workflows here to avoid double counts.
sync_workflow_ids = {
    str(row.get("workflowInstanceId")) for row in sync_rows if row.get("workflowInstanceId")
}
workflow_rows = [row for row in workflow_rows if str(row.get("id")) not in sync_workflow_ids]

sync_current, sync_baseline = _collect(
    sync_rows, current_since, baseline_since, now, stuck_minutes, kind="sync"
)
workflow_current, workflow_baseline = _collect(
    workflow_rows, current_since, baseline_since, now, stuck_minutes, kind="workflow"
)

sync_items = _items(
    sync_current,
    sync_baseline,
    domain="data-sync",
    kind="sync",
    now=now,
    owners=sync_task_owners,
)
workflow_items = _items(
    workflow_current,
    workflow_baseline,
    domain="schedule",
    kind="workflow",
    now=now,
    names=workflow_meta,
)

summary = {}
for key, items in (("dataSync", sync_items), ("schedule", workflow_items)):
    counts = {"healthy": 0, "watch": 0, "risk": 0}
    for item in items:
        counts[item["grade"]] += 1
    summary[key] = counts
summary["total"] = {
    key: summary["dataSync"][key] + summary["schedule"][key] for key in ("healthy", "watch", "risk")
}

sync_complete = not (
    sync_scanned >= _MAX_INSTANCES or (sync_total is not None and sync_total > sync_scanned)
)
schedule_complete = not workflow_capped
truncated = not sync_complete or not schedule_complete

items = sorted(sync_items + workflow_items, key=lambda item: (item["score"], item["name"] or ""))
items_truncated = len(items) > limit
if items_truncated:
    truncated = True

_emit(
    {
        "windowDays": days,
        "since": _format_cst(current_since),
        "baselineSince": _format_cst(baseline_since),
        "stuckMinutes": stuck_minutes,
        "scanned": {
            "dataSync": sync_scanned,
            "schedule": workflow_scanned,
        },
        "coverage": {
            "dataSync": {"scanned": sync_scanned, "complete": sync_complete},
            "schedule": {"scanned": workflow_scanned, "complete": schedule_complete},
        },
        "overlapRisk": not sync_complete,
        "itemsTruncated": items_truncated,
        "truncated": truncated,
        "summary": summary,
        "items": items[:limit],
    },
    ["items"],
)
