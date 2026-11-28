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
from yak_agent.yak_client import YakAuth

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
    for case in cases:
        surface = surfaces.get(case.profile)
        if surface is None:
            surface = build_tool_surface(
                _static_settings(case),
                auth=YakAuth(base_url="http://yak.example", token="eval-token"),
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
    text: list[str] = []
    pending = UserMsg(name="user", content=question)

    while True:
        paused = None
        async for event in agent.reply_stream(pending):
            if isinstance(event, ToolCallStartEvent):
                attempted.append(event.tool_call_name)
            elif isinstance(event, ToolResultStartEvent):
                executed.append(event.tool_call_name)
                names[event.tool_call_id] = event.tool_call_name
            elif isinstance(event, ToolResultTextDeltaEvent):
                result_text[event.tool_call_id] = (
                    result_text.get(event.tool_call_id, "") + event.delta
                )
            elif isinstance(event, TextBlockDeltaEvent):
                text.append(event.delta)
            elif isinstance(event, RequireUserConfirmEvent):
                paused = event
                break
        if paused is None:
            break
        pending = _deny(paused)

    sizes = [len(result_text.get(call_id, "")) for call_id in names]
    reset_output = "".join(
        result_text.get(call_id, "") for call_id, name in names.items() if name == "reset_tools"
    )
    return {
        "attempted": attempted,
        "executed": executed,
        "result_chars": sizes,
        "reset_output": reset_output,
        "answer": "".join(text).strip(),
        "activated_groups": list(getattr(agent.state.tool_context, "activated_groups", [])),
    }


def run_live(
    cases: list[GoldenCase], project_code: int, min_pass_rate: float, json_path: Path
) -> int:
    settings = Settings.load()
    auth = build_auth(settings)
    results = []
    print(f"== 真实轨迹（project {project_code}）==")
    for case in cases:
        try:
            with tempfile.TemporaryDirectory() as tmp:
                workspace = SessionWorkspace(Path(tmp) / "workspace")
                agent = build_agent(
                    settings,
                    workspace=workspace,
                    auth=auth,
                    project_code=project_code,
                    profile=case.profile,
                )
                turn = asyncio.run(_run_turn(agent, case.question))
            result = evaluate_trace(
                case,
                tools=turn["executed"],
                attempted_tools=turn["attempted"],
                result_chars=turn["result_chars"],
                activated_groups=turn["activated_groups"],
                reset_output=turn["reset_output"],
                answer=turn["answer"],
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

    summary = summarize(results)
    print(
        f"\n通过 {summary['passed']}/{summary['total']} "
        f"({summary['passRate']:.1%})；analysis 激活 "
        f"{summary['analysisActivated']}/{summary['analysisCases']}；"
        f"超限结果 {summary['largeResults']}"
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
    raise SystemExit(run_live(cases, args.project_code, args.min_pass_rate, json_path))


if __name__ == "__main__":
    main()
