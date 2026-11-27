"""Find data-sync instances that started but never finished.

A stuck instance has a ``startTime`` and no ``endTime``; ``NEED_FAULT_TOLERANCE``
means paused/awaiting recovery, not failed. The script reports elapsed time in
minutes so the model can rank them without paging through instances in the
conversation.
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
_DEFAULT_STATUSES = ("RUNNING_EXECUTION", "NEED_FAULT_TOLERANCE")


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


def _parse_statuses(value):
    if isinstance(value, (list, tuple)):
        parts = [str(item) for item in value]
    else:
        parts = str(value or "").split(",")
    statuses = [part.strip() for part in parts if part.strip()]
    return list(dict.fromkeys(statuses)) or list(_DEFAULT_STATUSES)


min_minutes = _bounded(ARGS.get("minMinutes"), 60, 1, 10080)
limit = _bounded(ARGS.get("limit"), 20, 1, 50)
statuses = _parse_statuses(ARGS.get("statuses"))

now = datetime.now(_UTC)
stuck = []
fetched = 0
known_total = None

for status in statuses:
    page_no = 1
    while fetched < _MAX_INSTANCES:
        page = (
            sdk.list_sync_instances(
                status=status,
                page_no=page_no,
                page_size=_PAGE_SIZE,
            )
            or {}
        )
        if page_no == 1 and isinstance(page.get("total"), int):
            known_total = (known_total or 0) + page["total"]
        rows = page.get("totalList") or []
        if not rows:
            break
        budget = _MAX_INSTANCES - fetched
        for row in rows[:budget]:
            fetched += 1
            start = _parse_utc(row.get("startTime"))
            if start is None or _parse_utc(row.get("endTime")) is not None:
                continue
            elapsed = int((now - start).total_seconds() // 60)
            if elapsed < min_minutes:
                continue
            stuck.append(
                {
                    "instanceId": row.get("id"),
                    "taskName": row.get("taskName"),
                    "status": row.get("status") or status,
                    "startedAt": start.astimezone(_CST).strftime("%Y-%m-%d %H:%M:%S"),
                    "elapsedMinutes": elapsed,
                }
            )
        if len(rows) < _PAGE_SIZE:
            break
        page_no += 1
    if fetched >= _MAX_INSTANCES:
        break

truncated = True if fetched >= _MAX_INSTANCES else known_total is not None and known_total > fetched

stuck.sort(key=lambda item: item["elapsedMinutes"], reverse=True)
if len(stuck) > limit:
    truncated = True

_emit(
    {
        "thresholdMinutes": min_minutes,
        "statuses": statuses,
        "analyzed": fetched,
        "stuckCount": len(stuck),
        "truncated": truncated,
        "stuck": stuck[:limit],
    },
    ["stuck"],
)
