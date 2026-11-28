"""Inspection alerts: choose findings, render a payload and post it to a webhook.

Alert delivery is deliberately independent from the inspector: the report is
already written and deduped, so a failing webhook must never lose the report.
The state entry keeps `lastAlertedAt` to suppress repeated ongoing alerts for
the configured cooldown window.
"""

from __future__ import annotations

import json
import urllib.error
import urllib.parse
import urllib.request
from datetime import UTC, datetime, timedelta
from typing import Any

ALERT_FORMATS = frozenset({"generic", "wecom", "dingtalk"})
_SEVERITY_RANK = {"medium": 1, "high": 2}
_MAX_TEXT_BYTES = 3800
_MAX_FIELD_CHARS = 120


class AlertError(RuntimeError):
    """Raised when the webhook rejects or cannot receive the alert."""


def _parse_time(value: Any) -> datetime | None:
    if not isinstance(value, str) or not value:
        return None
    try:
        parsed = datetime.fromisoformat(value.replace("Z", "+00:00"))
    except ValueError:
        return None
    return parsed if parsed.tzinfo else parsed.replace(tzinfo=UTC)


def select_findings(
    report: dict[str, Any],
    *,
    min_severity: str = "high",
    cooldown_minutes: int = 1440,
    now: datetime | None = None,
) -> list[dict[str, Any]]:
    """Return new/ongoing findings that should be alerted now.

    New findings always pass. Ongoing findings pass when they have never been
    alerted or the last alert is older than the cooldown.
    """
    threshold = _SEVERITY_RANK.get(min_severity)
    if threshold is None:
        raise ValueError(f"min_severity must be one of {sorted(_SEVERITY_RANK)}")
    now = now or datetime.now(UTC)
    cooldown = timedelta(minutes=max(0, int(cooldown_minutes)))
    selected: list[dict[str, Any]] = []
    for status in ("new", "ongoing"):
        for entry in report.get(status) or []:
            rank = _SEVERITY_RANK.get(str(entry.get("severity") or ""))
            if rank is None or rank < threshold:
                continue
            if status == "ongoing":
                last = _parse_time(entry.get("lastAlertedAt"))
                if last is not None and now - last < cooldown:
                    continue
            selected.append(dict(entry, status=status))
    return selected


def mark_alerted(
    state: dict[str, dict[str, Any]],
    findings: list[dict[str, Any]],
    *,
    now: datetime | None = None,
) -> None:
    """Record a successful delivery on the state entries (mutates in place)."""
    stamp = (now or datetime.now(UTC)).isoformat()
    for entry in findings:
        key = str(entry.get("key") or "")
        if key and key in state:
            state[key]["lastAlertedAt"] = stamp


def _evidence(entry: dict[str, Any]) -> str:
    evidence = entry.get("evidence") or {}
    parts = []
    if evidence.get("failureRate") is not None:
        parts.append(f"失败率 {evidence['failureRate']}")
    if evidence.get("p95Seconds") is not None:
        parts.append(f"p95 {evidence['p95Seconds']}s")
    if evidence.get("stuck"):
        parts.append(f"挂起 {evidence['stuck']}")
    if evidence.get("retries"):
        parts.append(f"重试 {evidence['retries']}")
    if evidence.get("lastSuccess"):
        parts.append(f"最近成功 {evidence['lastSuccess']}")
    return " / ".join(parts)


_CAVEAT_FINDINGS = frozenset({"LOW_SAMPLE"})


def _safe(value: Any, limit: int = _MAX_FIELD_CHARS) -> str:
    """Collapse whitespace and neutralize markdown/HTML in backend-provided names."""
    text = " ".join(str(value or "").split())
    if len(text) > limit:
        text = text[:limit] + "…"
    return (
        text.replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("[", "(")
        .replace("]", ")")
    )


def _group_findings(findings: list[dict[str, Any]]) -> list[dict[str, Any]]:
    """Collapse multiple findings on one object into a single alert item."""
    groups: dict[tuple[str, str], dict[str, Any]] = {}
    for entry in findings:
        object_key = (str(entry.get("domain") or ""), str(entry.get("objectId") or ""))
        group = groups.get(object_key)
        if group is None:
            group = {
                "domain": entry.get("domain"),
                "objectId": entry.get("objectId"),
                "name": entry.get("name"),
                "owner": entry.get("owner"),
                "severity": entry.get("severity"),
                "status": entry.get("status"),
                "firstSeen": entry.get("firstSeen"),
                "evidence": entry.get("evidence") or {},
                "findings": [],
            }
            groups[object_key] = group
        finding = str(entry.get("finding") or "")
        if finding and finding not in group["findings"]:
            group["findings"].append(finding)
        if _SEVERITY_RANK.get(str(entry.get("severity")), 0) > _SEVERITY_RANK.get(
            str(group.get("severity")), 0
        ):
            group["severity"] = entry.get("severity")
            group["evidence"] = entry.get("evidence") or {}
        if entry.get("status") == "new":
            group["status"] = "new"
        if not group.get("owner") and entry.get("owner"):
            group["owner"] = entry.get("owner")
        first = entry.get("firstSeen")
        if first and (not group.get("firstSeen") or first < group["firstSeen"]):
            group["firstSeen"] = first
    return list(groups.values())


