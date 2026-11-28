"""Golden-question evaluation harness.

`--static` validates every case and checks that its expected tools are visible
in the case profile; it runs in CI without a model or backend.
`--live` runs the real agent against the configured yak-ops backend/model and
scores the tool trace (expected, forbidden, analysis activation, result size).
"""

from __future__ import annotations

import argparse
import asyncio
import sys
import tempfile
from datetime import UTC, datetime
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent.parent))

from agentscope.event import (
    ConfirmResult,
    RequireUserConfirmEvent,
    TextBlockDeltaEvent,
    ToolCallStartEvent,
    ToolResultEndEvent,
    ToolResultStartEvent,
    ToolResultTextDeltaEvent,
    UserConfirmResultEvent,
)
from agentscope.message import UserMsg

from yak_agent.agent.builder import build_agent
from yak_agent.config import Settings
from yak_agent.evals import (
    GoldenCase,
    dump_results,
    evaluate_trace,
    load_golden_cases,
    summarize,
    validate_golden_cases,
)
from yak_agent.tools import build_auth
from yak_agent.tools.builder import build_tool_surface
from yak_agent.workspace import SessionWorkspace
from yak_agent.yak_client import YakApiError, YakAuth, yak_get

_BASE_SETTINGS = {
    "llm_base_url": "http://llm.example",
    "llm_api_key": "eval-key",
    "llm_model": "eval-model",
    "yak_ops_base_url": "http://yak.example",
    "yak_ops_token": "eval-token",
    "llm_context_size": 128000,
}


def _static_settings(case: GoldenCase) -> Settings:
    return Settings(**_BASE_SETTINGS, profile=case.profile)


def run_static(cases: list[GoldenCase]) -> int:
    validate_golden_cases(cases)
    failures = 0
    surfaces = {}
    print("== 静态检查（工具面）==")
    with tempfile.TemporaryDirectory() as tmp:
        workspace = SessionWorkspace(Path(tmp) / "workspace")
        for case in cases:
            surface = surfaces.get(case.profile)
            if surface is None:
                surface = build_tool_surface(
                    _static_settings(case),
                    auth=YakAuth(base_url="http://yak.example", token="eval-token"),
                    workspace=workspace if case.profile == "planning" else None,
                    project_code=1,
                )
                surfaces[case.profile] = surface
            names = {tool.name for tool in surface.all_tools()}
            missing = sorted((set(case.expect_all) | set(case.expect_any)) - names)
            group_ok = case.require_group is None or any(
                group.name == case.require_group for group in surface.groups
            )
            ok = not missing and group_ok
            failures += 0 if ok else 1
            detail = "OK" if ok else f"missing tools={missing} group={group_ok}"
            print(f"  [{'PASS' if ok else 'FAIL'}] {case.id} ({case.profile}) {detail}")
    print(f"\n案例 {len(cases)}，失败 {failures}")
    return 0 if failures == 0 else 1


def _deny(event: RequireUserConfirmEvent) -> UserConfirmResultEvent:
    return UserConfirmResultEvent(
        reply_id=event.reply_id,
        confirm_results=[
            ConfirmResult(confirmed=False, tool_call=tool_call) for tool_call in event.tool_calls
        ],
    )


async def _run_turn(agent, question: str) -> dict:
    attempted: list[str] = []
    executed: list[str] = []
    names: dict[str, str] = {}
    result_text: dict[str, str] = {}
    tool_state: dict[str, str] = {}
    succeeded: set[str] = set()
    activated: set[str] = set()
    text: list[str] = []
    pending = UserMsg(name="user", content=question)

    while True:
        paused = None
        async for event in agent.reply_stream(pending):
            # Snapshot after every event: a later reset_tools may deactivate
            # analysis, but activating it at any point still counts.
            activated.update(getattr(agent.state.tool_context, "activated_groups", []) or [])
            if isinstance(event, ToolCallStartEvent):
                attempted.append(event.tool_call_name)
            elif isinstance(event, ToolResultStartEvent):
                executed.append(event.tool_call_name)
                names[event.tool_call_id] = event.tool_call_name
            elif isinstance(event, ToolResultTextDeltaEvent):
                result_text[event.tool_call_id] = (
                    result_text.get(event.tool_call_id, "") + event.delta
                )
            elif isinstance(event, ToolResultEndEvent):
                tool_state[event.tool_call_id] = event.state
                if event.state == "success" and event.tool_call_id in names:
                    succeeded.add(names[event.tool_call_id])
            elif isinstance(event, TextBlockDeltaEvent):
                text.append(event.delta)
            elif isinstance(event, RequireUserConfirmEvent):
                paused = event
                break
        if paused is None:
            break
        pending = _deny(paused)

    sizes = [len(result_text.get(call_id, "")) for call_id in names]
    result_tool_names = [names[call_id] for call_id in names]
    reset_output = "".join(
        result_text.get(call_id, "") for call_id, name in names.items() if name == "reset_tools"
    )
    tool_errors = []
    for call_id, state in tool_state.items():
        if state == "success":
            continue
        name = names.get(call_id, call_id)
        detail = " ".join(result_text.get(call_id, "").split())[:300]
        tool_errors.append(f"{name}: {detail}" if detail else name)
    return {
        "attempted": attempted,
        "executed": executed,
        "result_chars": sizes,
        "result_tools": result_tool_names,
        "reset_output": reset_output,
        "answer": "".join(text).strip(),
        "activated_groups": sorted(activated),
        "tool_errors": tool_errors,
        "succeeded_tools": sorted(succeeded),
    }


