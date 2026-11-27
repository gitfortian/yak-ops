"""Rank finished data-sync instances by duration inside the sandbox.

The list endpoint returns UTC ``startTime``/``endTime`` strings and no
duration, so the script pages through finished instances, computes the
duration itself, and prints only a compact ranking. Unfinished instances are
counted separately and never participate in the ranking.
"""

import json
from datetime import UTC, datetime, timedelta, timezone

import yak_agent_sdk as sdk

ARGS = globals().get("ARGS", {})

_UTC = UTC
_CST = timezone(timedelta(hours=8))
_MAX_INSTANCES = 500
_PAGE_SIZE = 50
_MAX_OUTPUT_CHARS = 4000


def _bounded(value, default, low, high):
    try:
        return max(low, min(high, int(value)))
    except (TypeError, ValueError):
        return default


def _emit(payload, list_keys):
    """Trim list fields until the JSON conclusion fits the output budget."""
    for key in list_keys:
        items = payload.get(key) or []
        while items and len(json.dumps(payload, ensure_ascii=False)) > _MAX_OUTPUT_CHARS:
            items.pop()
            payload["truncated"] = True
    print(json.dumps(payload, ensure_ascii=False))


def _parse_utc(value):
    try:
        return datetime.strptime(str(value), "%Y-%m-%d %H:%M:%S").replace(tzinfo=_UTC)
    except (TypeError, ValueError):
        return None


def _format_cst(value):
    return value.astimezone(_CST).strftime("%Y-%m-%d %H:%M:%S") if value else None


def _format_duration(seconds):
    total = int(round(seconds))
    hours, rest = divmod(total, 3600)
    minutes, secs = divmod(rest, 60)
    if hours:
        return f"{hours}h {minutes}m {secs}s"
    if minutes:
        return f"{minutes}m {secs}s"
    return f"{secs}s"


status = str(ARGS.get("status") or "SUCCESS")
days = _bounded(ARGS.get("days"), 7, 1, 30)
top = _bounded(ARGS.get("top"), 5, 1, 20)
task_code = ARGS.get("taskCode")

since = datetime.now(_UTC) - timedelta(days=days)
finished = []
unfinished = 0
fetched = 0
total = None
truncated = False

page_no = 1
while fetched < _MAX_INSTANCES:
    page = (
        sdk.list_sync_instances(
            status=status,
            task_code=int(task_code) if task_code else None,
            page_no=page_no,
            page_size=_PAGE_SIZE,
        )
        or {}
    )
    if isinstance(page.get("total"), int):
        total = page["total"]
    rows = page.get("totalList") or []
    if not rows:
        break
    budget = _MAX_INSTANCES - fetched
    for row in rows[:budget]:
        fetched += 1
        start = _parse_utc(row.get("startTime"))
        if start is None or start < since:
            continue
        end = _parse_utc(row.get("endTime"))
        if end is None:
            unfinished += 1
            continue
        seconds = (end - start).total_seconds()
        if seconds < 0:
            continue
        finished.append(
            {
                "instanceId": row.get("id"),
                "taskName": row.get("taskName"),
                "endTime": _format_cst(end),
                "durationSeconds": int(seconds),
                "duration": _format_duration(seconds),
            }
        )
    if len(rows) < _PAGE_SIZE:
        break
    page_no += 1

truncated = total > fetched if total is not None else fetched >= _MAX_INSTANCES

finished.sort(key=lambda item: item["durationSeconds"], reverse=True)
_emit(
    {
        "windowDays": days,
        "since": _format_cst(since),
        "status": status,
        "analyzed": len(finished),
        "unfinished": unfinished,
        "truncated": truncated,
        "top": finished[:top],
    },
    ["top"],
)
