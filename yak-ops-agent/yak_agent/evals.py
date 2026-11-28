"""Golden-question evaluation: load cases, validate them and score a tool trace."""

from __future__ import annotations

import json
from dataclasses import dataclass, field
from pathlib import Path
from typing import Any

import yaml

from yak_agent.domain_profiles import load_domain_profiles
from yak_agent.tools.registry import load_allowlist_entries, load_operations

_SKILLS_ROOT = Path(__file__).resolve().parent / "skills"
_BUILTIN_PROFILES = frozenset({"data-sync", "schedule", "general", "planning"})
_HOST_TOOLS = frozenset(
    {
        "get_current_time",
        "memory_search",
        "run_analysis_script",
        "run_skill_script",
        "read_skill_resource",
        "read_workspace_file",
        "list_workspace_files",
        "reset_tools",
    }
)
_MAX_RESULT_CHARS = 8192


class GoldenCaseError(ValueError):
    """Raised when a golden case definition is invalid."""


@dataclass(frozen=True)
class GoldenCase:
    id: str
    question: str
    profile: str = "data-sync"
    expect_all: tuple[str, ...] = ()
    expect_any: tuple[str, ...] = ()
    forbid: tuple[str, ...] = ()
    require_group: str | None = None
    answer_any: tuple[str, ...] = ()
    max_result_chars: int = _MAX_RESULT_CHARS
    source: str = ""


@dataclass
class EvalResult:
    case: GoldenCase
    passed: bool
    reasons: list[str] = field(default_factory=list)
    tools: list[str] = field(default_factory=list)
    max_result_chars: int = 0
    large_results: int = 0
    group_activated: bool = False


def _names(value: Any, field: str, path: Path) -> tuple[str, ...]:
    if value is None:
        return ()
    if not isinstance(value, list) or not all(isinstance(item, str) for item in value):
        raise GoldenCaseError(f"{path}: {field} must be a list of names")
    return tuple(item.strip() for item in value if item.strip())


def load_golden_cases(root: Path | None = None) -> list[GoldenCase]:
    root = Path(root) if root is not None else _SKILLS_ROOT
    cases: list[GoldenCase] = []
    seen: dict[str, str] = {}
    for path in sorted(root.rglob("evals/golden.yaml")):
        try:
            data = yaml.safe_load(path.read_text(encoding="utf-8")) or {}
        except yaml.YAMLError as ex:
            raise GoldenCaseError(f"{path}: invalid YAML: {ex}") from ex
        if not isinstance(data, dict):
            raise GoldenCaseError(f"{path} must contain a YAML mapping")
        for raw in data.get("cases") or []:
            if not isinstance(raw, dict):
                raise GoldenCaseError(f"{path}: each case must be a mapping")
            case_id = str(raw.get("id") or "").strip()
            question = str(raw.get("question") or "").strip()
            if not case_id or not question:
                raise GoldenCaseError(f"{path}: case id and question are required")
            if case_id in seen:
                raise GoldenCaseError(
                    f"duplicate golden case {case_id}: {seen[case_id]} and {path}"
                )
            seen[case_id] = str(path)
            cases.append(
                GoldenCase(
                    id=case_id,
                    question=question,
                    profile=str(raw.get("profile") or "data-sync").strip(),
                    expect_all=_names(raw.get("expect_all"), "expect_all", path),
                    expect_any=_names(raw.get("expect_any"), "expect_any", path),
                    forbid=_names(raw.get("forbid"), "forbid", path),
                    require_group=(
                        str(raw["require_group"]).strip() if raw.get("require_group") else None
                    ),
                    answer_any=_names(raw.get("answer_any"), "answer_any", path),
                    max_result_chars=int(raw.get("max_result_chars") or _MAX_RESULT_CHARS),
                    source=str(path),
                )
            )
    return cases


