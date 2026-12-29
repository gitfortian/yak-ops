"""Deterministic inspection: run the health script, write artifacts, dedupe findings."""

from __future__ import annotations

import json
import logging
import time
from datetime import UTC, datetime
from pathlib import Path
from typing import Any

from yak_agent.audit import record_tool_call
from yak_agent.ptc import runner as ptc_runner
from yak_agent.service import persistence
from yak_agent.skill_packages import SkillPackageError, load_skill_packages

_LOGGER = logging.getLogger(__name__)
_SCRIPT_SKILL = "project-inspection"
_SCRIPT_NAME = "project_health.py"
_REPORT_RETENTION = 90
_STATE_TEMPLATE = "state-{project}.json"
# Item domains vs. coverage keys in the health payload.
_COVERAGE_KEYS = {
    "data-sync": "dataSync",
    "schedule": "schedule",
    "data-quality": "dataQuality",
    "data-service": "dataService",
}


class InspectionError(RuntimeError):
    """Base error for deterministic inspection runs."""


class InspectionUnavailable(InspectionError):
    """The sandbox backend or the inspection skill is not available."""


class InspectionFailed(InspectionError):
    """The health script failed or returned invalid output."""


def run_inspection(
    auth: Any,
    project_code: int,
    days: int = 7,
    *,
    workspace: Any | None = None,
    timeout_seconds: int = 240,
) -> dict[str, Any]:
    """Run project_health.py in the sandbox and return its parsed JSON."""
    if not ptc_runner.cocoon_available():
        raise InspectionUnavailable("deterministic inspection requires the cocoon sandbox")
    try:
        packages = {package.name: package for package in load_skill_packages()}
        package = packages[_SCRIPT_SKILL]
        source = package.script_source(_SCRIPT_NAME)
    except (KeyError, OSError, ValueError, SkillPackageError) as ex:
        raise InspectionUnavailable(f"inspection script is unavailable: {ex}") from ex

    args = {
        "days": max(1, min(30, int(days))),
        "limit": 50,
        "stuckMinutes": 60,
        # The host writes full artifacts; the model-facing script keeps 4000.
        "maxOutputChars": 12000,
    }
    code = f"ARGS = {args!r}\n{source}"
    started = time.monotonic()
    result = ptc_runner.run_analysis(
        code,
        timeout_seconds,
        workdir=workspace.root if workspace is not None else None,
        workspace=workspace,
        allow_unsafe=False,
        auth=auth,
        project_code=project_code,
    )
    duration_ms = int((time.monotonic() - started) * 1000)
    exit_code = int(result.get("exitCode", -1))
    error_text = (result.get("stderr") or result.get("stdout") or "")[:500]
    record_tool_call(
        "project_inspection",
        {"projectCode": project_code, "days": args["days"]},
        exit_code == 0,
        duration_ms,
        error=None if exit_code == 0 else error_text,
    )
    if exit_code != 0:
        raise InspectionFailed(f"inspection script failed (exit {exit_code}): {error_text}")
    try:
        payload = json.loads(result.get("stdout") or "")
    except json.JSONDecodeError as ex:
        raise InspectionFailed(f"inspection output is not JSON: {ex}") from ex
    if not isinstance(payload, dict):
        raise InspectionFailed("inspection output is not a JSON object")
    return payload


def _finding_entries(result: dict[str, Any], now: datetime) -> dict[str, dict[str, Any]]:
    entries: dict[str, dict[str, Any]] = {}
    stamp = now.isoformat()
    for item in result.get("items") or []:
        grade = item.get("grade")
        if grade not in {"watch", "risk"}:
            continue
        domain = str(item.get("domain") or "")
        object_id = str(item.get("objectId") or "")
        severity = "high" if grade == "risk" else "medium"
        evidence = {
            "score": item.get("score"),
            "grade": grade,
            "runs": item.get("runs"),
            "failureRate": item.get("failureRate"),
            "p95Seconds": item.get("p95Seconds"),
            "stuck": item.get("stuck"),
            "retries": item.get("retries"),
            "lastSuccess": item.get("lastSuccess"),
        }
        for key in (
            "problemTables",
            "activeExecutions",
            "apiTotal",
            "runningApis",
            "stoppedApis",
            "unreadAlerts",
        ):
            if item.get(key) is not None:
                evidence[key] = item[key]
        for finding in item.get("findings") or []:
            key = f"{domain}:{object_id}:{finding}"
            entries[key] = {
                "key": key,
                "domain": domain,
                "objectId": object_id,
                "name": item.get("name") or object_id,
                "owner": item.get("owner"),
                "finding": finding,
                "severity": severity,
                "grade": grade,
                "evidence": evidence,
                "firstSeen": stamp,
                "lastSeen": stamp,
            }
    return entries


