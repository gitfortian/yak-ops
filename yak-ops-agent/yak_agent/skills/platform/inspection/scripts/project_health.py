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


def _grade(score):
    return "healthy" if score >= 90 else "watch" if score >= 70 else "risk"


def _short(value, limit=200):
    if value is None:
        return None
    text = str(value)
    return text if len(text) <= limit else text[: limit - 1] + "…"


def _optional_call(name, **kwargs):
    """Call an optional readonly SDK helper; older SDKs may not ship it."""
    fn = getattr(sdk, name, None)
    if not callable(fn):
        return None, None
    try:
        return fn(**kwargs), None
    except Exception as ex:  # a broken optional source must not break the report
        return None, f"{type(ex).__name__}: {_short(ex, 160)}"


def _quality_signal(overview):
    total_exec = _bounded(overview.get("executionCount"), 0, 0, 10**9)
    passed = _bounded(overview.get("passedExecutionCount"), 0, 0, 10**9)
    red = _bounded(overview.get("redExecutionCount"), 0, 0, 10**9)
    orange = _bounded(overview.get("orangeExecutionCount"), 0, 0, 10**9)
    check_failed = _bounded(overview.get("checkFailedExecutionCount"), 0, 0, 10**9)
    active = _bounded(overview.get("activeExecutionCount"), 0, 0, 10**9)
    detected = _bounded(overview.get("detectedRuleCount"), 0, 0, 10**9)
    unconfigured = _bounded(overview.get("unconfiguredTableCount"), 0, 0, 10**9)
    unenabled = _bounded(overview.get("unenabledRuleTableCount"), 0, 0, 10**9)
    monitor_missing = _bounded(overview.get("monitorMissingTableCount"), 0, 0, 10**9)
    alert_missing = _bounded(overview.get("alertMissingMonitorCount"), 0, 0, 10**9)
    gap_tables = unconfigured + unenabled + monitor_missing

    score = 100
    findings = []
    if total_exec == 0:
        score -= 20
        findings.append("QUALITY_NEVER_RUN")
    if check_failed:
        score -= min(40, check_failed * 10)
        findings.append("QUALITY_CHECK_FAILED")
    if red:
        score -= min(40, red * 15)
        findings.append("QUALITY_RED")
    if orange:
        score -= min(20, orange * 5)
        findings.append("QUALITY_ORANGE")
    if gap_tables:
        score -= min(15, gap_tables * 5)
        findings.append("QUALITY_CONFIG_GAP")
    if alert_missing:
        score -= min(10, alert_missing * 5)
        findings.append("QUALITY_ALERT_MISSING")
    score = max(0, min(100, score))
    failures = red + orange + check_failed
    failure_rate = round(failures / total_exec, 3) if total_exec else 0.0
    item = {
        "domain": "data-quality",
        "objectId": "quality-overview",
        "name": "数据质量概览",
        "owner": None,
        "score": score,
        "grade": _grade(score),
        "runs": total_exec,
        "successes": passed,
        "failures": failures,
        "failureRate": failure_rate,
        "p50Seconds": None,
        "p95Seconds": None,
        "baselineFailureRate": None,
        "baselineP95Seconds": None,
        "stuck": 0,
        "retries": 0,
        "lastSuccess": None,
        "findings": sorted(set(findings)),
        "sample": total_exec == 0 or detected < 3,
        "problemTables": _bounded(overview.get("problemTableCount"), 0, 0, 10**9),
        "activeExecutions": active,
    }
    recent = []
    for row in (overview.get("recentProblems") or [])[:3]:
        if not isinstance(row, dict):
            continue
        recent.append(
            {
                "executionNo": row.get("executionNo"),
                "monitorName": row.get("monitorName"),
                "tableName": row.get("tableName") or row.get("tableCnName"),
                "checkResult": row.get("checkResult"),
                "executionStatus": row.get("executionStatus"),
                "finishedAt": row.get("finishedAt"),
                "errorMessage": _short(row.get("errorMessage"), 160),
            }
        )
    signal = {
        "executionCount": total_exec,
        "passedExecutionCount": passed,
        "redExecutionCount": red,
        "orangeExecutionCount": orange,
        "checkFailedExecutionCount": check_failed,
        "activeExecutionCount": active,
        "detectedRuleCount": detected,
        "ruleCount": _bounded(overview.get("ruleCount"), 0, 0, 10**9),
        "enabledRuleCount": _bounded(overview.get("enabledRuleCount"), 0, 0, 10**9),
        "monitorCount": _bounded(overview.get("monitorCount"), 0, 0, 10**9),
        "publishedTableCount": _bounded(overview.get("publishedTableCount"), 0, 0, 10**9),
        "configuredTableCount": _bounded(overview.get("configuredTableCount"), 0, 0, 10**9),
        "problemTableCount": _bounded(overview.get("problemTableCount"), 0, 0, 10**9),
        "unconfiguredTableCount": unconfigured,
        "unenabledRuleTableCount": unenabled,
        "monitorMissingTableCount": monitor_missing,
        "alertMissingMonitorCount": alert_missing,
        "passRate": overview.get("passRate"),
        "findings": item["findings"],
        "recentProblems": recent,
    }
    return item, signal


