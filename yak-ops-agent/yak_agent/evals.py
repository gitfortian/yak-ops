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
        "save_model_design",
        "propose_model_draft",
        "propose_metric_draft",
        "propose_execution_plan",
        "audit_dimension_standards",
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
    fail_on_tool_error: bool = False
    require_tool_success: tuple[str, ...] = ()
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
    large_tools: list[str] = field(default_factory=list)
    analysis_large_results: int = 0
    group_activated: bool = False
    tool_errors: list[str] = field(default_factory=list)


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
                    fail_on_tool_error=bool(raw.get("fail_on_tool_error", False)),
                    require_tool_success=_names(
                        raw.get("require_tool_success"), "require_tool_success", path
                    ),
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
            (
                set(case.expect_all)
                | set(case.expect_any)
                | set(case.forbid)
                | set(case.require_tool_success)
            )
            - known_tools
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
    result_tools: list[str] | None = None,
    analysis_tools: set[str] | None = None,
    activated_groups: list[str] | None = None,
    reset_output: str = "",
    answer: str = "",
    tool_errors: list[str] | None = None,
    succeeded_tools: list[str] | None = None,
) -> EvalResult:
    """Score one turn against the case's expected and forbidden tools.

    The 8KB budget applies to non-analysis tools. Analysis tools have their own
    (16KB) cap, so they are counted separately instead of failing the case.
    """
    used = list(tools)
    attempted = list(attempted_tools) if attempted_tools is not None else used
    result_chars = result_chars or []
    result_tools = result_tools or []
    analysis = set(analysis_tools or ())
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
    oversized = [index for index, chars in enumerate(result_chars) if chars > case.max_result_chars]
    large_indices = [
        index
        for index in oversized
        if not (index < len(result_tools) and result_tools[index] in analysis)
    ]
    analysis_large = len(oversized) - len(large_indices)
    large = len(large_indices)
    large_tools = sorted(
        {result_tools[index] for index in large_indices if index < len(result_tools)}
    )
    if large:
        detail = f" ({', '.join(large_tools)})" if large_tools else ""
        reasons.append(f"{large} tool result(s) exceed {case.max_result_chars} characters{detail}")

    if case.answer_any and not any(word.lower() in answer.lower() for word in case.answer_any):
        reasons.append(f"answer is missing all of: {', '.join(case.answer_any)}")

    errors = list(tool_errors or [])
    if case.fail_on_tool_error and errors:
        reasons.append(f"tool call(s) failed: {', '.join(errors)}")
    succeeded = set(succeeded_tools or ())
    missing_success = [name for name in case.require_tool_success if name not in succeeded]
    if missing_success:
        reasons.append(f"tools did not succeed: {', '.join(missing_success)}")

    return EvalResult(
        case=case,
        passed=not reasons,
        reasons=reasons,
        tools=used,
        max_result_chars=max_chars,
        large_results=large,
        large_tools=large_tools,
        analysis_large_results=analysis_large,
        group_activated=group_activated,
        tool_errors=errors,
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
        "analysisLargeResults": sum(result.analysis_large_results for result in results),
        "toolErrors": sum(len(result.tool_errors) for result in results),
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
                "largeTools": result.large_tools,
                "analysisLargeResults": result.analysis_large_results,
                "groupActivated": result.group_activated,
                "toolErrors": result.tool_errors,
            }
            for result in results
        ],
    }
    path.write_text(json.dumps(payload, ensure_ascii=False, indent=2), encoding="utf-8")
