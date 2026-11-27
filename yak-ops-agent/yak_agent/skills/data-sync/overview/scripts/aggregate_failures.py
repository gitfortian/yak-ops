"""Aggregate failed data-sync instances by day, hour or task.

The full instance list stays in the sandbox: the script pages through the
window, groups counts, and optionally samples the first 20 logs to classify
root causes. Only the aggregated result is printed.
"""

import json
from datetime import UTC, datetime, timedelta, timezone

import yak_agent_sdk as sdk

ARGS = globals().get("ARGS", {})

_UTC = UTC
_CST = timezone(timedelta(hours=8))
_MAX_INSTANCES = 500
_MAX_LOGS = 20
_PAGE_SIZE = 50
_MAX_OUTPUT_CHARS = 4000
_GROUP_BY = {"day", "hour", "task"}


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


def _truthy(value):
    return str(value).strip().lower() in ("1", "true", "yes", "y")


def classify(evidence):
    text = evidence.lower()
    if "duplicate key" in text or "duplicate entry" in text or "unique constraint" in text:
        return "唯一约束冲突"
    if (
        "connection refused" in text
        or "timeout" in text
        or "timed out" in text
        or "connect" in text
    ):
        return "连接失败/超时"
    if "checkpoint" in text:
        return "checkpoint 失败"
    if "flink cdc" in text:
        return "Flink CDC 作业失败"
    if "skew" in text:
        return "数据倾斜"
    return "未分类"


def first_evidence(lines):
    for line in lines:
        if "Caused by" in line:
            return line.strip()
    for line in reversed(lines):
        if "ERROR" in line:
            return line.strip()
    return ""


def group_key(row, start, group_by):
    if group_by == "task":
        return str(row.get("taskName") or row.get("definitionId") or "未知任务")
    local = start.astimezone(_CST)
    if group_by == "hour":
        return local.strftime("%Y-%m-%d %H:00")
    return local.strftime("%Y-%m-%d")


group_by = str(ARGS.get("groupBy") or "day").strip().lower()
if group_by not in _GROUP_BY:
    print(json.dumps({"error": "groupBy 必须是 day、hour 或 task"}, ensure_ascii=False))
    raise SystemExit(0)
days = _bounded(ARGS.get("days"), 7, 1, 30)
top = _bounded(ARGS.get("top"), 10, 1, 20)
classify_causes = _truthy(ARGS.get("classify"))

since = datetime.now(_UTC) - timedelta(days=days)
instances = []
fetched = 0
total = None
truncated = False

page_no = 1
while fetched < _MAX_INSTANCES:
    page = (
        sdk.list_sync_instances(
            status="FAILURE",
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
        instances.append((row, start))
    if len(rows) < _PAGE_SIZE:
        break
    page_no += 1

truncated = total > fetched if total is not None else fetched >= _MAX_INSTANCES

counts = {}
for row, start in instances:
    key = group_key(row, start, group_by)
    counts[key] = counts.get(key, 0) + 1
ranked = sorted(counts.items(), key=lambda item: (-item[1], item[0]))
if len(ranked) > top:
    truncated = True

payload = {
    "windowDays": days,
    "since": _format_cst(since),
    "groupBy": group_by,
    "analyzed": len(instances),
    "truncated": truncated,
    "groups": [{"key": key, "count": count} for key, count in ranked[:top]],
}

if classify_causes and instances:
    sampled = instances[:_MAX_LOGS]
    causes = {}
    for row, _start in sampled:
        try:
            log = sdk.download_task_log(task_instance_id=int(row.get("id"))) or ""
        except Exception:
            causes["未分类"] = causes.get("未分类", 0) + 1
            continue
        cause = classify(first_evidence(log.splitlines()))
        causes[cause] = causes.get(cause, 0) + 1
    payload["causeSample"] = len(sampled)
    payload["causeTruncated"] = len(instances) > len(sampled)
    payload["topCauses"] = [
        {"cause": cause, "count": count}
        for cause, count in sorted(causes.items(), key=lambda item: (-item[1], item[0]))
    ]

_emit(payload, ["groups", "topCauses"])