def _service_range(days):
    if days <= 1:
        return "24h"
    if days <= 7:
        return "7d"
    return "30d"


def _service_signal(overview, range_value, unread, unread_error, events):
    api_total = _bounded(overview.get("apiTotal"), 0, 0, 10**9)
    running = _bounded(overview.get("runningApis"), 0, 0, 10**9)
    stopped = _bounded(overview.get("stoppedApis"), 0, 0, 10**9)
    total_calls = _bounded(overview.get("totalCalls"), 0, 0, 10**9)
    success_calls = _bounded(overview.get("successCalls"), 0, 0, 10**9)
    failure_calls = _bounded(overview.get("failureCalls"), 0, 0, 10**9)
    unread_count = _bounded(unread, 0, 0, 10**9) if unread is not None else 0

    score = 100
    findings = []
    if total_calls:
        rate = failure_calls / total_calls
        if failure_calls:
            score -= min(40, max(1, round(rate * 40)))
            findings.append("API_FAILURE_RATE")
    elif api_total:
        score -= 10
        findings.append("API_NO_TRAFFIC")
    if unread_error:
        score -= 10
        findings.append("API_ALERT_STATUS_UNAVAILABLE")
    elif unread_count:
        score -= min(20, unread_count * 5)
        findings.append("API_UNREAD_ALERTS")
    if api_total == 0:
        findings.append("NO_APIS")
    score = max(0, min(100, score))
    failure_rate = round(failure_calls / total_calls, 3) if total_calls else 0.0
    item = {
        "domain": "data-service",
        "objectId": "data-service-overview",
        "name": "数据服务概览",
        "owner": None,
        "score": score,
        "grade": _grade(score),
        "runs": total_calls,
        "successes": success_calls,
        "failures": failure_calls,
        "failureRate": failure_rate,
        "p50Seconds": None,
        "p95Seconds": None,
        "baselineFailureRate": None,
        "baselineP95Seconds": None,
        "stuck": 0,
        "retries": 0,
        "lastSuccess": None,
        "findings": sorted(set(findings)),
        "sample": success_calls < 3,
        "unreadAlerts": unread_count,
        "apiTotal": api_total,
        "runningApis": running,
        "stoppedApis": stopped,
    }
    recent_alerts = []
    for row in ((events or {}).get("totalList") or [])[:3]:
        if not isinstance(row, dict):
            continue
        recent_alerts.append(
            {
                "id": row.get("id"),
                "apiId": row.get("apiId"),
                "apiName": row.get("apiName"),
                "ruleName": row.get("ruleName"),
                "metric": row.get("metric"),
                "observedValue": row.get("observedValue"),
                "thresholdValue": row.get("thresholdValue"),
                "message": _short(row.get("message"), 160),
                "createTime": row.get("createTime"),
            }
        )
    signal = {
        "range": range_value,
        "apiTotal": api_total,
        "runningApis": running,
        "stoppedApis": stopped,
        "totalCalls": total_calls,
        "successCalls": success_calls,
        "failureCalls": failure_calls,
        "successRate": overview.get("successRate"),
        "averageDurationMs": overview.get("averageDurationMs"),
        "unreadAlerts": None if unread_error else unread_count,
        "unreadError": unread_error,
        "findings": item["findings"],
        "recentAlerts": recent_alerts,
    }
    return item, signal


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