def validate_golden_cases(
    cases: list[GoldenCase],
    operations: list[dict[str, Any]] | None = None,
    allowlist: set[str] | None = None,
) -> None:
    operations = operations if operations is not None else load_operations()
    allowlist = allowlist if allowlist is not None else set(load_allowlist_entries())
    registry = {str(op.get("id")) for op in operations}
    known_tools = registry | allowlist | _HOST_TOOLS
    profiles = {profile.name for profile in load_domain_profiles()} | set(_BUILTIN_PROFILES)

    for case in cases:
        if case.profile not in profiles:
            raise GoldenCaseError(f"{case.id}: unknown profile {case.profile!r}")
        unknown = sorted(
            (set(case.expect_all) | set(case.expect_any) | set(case.forbid)) - known_tools
        )
        if unknown:
            raise GoldenCaseError(f"{case.id}: unknown tools: {', '.join(unknown)}")
        if case.require_group not in (None, "analysis"):
            raise GoldenCaseError(f"{case.id}: unsupported group {case.require_group!r}")
        if case.max_result_chars <= 0:
            raise GoldenCaseError(f"{case.id}: max_result_chars must be positive")


def evaluate_trace(
    case: GoldenCase,
    *,
    tools: list[str],
    attempted_tools: list[str] | None = None,
    result_chars: list[int] | None = None,
    activated_groups: list[str] | None = None,
    reset_output: str = "",
    answer: str = "",
) -> EvalResult:
    """Score one turn against the case's expected and forbidden tools."""
    used = list(tools)
    attempted = list(attempted_tools) if attempted_tools is not None else used
    result_chars = result_chars or []
    reasons: list[str] = []

    missing_all = [name for name in case.expect_all if name not in used]
    if missing_all:
        reasons.append(f"missing required tools: {', '.join(missing_all)}")
    if case.expect_any and not any(name in used for name in case.expect_any):
        reasons.append(f"missing one of: {', '.join(case.expect_any)}")
    forbidden_used = [name for name in attempted if name in case.forbid]
    if forbidden_used:
        reasons.append(f"used forbidden tools: {', '.join(sorted(set(forbidden_used)))}")

    groups = set(activated_groups or [])
    normalized_reset = reset_output.lower().replace(" ", "").replace("\n", "")
    activated_by_output = bool(case.require_group) and (
        f"{case.require_group.lower()}=true" in normalized_reset
        or f'"{case.require_group.lower()}":true' in normalized_reset
    )
    group_activated = bool(case.require_group) and (
        case.require_group in groups or activated_by_output
    )
    if case.require_group and not group_activated:
        reasons.append(f"group {case.require_group!r} was not activated")

    max_chars = max(result_chars, default=0)
    large = sum(1 for chars in result_chars if chars > case.max_result_chars)
    if large:
        reasons.append(f"{large} tool result(s) exceed {case.max_result_chars} characters")

    if case.answer_any and not any(word.lower() in answer.lower() for word in case.answer_any):
        reasons.append(f"answer is missing all of: {', '.join(case.answer_any)}")

    return EvalResult(
        case=case,
        passed=not reasons,
        reasons=reasons,
        tools=used,
        max_result_chars=max_chars,
        large_results=large,
        group_activated=group_activated,
    )


def summarize(results: list[EvalResult]) -> dict[str, Any]:
    total = len(results)
    passed = sum(1 for result in results if result.passed)
    analysis_cases = [result for result in results if result.case.require_group]
    return {
        "total": total,
        "passed": passed,
        "passRate": round(passed / total, 3) if total else 0.0,
        "largeResults": sum(result.large_results for result in results),
        "analysisCases": len(analysis_cases),
        "analysisActivated": sum(1 for result in analysis_cases if result.group_activated),
    }


def dump_results(results: list[EvalResult], path: Path) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    payload = {
        "summary": summarize(results),
        "cases": [
            {
                "id": result.case.id,
                "question": result.case.question,
                "profile": result.case.profile,
                "passed": result.passed,
                "reasons": result.reasons,
                "tools": result.tools,
                "maxResultChars": result.max_result_chars,
                "largeResults": result.large_results,
                "groupActivated": result.group_activated,
            }
            for result in results
        ],
    }
    path.write_text(json.dumps(payload, ensure_ascii=False, indent=2), encoding="utf-8")
