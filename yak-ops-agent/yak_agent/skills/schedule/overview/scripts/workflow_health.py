"""Aggregate workflow health inside the sandbox.

The script pages through the window (newest first), builds daily failure
trends, finds stuck instances, ranks failing workflow definitions and the
slowest successful runs. Only the compact conclusion is printed; instance
rows never enter the conversation.
"""

import json
from datetime import UTC, datetime, timedelta, timezone

import yak_agent_sdk as sdk

ARGS = globals().get("ARGS", {})

_UTC = UTC
_CST = timezone(timedelta(hours=8))
_MAX_INSTANCES = 2000
_PAGE_SIZE = 50
_MAX_OUTPUT_CHARS = 4000
_STUCK_STATES = frozenset({"RUNNING_EXECUTION", "SUBMITTED_SUCCESS"})
_STOP_STATES = frozenset({"STOP", "PAUSE", "READY_STOP", "READY_PAUSE"})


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


def _emit(payload, list_keys):
    for key in list_keys:
        items = payload.get(key) or []
        while items and len(json.dumps(payload, ensure_ascii=False)) > _MAX_OUTPUT_CHARS:
            items.pop()
            payload["truncated"] = True
    print(json.dumps(payload, ensure_ascii=False))


def _rate(numerator, denominator):
    return round(numerator / denominator, 3) if denominator else None


def _duration_minutes(row):
    start = _parse_utc(row.get("startTime"))
    end = _parse_utc(row.get("endTime"))
    if start is None or end is None:
        return None
    return max(0, int((end - start).total_seconds() // 60))


def _workflow_names():
    names = {}
    try:
        for page_no in range(1, 6):
            page = sdk.list_workflows(page_no=page_no, page_size=_PAGE_SIZE) or {}
            batch = page.get("totalList") or []
            for item in batch:
                code = item.get("code")
                if code is not None:
                    names[str(code)] = item.get("name")
            if len(batch) < _PAGE_SIZE:
                break
    except Exception:  # noqa: BLE001 - names are decorative, counts still work
        return names
    return names


days = _bounded(ARGS.get("days"), 7, 1, 30)
stuck_minutes = _bounded(ARGS.get("stuckMinutes"), 60, 1, 10080)
top = _bounded(ARGS.get("top"), 10, 1, 20)
now = datetime.now(_UTC)
since = now - timedelta(days=days)

rows = []
scanned = 0
total = None
complete = False
page_no = 1
while scanned < _MAX_INSTANCES:
    page = sdk.list_workflow_instances(page_no=page_no, page_size=_PAGE_SIZE) or {}
    if isinstance(page.get("total"), int):
        total = page["total"]
    batch = page.get("totalList") or []
    if not batch:
        complete = True
        break
    stop = False
    for row in batch:
        scanned += 1
        start = _parse_utc(row.get("startTime"))
        if start is not None and start < since:
            stop = True
            break
        rows.append((row, start))
    if stop:
        complete = True
        break
    if len(batch) < _PAGE_SIZE:
        complete = True
        break
    page_no += 1

counts = {
    "total": 0,
    "success": 0,
    "failure": 0,
    "running": 0,
    "submitted": 0,
    "stopped": 0,
    "other": 0,
}
trend = {}
stuck = []
failures = {}
durations = []

for row, start in rows:
    state = str(row.get("state") or "")
    counts["total"] += 1
    if state == "SUCCESS":
        counts["success"] += 1
    elif state == "FAILURE":
        counts["failure"] += 1
    elif state == "RUNNING_EXECUTION":
        counts["running"] += 1
    elif state == "SUBMITTED_SUCCESS":
        counts["submitted"] += 1
    elif state in _STOP_STATES:
        counts["stopped"] += 1
    else:
        counts["other"] += 1

    if start is not None:
        day = start.astimezone(_CST).strftime("%Y-%m-%d")
        bucket = trend.setdefault(day, {"day": day, "total": 0, "success": 0, "failure": 0})
        bucket["total"] += 1
        if state == "SUCCESS":
            bucket["success"] += 1
        if state == "FAILURE":
            bucket["failure"] += 1
        if state in _STUCK_STATES:
            elapsed = int((now - start).total_seconds() // 60)
            if elapsed >= stuck_minutes:
                stuck.append(
                    {
                        "id": row.get("id"),
                        "name": row.get("name"),
                        "state": state,
                        "startedAt": _format_cst(start),
                        "elapsedMinutes": elapsed,
                    }
                )

    if state == "FAILURE":
        code = str(row.get("workflowDefinitionCode") or "")
        failures[code] = failures.get(code, 0) + 1
    if state == "SUCCESS":
        duration = _duration_minutes(row)
        if duration is not None:
            durations.append(
                {
                    "id": row.get("id"),
                    "name": row.get("name"),
                    "durationMinutes": duration,
                }
            )

names = _workflow_names()
for bucket in trend.values():
    bucket["failureRate"] = _rate(bucket["failure"], bucket["success"] + bucket["failure"])

start_local = since.astimezone(_CST).date()
today_local = now.astimezone(_CST).date()
day_cursor = start_local
while day_cursor <= today_local:
    key = day_cursor.strftime("%Y-%m-%d")
    trend.setdefault(
        key,
        {"day": key, "total": 0, "success": 0, "failure": 0, "failureRate": None},
    )
    day_cursor += timedelta(days=1)

stuck.sort(key=lambda item: (-item["elapsedMinutes"], str(item["id"])))
durations.sort(key=lambda item: (-item["durationMinutes"], str(item["id"])))
failure_rank = sorted(failures.items(), key=lambda item: (-item[1], item[0]))

payload = {
    "windowDays": days,
    "since": _format_cst(since),
    "stuckMinutes": stuck_minutes,
    "scanned": scanned,
    "total": total,
    "coverage": {"complete": complete, "scanned": scanned, "total": total},
    "counts": counts,
    "successRate": _rate(counts["success"], counts["success"] + counts["failure"]),
    "trend": [trend[key] for key in sorted(trend)],
    "stuckCount": len(stuck),
    "stuck": stuck[:top],
    "topFailures": [
        {"code": code, "workflow": names.get(code) or code, "count": count}
        for code, count in failure_rank[:top]
    ],
    "topDurations": durations[:top],
    "truncated": not complete or len(stuck) > top or len(failure_rank) > top,
}

_emit(payload, ["stuck", "topDurations", "topFailures"])