def _can_resolve(result: dict[str, Any], domain: str) -> bool:
    if result.get("itemsTruncated"):
        return False
    coverage = result.get("coverage") or {}
    key = _COVERAGE_KEYS.get(domain, domain)
    return bool((coverage.get(key) or {}).get("complete"))


def build_report(
    result: dict[str, Any],
    previous: dict[str, dict[str, Any]] | None = None,
    *,
    now: datetime | None = None,
) -> tuple[dict[str, Any], dict[str, dict[str, Any]]]:
    """Compare this run with the previous state and build the report + new state."""
    now = now or datetime.now(UTC)
    stamp = now.isoformat()
    previous = previous or {}
    current = _finding_entries(result, now)

    new: list[dict[str, Any]] = []
    ongoing: list[dict[str, Any]] = []
    resolved: list[dict[str, Any]] = []
    unknown: list[dict[str, Any]] = []
    state: dict[str, dict[str, Any]] = {}

    for key, entry in current.items():
        prior = previous.get(key)
        if prior is None:
            item = dict(entry, status="new")
            new.append(item)
        else:
            item = dict(entry, status="ongoing", firstSeen=prior.get("firstSeen", stamp))
            if prior.get("lastAlertedAt"):
                item["lastAlertedAt"] = prior["lastAlertedAt"]
            ongoing.append(item)
        state[key] = dict(item)

    for key, prior in previous.items():
        if key in current:
            continue
        if _can_resolve(result, str(prior.get("domain") or "")):
            resolved.append(dict(prior, status="resolved"))
        else:
            unknown.append(dict(prior, status="unknown"))
            state[key] = dict(prior)

    report = {
        "generatedAt": stamp,
        "windowDays": result.get("windowDays"),
        "since": result.get("since"),
        "baselineSince": result.get("baselineSince"),
        "coverage": result.get("coverage") or {},
        "overlapRisk": bool(result.get("overlapRisk")),
        "itemsTruncated": bool(result.get("itemsTruncated")),
        "summary": {
            "new": len(new),
            "ongoing": len(ongoing),
            "resolved": len(resolved),
            "unknown": len(unknown),
        },
        "new": new,
        "ongoing": ongoing,
        "resolved": resolved,
        "unknown": unknown,
    }
    return report, state


def _evidence_text(entry: dict[str, Any]) -> str:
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
    if evidence.get("problemTables"):
        parts.append(f"问题表 {evidence['problemTables']}")
    if evidence.get("activeExecutions"):
        parts.append(f"执行中 {evidence['activeExecutions']}")
    if evidence.get("apiTotal") is not None:
        parts.append(
            f"API {evidence['apiTotal']}（运行 {evidence.get('runningApis', '—')} / "
            f"停用 {evidence.get('stoppedApis', '—')}）"
        )
    if evidence.get("unreadAlerts"):
        parts.append(f"未读告警 {evidence['unreadAlerts']}")
    return " / ".join(parts) or "—"


def _table(entries: list[dict[str, Any]]) -> list[str]:
    if not entries:
        return ["（无）", ""]
    lines = [
        "| 域 | 对象 | 负责人 | 级别 | 健康分 | 命中项 | 证据 |",
        "| --- | --- | --- | --- | --- | --- | --- |",
    ]
    for entry in entries:
        name = (
            str(entry.get("name") or entry.get("objectId") or "")
            .replace("|", "\\|")
            .replace("\n", " ")
        )
        owner = str(entry.get("owner") or "—").replace("|", "\\|")
        evidence = _evidence_text(entry).replace("|", "\\|")
        lines.append(
            f"| {entry.get('domain')} | {name} ({entry.get('objectId')}) | {owner} | "
            f"{entry.get('severity')} | {(entry.get('evidence') or {}).get('score')} | "
            f"{entry.get('finding')} | {evidence} |"
        )
    lines.append("")
    return lines


