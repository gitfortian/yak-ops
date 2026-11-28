"""Interactive CLI entry point with human-in-the-loop confirmation.

Read tools run automatically (read-only fast path). Write tools trigger a
`RequireUserConfirmEvent`; in the interactive CLI the pending call is shown and
approved per tool call, in non-interactive mode (single-question / smoke test)
writes are denied by default.

Run:  python -m yak_agent.cli                 # interactive CLI
      python -m yak_agent.cli "question"      # one-shot, writes denied
"""

from __future__ import annotations

import argparse
import asyncio
import json
import sys
from collections.abc import Callable
from pathlib import Path

from agentscope.agent import Agent
from agentscope.event import (
    ConfirmResult,
    EventType,
    RequireUserConfirmEvent,
    UserConfirmResultEvent,
)
from agentscope.message import UserMsg

from yak_agent.agent.builder import build_agent
from yak_agent.config import Settings
from yak_agent.inspection import InspectionError, render_markdown, run_and_report
from yak_agent.tools import build_auth
from yak_agent.workspace import SessionWorkspace


def _format_call(name: str, raw_input: str) -> str:
    try:
        parsed = json.loads(raw_input or "{}")
        return f"{name}({json.dumps(parsed, ensure_ascii=False, indent=2)})"
    except json.JSONDecodeError:
        return f"{name}({raw_input})"


def cli_confirm(event: RequireUserConfirmEvent) -> UserConfirmResultEvent:
    """Ask the operator to approve each pending write call."""
    print("\n—— 需要确认的操作 ——")
    results = []
    for tc in event.tool_calls:
        print(_format_call(tc.name, getattr(tc, "input", "")))
        try:
            answer = input("确认执行? [y/N] ").strip().lower()
        except (EOFError, KeyboardInterrupt):
            answer = "n"
        results.append(ConfirmResult(confirmed=answer in ("y", "yes"), tool_call=tc))
    return UserConfirmResultEvent(reply_id=event.reply_id, confirm_results=results)


def deny_confirm(event: RequireUserConfirmEvent) -> UserConfirmResultEvent:
    """Non-interactive policy: never execute writes, tell the model it was denied."""
    return UserConfirmResultEvent(
        reply_id=event.reply_id,
        confirm_results=[ConfirmResult(confirmed=False, tool_call=tc) for tc in event.tool_calls],
    )


async def _ask(
    agent: Agent,
    question: str,
    confirm_handler: Callable[[RequireUserConfirmEvent], UserConfirmResultEvent] = deny_confirm,
) -> str:
    """Run one turn to completion, resolving confirmation pauses via the handler."""
    text_parts: list[str] = []
    pending_msg: object = UserMsg(name="user", content=question)
    while True:
        paused = None
        async for event in agent.reply_stream(pending_msg):
            if event.type == EventType.TEXT_BLOCK_DELTA:
                delta = getattr(event, "delta", "")
                if delta:
                    text_parts.append(delta)
            elif (
                isinstance(event, RequireUserConfirmEvent)
                or event.type == EventType.REQUIRE_USER_CONFIRM
            ):
                paused = event
                break
        if paused is None:
            break
        pending_msg = confirm_handler(paused)
    return "".join(text_parts).strip()


def main() -> None:
    parser = argparse.ArgumentParser(description="yak-ops data-sync agent CLI")
    parser.add_argument("question", nargs="*", help="one-shot question; omit for interactive mode")
    parser.add_argument(
        "--project-code",
        required=True,
        help="workspace/project code the agent should operate on",
    )
    parser.add_argument(
        "--session-id",
        default="",
        help="yak-ops sessionId; falls back to YAK_OPS_TOKEN when omitted",
    )
    parser.add_argument(
        "--inspect",
        action="store_true",
        help="run a deterministic read-only health inspection and write a report",
    )
    parser.add_argument(
        "--inspect-ai",
        action="store_true",
        help="run the inspection through the model and print a narrative",
    )
    parser.add_argument(
        "--days",
        type=int,
        default=7,
        help="inspection window in days (used with --inspect/--inspect-ai)",
    )
    parser.add_argument(
        "--report-dir",
        default="reports/inspection",
        help="directory for inspection JSON/Markdown artifacts",
    )
    parser.add_argument(
        "--fail-on-high",
        action="store_true",
        help="exit 1 when the deterministic report has new/ongoing high findings",
    )
    args = parser.parse_args()
    if args.inspect and args.inspect_ai:
        parser.error("--inspect and --inspect-ai are mutually exclusive")

    settings = Settings.load(require_llm=not args.inspect)
    auth = build_auth(settings, session_id=args.session_id)
    if not auth.token and not auth.session_id:
        raise SystemExit("CLI requires --session-id or YAK_OPS_TOKEN.")
    project_code = int(args.project_code)
    workspace = SessionWorkspace(
        Path(__file__).resolve().parent.parent / "sessions" / "default" / "workspace"
    )

    if args.inspect:  # deterministic: no model, artifacts are reproducible
        days = max(1, min(30, args.days))
        try:
            _, report, paths = run_and_report(
                auth=auth,
                project_code=project_code,
                days=days,
                report_dir=Path(args.report_dir),
                workspace=workspace,
            )
        except InspectionError as ex:
            print(f"巡检失败：{ex}", file=sys.stderr)
            raise SystemExit(2) from None
        print(render_markdown(report))
        print(f"\n报告已写入：{paths['markdown']}\nJSON：{paths['json']}")
        high = sum(
            1
            for entry in (report.get("new") or []) + (report.get("ongoing") or [])
            if entry.get("severity") == "high"
        )
        if args.fail_on_high and high:
            raise SystemExit(1)
        return

    agent = build_agent(
        settings,
        workspace=workspace,
        auth=auth,
        project_code=project_code,
        profile="general" if args.inspect_ai else None,
    )

    if args.inspect_ai:
        days = max(1, min(30, args.days))
        prompt = (
            f"请对项目最近 {days} 天的数据同步和调度任务做一次健康巡检："
            "先激活 analysis 组并运行 project-inspection 的 project_health.py，"
            "然后按巡检报告格式输出总体结论、分域健康分布、跨域异常 Top N（含证据和建议），"
            "样本不足或数据被截断时要明确标注。"
        )
        answer = asyncio.run(_ask(agent, prompt))
        print(answer or "（模型未返回文本）")
        return

    if args.question:  # one-shot mode: writes are denied by default
        answer = asyncio.run(_ask(agent, " ".join(args.question)))
        print(answer or "（模型未返回文本）")
        return

    print("yak-ops 数据同步助手。输入问题回车提问；写操作会先请求你确认；Ctrl+C 退出。")
    while True:
        try:
            question = input("你> ").strip()
        except (EOFError, KeyboardInterrupt):
            break
        if not question:
            continue
        try:
            print(
                asyncio.run(_ask(agent, question, confirm_handler=cli_confirm))
                or "（模型未返回文本）"
            )
        except Exception as ex:  # keep the loop alive; surface the error honestly
            print(f"出错了：{ex}")


if __name__ == "__main__":
    main()