def build_payload(
    report: dict[str, Any],
    findings: list[dict[str, Any]],
    *,
    max_items: int = 10,
) -> dict[str, Any]:
    limit = max(1, int(max_items))
    groups = _group_findings(findings)
    items = groups[:limit]
    return {
        "projectCode": report.get("projectCode"),
        "generatedAt": report.get("generatedAt"),
        "windowDays": report.get("windowDays"),
        "since": report.get("since"),
        "summary": report.get("summary") or {},
        "coverage": report.get("coverage") or {},
        "overlapRisk": bool(report.get("overlapRisk")),
        "itemsTruncated": bool(report.get("itemsTruncated")),
        "findingsTotal": len(findings),
        "objectsTotal": len(groups),
        "objectsOmitted": max(0, len(groups) - len(items)),
        "findings": [
            {
                "status": entry.get("status"),
                "severity": entry.get("severity"),
                "domain": entry.get("domain"),
                "name": entry.get("name"),
                "objectId": entry.get("objectId"),
                "finding": ", ".join(
                    [name for name in entry["findings"] if name not in _CAVEAT_FINDINGS]
                    or entry["findings"]
                ),
                "owner": entry.get("owner"),
                "evidence": entry.get("evidence") or {},
                "evidenceText": _evidence(entry),
                "firstSeen": entry.get("firstSeen"),
            }
            for entry in items
        ],
    }


def _fit_bytes(text: str, limit: int = _MAX_TEXT_BYTES) -> str:
    raw = text.encode("utf-8")
    if len(raw) <= limit:
        return text
    return raw[:limit].decode("utf-8", errors="ignore") + "\n...(已截断，完整内容见巡检报告)"


def render_text(payload: dict[str, Any]) -> str:
    summary = payload.get("summary") or {}
    lines = [
        f"### yak-ops 巡检告警 · 项目 {payload.get('projectCode')}",
        f"时间：{payload.get('generatedAt')}；窗口：最近 {payload.get('windowDays')} 天",
        f"新增 {summary.get('new', 0)} / 持续 {summary.get('ongoing', 0)} / "
        f"恢复 {summary.get('resolved', 0)} / 待确认 {summary.get('unknown', 0)}",
    ]
    if payload.get("overlapRisk"):
        lines.append("⚠️ 同步扫描不完整，调度段可能仍包含未排除的同步工作流")
    if payload.get("itemsTruncated"):
        lines.append("⚠️ 异常条目超过上限，缺失项未判定为已恢复")
    lines.append("")
    for item in payload.get("findings") or []:
        owner = f"负责人 {_safe(item['owner'])}" if item.get("owner") else "负责人未提供"
        evidence = f" · {item['evidenceText']}" if item.get("evidenceText") else ""
        lines.append(
            f"- [{_safe(item.get('severity'))}][{_safe(item.get('status'))}] "
            f"{_safe(item.get('domain'))} · {_safe(item.get('name'))} "
            f"({_safe(item.get('objectId'))}) · {_safe(item.get('finding'))} · {owner}{evidence}"
        )
    omitted = int(payload.get("objectsOmitted") or 0)
    if omitted:
        lines.append(f"- 另有 {omitted} 个对象未在告警中展开，见巡检报告")
    return _fit_bytes("\n".join(lines))


def build_request_body(payload: dict[str, Any], fmt: str) -> dict[str, Any]:
    if fmt not in ALERT_FORMATS:
        raise ValueError(f"alert format must be one of {sorted(ALERT_FORMATS)}")
    text = render_text(payload)
    if fmt == "wecom":
        return {"msgtype": "markdown", "markdown": {"content": text}}
    if fmt == "dingtalk":
        return {
            "msgtype": "markdown",
            "markdown": {"title": "yak-ops 巡检告警", "text": text},
        }
    return {"text": text, "data": payload}


def send_alert(
    webhook: str,
    payload: dict[str, Any],
    *,
    fmt: str = "generic",
    timeout: int = 10,
) -> str:
    """Post the alert; return the response body (truncated) on success."""
    parsed = urllib.parse.urlparse(str(webhook or "").strip())
    if parsed.scheme not in ("http", "https") or not parsed.netloc:
        raise AlertError("alert webhook must be an http(s) URL")
    webhook = parsed.geturl()
    body = build_request_body(payload, fmt)
    request = urllib.request.Request(
        webhook,
        data=json.dumps(body, ensure_ascii=False).encode("utf-8"),
        headers={"Content-Type": "application/json"},
        method="POST",
    )
    try:
        with urllib.request.urlopen(request, timeout=timeout) as response:
            raw = response.read().decode("utf-8", errors="replace")
    except urllib.error.HTTPError as ex:
        detail = ex.read().decode("utf-8", errors="replace")[:300]
        raise AlertError(f"HTTP {ex.code}: {detail}") from ex
    except urllib.error.URLError as ex:
        raise AlertError(f"cannot reach alert webhook: {ex.reason}") from ex
    if fmt in ("wecom", "dingtalk"):
        try:
            data = json.loads(raw)
        except json.JSONDecodeError as ex:
            raise AlertError(f"non-JSON webhook response: {raw[:200]}") from ex
        if int(data.get("errcode") or 0) != 0:
            raise AlertError(f"webhook errcode={data.get('errcode')} errmsg={data.get('errmsg')}")
    return raw[:500]