def render_markdown(report: dict[str, Any]) -> str:
    """Render the deterministic report; no model involved."""
    lines = [
        f"# 巡检报告 {report.get('generatedAt', '')}",
        "",
        f"- 项目：{report.get('projectCode')}",
        f"- 窗口：最近 {report.get('windowDays')} 天（{report.get('since')} 起，基线自 {report.get('baselineSince')}）",
        f"- 新增 {report['summary']['new']} / 持续 {report['summary']['ongoing']} / "
        f"恢复 {report['summary']['resolved']} / 待确认 {report['summary']['unknown']}",
    ]
    coverage = report.get("coverage") or {}
    for domain, data in coverage.items():
        lines.append(
            f"- 覆盖 {domain}：扫描 {data.get('scanned')} 条，"
            f"{'完整' if data.get('complete') else '已截断'}"
        )
    if report.get("overlapRisk"):
        lines.append("- ⚠️ 同步扫描不完整，调度段可能仍包含未排除的同步工作流，总计不是精确值")
    if report.get("itemsTruncated"):
        lines.append("- ⚠️ 异常条目超过上限，本次不对缺失项判定已恢复")
    lines.append("")

    for title, entries in (
        ("新增异常", report.get("new") or []),
        ("持续异常", report.get("ongoing") or []),
    ):
        lines.extend([f"## {title}", ""])
        lines.extend(_table(entries))

    lines.extend(["## 已恢复", ""])
    if report.get("resolved"):
        lines.extend(
            f"- {entry.get('domain')} · {entry.get('name')} ({entry.get('objectId')}) · "
            f"{entry.get('finding')}"
            for entry in report["resolved"]
        )
    else:
        lines.append("（无）")
    lines.append("")

    lines.extend(["## 无法判断", ""])
    if report.get("unknown"):
        lines.extend(
            f"- {entry.get('domain')} · {entry.get('name')} ({entry.get('objectId')}) · "
            f"{entry.get('finding')}（本次扫描不完整）"
            for entry in report["unknown"]
        )
    else:
        lines.append("（无）")
    lines.append("")
    lines.append("> 本报告由确定性脚本生成；建议与根因分析分开阅读，不把健康分当作失败原因。")
    return "\n".join(lines)


def read_state(report_dir: Path, project_code: int) -> dict[str, dict[str, Any]]:
    path = Path(report_dir) / _STATE_TEMPLATE.format(project=project_code)
    if not path.exists():
        return {}
    try:
        data = json.loads(path.read_text(encoding="utf-8"))
    except (OSError, json.JSONDecodeError) as ex:
        _LOGGER.warning("inspection state ignored (%s): %s", path, ex)
        return {}
    findings = data.get("findings")
    if not isinstance(findings, dict):
        return {}
    return {key: value for key, value in findings.items() if isinstance(value, dict)}


def _prune_reports(report_dir: Path, keep: int = _REPORT_RETENTION) -> None:
    reports = sorted(report_dir.glob("inspection-*.json"))
    for old in reports[:-keep] if len(reports) > keep else []:
        old.unlink(missing_ok=True)
        old.with_suffix(".md").unlink(missing_ok=True)


def write_state(
    report_dir: Path,
    project_code: int,
    state: dict[str, dict[str, Any]],
    *,
    now: datetime | None = None,
) -> str:
    """Atomically persist the dedupe/alert state for one project."""
    now = now or datetime.now(UTC)
    path = Path(report_dir) / _STATE_TEMPLATE.format(project=project_code)
    path.parent.mkdir(parents=True, exist_ok=True)
    persistence.write_atomic(
        path,
        json.dumps({"updatedAt": now.isoformat(), "findings": state}, ensure_ascii=False, indent=2),
    )
    return str(path)


def write_report(
    result: dict[str, Any],
    report: dict[str, Any],
    state: dict[str, dict[str, Any]],
    report_dir: Path,
    *,
    project_code: int,
    now: datetime | None = None,
) -> dict[str, str]:
    """Write JSON + Markdown artifacts and the dedupe state atomically."""
    now = now or datetime.now(UTC)
    directory = Path(report_dir)
    directory.mkdir(parents=True, exist_ok=True)
    stem = f"inspection-{project_code}-{now.strftime('%Y%m%dT%H%M%S%fZ')}"
    json_path = directory / f"{stem}.json"
    md_path = directory / f"{stem}.md"
    persistence.write_atomic(
        json_path,
        json.dumps({"result": result, "report": report}, ensure_ascii=False, indent=2),
    )
    persistence.write_atomic(md_path, render_markdown(report))
    state_path = write_state(directory, project_code, state, now=now)
    _prune_reports(directory)
    return {"json": str(json_path), "markdown": str(md_path), "state": state_path}


def run_and_report(
    auth: Any,
    project_code: int,
    days: int = 7,
    *,
    report_dir: Path = Path("reports/inspection"),
    workspace: Any | None = None,
) -> tuple[dict[str, Any], dict[str, Any], dict[str, str]]:
    """Run, dedupe against the previous state and write the artifacts."""
    result = run_inspection(auth, project_code, days, workspace=workspace)
    previous = read_state(Path(report_dir), project_code)
    report, state = build_report(result, previous)
    report["projectCode"] = project_code
    paths = write_report(result, report, state, Path(report_dir), project_code=project_code)
    return result, report, paths