async def _run_cases(
    cases: list[GoldenCase],
    settings: Settings,
    auth: YakAuth,
    project_code: int,
) -> list:
    results = []
    analysis_tools: dict[str, set[str]] = {}
    print(f"== 真实轨迹（project {project_code}）==")
    for case in cases:
        try:
            if case.profile not in analysis_tools:
                surface = build_tool_surface(
                    settings, auth=auth, project_code=project_code, profile=case.profile
                )
                analysis_tools[case.profile] = {
                    tool.name
                    for group in surface.groups
                    if group.name == "analysis"
                    for tool in group.tools
                }
            with tempfile.TemporaryDirectory() as tmp:
                workspace = SessionWorkspace(Path(tmp) / "workspace")
                agent = build_agent(
                    settings,
                    workspace=workspace,
                    auth=auth,
                    project_code=project_code,
                    profile=case.profile,
                )
                turn = await _run_turn(agent, case.question)
            result = evaluate_trace(
                case,
                tools=turn["executed"],
                attempted_tools=turn["attempted"],
                result_chars=turn["result_chars"],
                result_tools=turn["result_tools"],
                analysis_tools=analysis_tools[case.profile],
                activated_groups=turn["activated_groups"],
                reset_output=turn["reset_output"],
                answer=turn["answer"],
                tool_errors=turn["tool_errors"],
                succeeded_tools=turn["succeeded_tools"],
            )
        except Exception as ex:  # noqa: BLE001 - one failed case must not stop the suite
            result = evaluate_trace(case, tools=[], answer="")
            result.reasons.append(f"run failed: {ex}")
            result.passed = False
        results.append(result)
        status = "PASS" if result.passed else "FAIL"
        print(f"  [{status}] {case.id} ({case.profile}) tools={result.tools}")
        for reason in result.reasons:
            print(f"         - {reason}")
        if result.tool_errors:
            print(f"         · tool errors: {', '.join(result.tool_errors)}")
    return results


def run_live(
    cases: list[GoldenCase],
    project_code: int,
    min_pass_rate: float,
    json_path: Path,
    session_id: str = "",
) -> int:
    settings = Settings.load()
    auth = build_auth(settings, session_id=session_id)
    try:
        yak_get(auth, f"/projects/{project_code}/data-sync/tasks", {"pageNo": 1, "pageSize": 1})
    except YakApiError as ex:
        print(f"预检失败（凭据/后端不可用）：{ex}", file=sys.stderr)
        print("live 模式未执行任何用例；请检查 YAK_OPS_TOKEN 或 --session-id。", file=sys.stderr)
        return 2

    # One loop for the whole suite: Agentscope's async HTTP clients are garbage
    # collected between cases and must close on a live loop.
    results = asyncio.run(_run_cases(cases, settings, auth, project_code))

    summary = summarize(results)
    print(
        f"\n通过 {summary['passed']}/{summary['total']} "
        f"({summary['passRate']:.1%})；analysis 激活 "
        f"{summary['analysisActivated']}/{summary['analysisCases']}；"
        f"超限结果 {summary['largeResults']}；工具错误 {summary['toolErrors']}"
    )
    dump_results(results, json_path)
    print(f"结果已写入：{json_path}")
    return 0 if summary["passRate"] >= min_pass_rate else 1


def main() -> None:
    parser = argparse.ArgumentParser(description="Golden-question evaluation")
    parser.add_argument(
        "--live", action="store_true", help="run the real agent instead of static checks"
    )
    parser.add_argument(
        "--static", action="store_true", help="validate cases and tool surfaces (default)"
    )
    parser.add_argument("--project-code", type=int, default=1)
    parser.add_argument(
        "--session-id",
        default="",
        help="yak-ops sessionId; falls back to YAK_OPS_TOKEN when omitted",
    )
    parser.add_argument("--min-pass-rate", type=float, default=0.9)
    parser.add_argument("--json", default="", help="result JSON path (live mode)")
    parser.add_argument("--ids", default="", help="comma-separated case ids to run")
    args = parser.parse_args()
    if args.live and args.static:
        parser.error("--live and --static are mutually exclusive")

    cases = load_golden_cases()
    if args.ids:
        wanted = {item.strip() for item in args.ids.split(",") if item.strip()}
        cases = [case for case in cases if case.id in wanted]
        if not cases:
            raise SystemExit(f"no cases matched: {args.ids}")

    if not args.live:
        raise SystemExit(run_static(cases))

    stamp = datetime.now(UTC).strftime("%Y%m%dT%H%M%SZ")
    json_path = Path(args.json or f"reports/evals/golden-{stamp}.json")
    raise SystemExit(
        run_live(cases, args.project_code, args.min_pass_rate, json_path, args.session_id)
    )


if __name__ == "__main__":
    main()