quality_overview, quality_error = _optional_call("get_data_quality_overview")
quality_items = []
quality_signals = {}
if quality_overview is not None:
    quality_item, quality_signals["dataQuality"] = _quality_signal(quality_overview)
    quality_items.append(quality_item)
elif quality_error:
    quality_signals["dataQuality"] = {"unavailable": quality_error}

service_range = _service_range(days)
service_overview, service_error = _optional_call("get_data_service_overview", range=service_range)
service_items = []
service_signals = {}
service_events_error = None
if service_overview is not None:
    unread, unread_error = _optional_call("get_data_service_alert_unread_count")
    if unread is None and not unread_error:
        unread_error = "unavailable"
    alert_events, service_events_error = _optional_call(
        "list_data_service_alert_events", acknowledged=False, page_no=1, page_size=5
    )
    service_item, service_signals["dataService"] = _service_signal(
        service_overview, service_range, unread, unread_error, alert_events
    )
    if service_events_error:
        service_signals["dataService"]["eventsError"] = service_events_error
    service_items.append(service_item)
elif service_error:
    service_signals["dataService"] = {"unavailable": service_error}

summary = {}
summary_domains = [
    ("dataSync", sync_items),
    ("schedule", workflow_items),
    ("dataQuality", quality_items),
    ("dataService", service_items),
]
for key, domain_items in summary_domains:
    if key in ("dataQuality", "dataService") and not domain_items:
        continue
    counts = {"healthy": 0, "watch": 0, "risk": 0}
    for item in domain_items:
        counts[item["grade"]] += 1
    summary[key] = counts
summary["total"] = {
    key: sum(summary[name][key] for name, _items_ in summary_domains if name in summary)
    for key in ("healthy", "watch", "risk")
}

sync_complete = not (
    sync_scanned >= _MAX_INSTANCES or (sync_total is not None and sync_total > sync_scanned)
)
schedule_complete = not workflow_capped
truncated = not sync_complete or not schedule_complete

scanned = {"dataSync": sync_scanned, "schedule": workflow_scanned}
coverage = {
    "dataSync": {"scanned": sync_scanned, "complete": sync_complete},
    "schedule": {"scanned": workflow_scanned, "complete": schedule_complete},
}
if quality_items:
    scanned["dataQuality"] = 1
    coverage["dataQuality"] = {"scanned": 1, "complete": True}
elif quality_error:
    coverage["dataQuality"] = {"scanned": 0, "complete": False}
if service_items:
    scanned["dataService"] = 1
    coverage["dataService"] = {"scanned": 1, "complete": True}
elif service_error:
    coverage["dataService"] = {"scanned": 0, "complete": False}

signals = {}
if quality_signals:
    signals["dataQuality"] = quality_signals["dataQuality"]
if service_signals:
    signals["dataService"] = service_signals["dataService"]

items = sorted(
    sync_items + workflow_items + quality_items + service_items,
    key=lambda item: (item["score"], item["name"] or ""),
)
items_truncated = len(items) > limit
if items_truncated:
    truncated = True

payload = {
    "windowDays": days,
    "since": _format_cst(current_since),
    "baselineSince": _format_cst(baseline_since),
    "stuckMinutes": stuck_minutes,
    "scanned": scanned,
    "coverage": coverage,
    "overlapRisk": not sync_complete,
    "itemsTruncated": items_truncated,
    "truncated": truncated,
    "summary": summary,
    "items": items[:limit],
}
if signals:
    payload["signals"] = signals

_emit(payload, ["items"])
