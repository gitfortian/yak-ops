"""Local verification for the commercial skill package + analysis tool group.

`--static` builds the tool surface and reports what the model sees before and
after `reset_tools(analysis=True)`. `--live` serves a synthetic yak-ops API
from a local stub (three failing instances with ~100 KB logs), runs one real
model question, and reports the tool trace, activated groups, per-tool result
sizes and the final answer.

The live mode does not touch the configured backend: only the model endpoint
from `.env` is used.

Run:
    python smoke/commercial_skill_check.py --static
    python smoke/commercial_skill_check.py --live [--project-code 1]
"""

from __future__ import annotations

import argparse
import asyncio
import json
import os
import re
import sys
import tempfile
import threading
from dataclasses import replace
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from urllib.parse import parse_qs, urlparse

sys.path.insert(0, str(Path(__file__).resolve().parent.parent))

from agentscope.event import (  # noqa: E402
    ReplyEndEvent,
    RequireUserConfirmEvent,
    TextBlockDeltaEvent,
    ToolResultEndEvent,
    ToolResultStartEvent,
    ToolResultTextDeltaEvent,
)
from agentscope.message import ToolResultState, UserMsg  # noqa: E402
from agentscope.tool import Toolkit  # noqa: E402

from yak_agent.agent.builder import build_agent  # noqa: E402
from yak_agent.cli import deny_confirm  # noqa: E402
from yak_agent.config import Settings  # noqa: E402
from yak_agent.tools.builder import build_auth, build_tool_surface  # noqa: E402
from yak_agent.workspace import SessionWorkspace  # noqa: E402
from yak_agent.yak_client import YakAuth, stats_snapshot  # noqa: E402

ANALYSIS_TOOLS = frozenset({"download_task_log", "run_skill_script", "read_skill_resource"})
SCRIPT_TOOLS = frozenset({"run_skill_script"})
_ROOT_CAUSES = ("唯一约束", "duplicate", "连接", "checkpoint")

_QUESTION = "分析最近 3 个失败的同步实例，分别告诉我根因，并指出它们是否有共同模式。"

_INSTANCES = {
    9001: {
        "taskName": "orders_daily",
        "cause": (
            "Caused by: org.postgresql.util.PSQLException: ERROR: duplicate key value "
            'violates unique constraint "orders_pkey"'
        ),
    },
    9002: {
        "taskName": "users_cdc",
        "cause": "Caused by: java.net.ConnectException: Connection refused (Connection refused)",
    },
    9003: {
        "taskName": "payments_sync",
        "cause": (
            "Caused by: org.apache.flink.runtime.checkpoint.CheckpointException: "
            "Checkpoint expired before completing"
        ),
    },
}

_ANALYSIS_PATH = re.compile(r"/projects/(?P<project>\d+)/data-sync/instances$")
_INSTANCE_PATH = re.compile(r"/projects/(?P<project>\d+)/data-sync/instances/(?P<instance>\d+)$")


def _synthetic_log(instance_id: int) -> str:
    cause = _INSTANCES[instance_id]["cause"]
    lines = [
        f"2026-11-24 01:00:{index % 60:02d} INFO  [sync-worker] batch {index} rows={index * 13}"
        for index in range(1800)
    ]
    lines.extend(
        [
            f"2026-11-24 01:05:00 ERROR [sync-worker] instance {instance_id} failed",
            "ERROR org.apache.flink.runtime.jobmaster.JobMaster: Flink CDC job execution failed",
            cause,
            "\tat io.yak.ops.data.sync.worker.SyncWorker.run(SyncWorker.java:214)",
        ]
    )
    return "\n".join(lines) + "\n"


def _instance_page() -> dict:
    rows = [
        {
            "id": str(instance_id),
            "definitionId": "42",
            "taskName": value["taskName"],
            "definitionVersion": 1,
            "taskType": "DATA_SYNC",
            "status": "FAILURE",
            "createTime": "2026-11-24 00:59:00",
            "startTime": "2026-11-24 01:00:00",
            "endTime": "2026-11-24 01:05:00",
            "runtimeEngine": "FLINK",
            "workflowInstanceId": 7000 + index,
        }
        for index, (instance_id, value) in enumerate(_INSTANCES.items())
    ]
    return {
        "totalList": rows,
        "total": len(rows),
        "totalPage": 1,
        "pageSize": 20,
        "currentPage": 1,
        "pageNo": 0,
    }


def _known_instance(value: str) -> int | None:
    try:
        instance_id = int(value)
    except (TypeError, ValueError):
        return None
    return instance_id if instance_id in _INSTANCES else None


class _StubHandler(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"

    def log_message(self, *_args) -> None:  # keep the harness output clean
        pass

    def _send(self, status: int, body: str, content_type: str = "application/json") -> None:
        payload = body.encode("utf-8")
        self.send_response(status)
        self.send_header("Content-Type", f"{content_type}; charset=utf-8")
        self.send_header("Content-Length", str(len(payload)))
        self.end_headers()
        self.wfile.write(payload)

    def _json(self, data) -> None:
        self._send(200, json.dumps({"code": 0, "data": data}, ensure_ascii=False))

    def do_GET(self) -> None:  # noqa: N802 - BaseHTTPRequestHandler contract
        parsed = urlparse(self.path)
        path = parsed.path
        if path.startswith("/yak-ops"):
            path = path[len("/yak-ops") :]
        query = parse_qs(parsed.query)
        instance_match = _INSTANCE_PATH.fullmatch(path)
        if _ANALYSIS_PATH.fullmatch(path):
            self._json(_instance_page())
        elif instance_match:
            instance_id = _known_instance(instance_match.group("instance"))
            if instance_id is None:
                self._send(404, json.dumps({"code": 404, "msg": "unknown instance"}))
                return
            self._json(
                {
                    "id": str(instance_id),
                    "taskName": _INSTANCES[instance_id]["taskName"],
                    "status": "FAILURE",
                    "startTime": "2026-11-24 01:00:00",
                    "endTime": "2026-11-24 01:05:00",
                }
            )
        elif path == "/log/download-log":
            instance_id = _known_instance((query.get("taskInstanceId") or ["9001"])[0])
            if instance_id is None:
                self._send(404, json.dumps({"code": 404, "msg": "unknown instance"}))
                return
            self._send(200, _synthetic_log(instance_id), "text/plain")
        elif path == "/log/detail":
            instance_id = _known_instance((query.get("taskInstanceId") or ["9001"])[0])
            if instance_id is None:
                self._send(404, json.dumps({"code": 404, "msg": "unknown instance"}))
                return
            self._json({"message": _synthetic_log(instance_id)[:8000]})
        elif path == "/projects/1/data-sync/overview":
            self._json({"taskCount": 3, "failedInstances": 3})
        elif path == "/projects/1/data-sync/tasks":
            self._json({"totalList": [], "total": 0, "totalPage": 1, "pageSize": 20})
        else:
            self._send(404, json.dumps({"code": 404, "msg": f"stub has no route for {path}"}))


def _start_stub() -> tuple[ThreadingHTTPServer, str]:
    server = ThreadingHTTPServer(("127.0.0.1", 0), _StubHandler)
    thread = threading.Thread(target=server.serve_forever, daemon=True)
    thread.start()
    return server, f"http://127.0.0.1:{server.server_address[1]}/yak-ops"


def _schema_names(schemas: list[dict]) -> set[str]:
    return {schema["function"]["name"] for schema in schemas}


def _schema_tokens(schemas: list[dict]) -> int:
    raw = json.dumps(schemas, ensure_ascii=False).encode("utf-8")
    return (len(raw) + 3) // 4


def _static_settings() -> Settings:
    return Settings(
        llm_base_url="http://static.example",
        llm_api_key="static",
        llm_model="static",
        yak_ops_base_url="http://static.example",
        yak_ops_token="static",
    )


def _surface_snapshot(settings: Settings, workspace: SessionWorkspace) -> dict:
    surface = build_tool_surface(
        settings,
        auth=YakAuth(base_url=settings.yak_ops_base_url, token="static"),
        workspace=workspace,
        project_code=1,
    )
    toolkit = Toolkit(
        tools=surface.basic,
        tool_groups=surface.groups,
        skills_or_loaders=surface.skills,
    )
    default = asyncio.run(toolkit.get_tool_schemas())
    activated = asyncio.run(toolkit.get_tool_schemas(["analysis"]))
    default_skills = asyncio.run(toolkit.get_skill_instructions([])) or ""
    activated_skills = asyncio.run(toolkit.get_skill_instructions(["analysis"])) or ""
    return {
        "default": default,
        "activated": activated,
        "default_skills": default_skills,
        "activated_skills": activated_skills,
    }


def run_static() -> int:
    settings = _static_settings()
    with tempfile.TemporaryDirectory() as tmp:
        snapshot = _surface_snapshot(settings, SessionWorkspace(Path(tmp) / "workspace"))

    default = _schema_names(snapshot["default"])
    activated = _schema_names(snapshot["activated"])
    default_skills = set(re.findall(r"<name>(.*?)</name>", snapshot["default_skills"]))
    activated_skills = set(re.findall(r"<name>(.*?)</name>", snapshot["activated_skills"]))
    checks = [
        ("默认工具面不含分析工具", ANALYSIS_TOOLS.isdisjoint(default)),
        ("存在 reset_tools 元工具", "reset_tools" in default),
        ("激活后分析工具全部出现", activated >= ANALYSIS_TOOLS),
        (
            "默认技能目录包含场景技能",
            {"data-sync-troubleshooting", "data-sync-overview"} <= default_skills,
        ),
        ("激活不改变技能目录", activated_skills == default_skills),
    ]

    print("== 静态工具面 ==")
    print(f"默认可见: {len(default)} tools / ~{_schema_tokens(snapshot['default'])} schema tokens")
    print(
        f"激活 analysis 后: {len(activated)} tools / ~{_schema_tokens(snapshot['activated'])} schema tokens"
    )
    print(f"激活新增工具: {sorted(activated - default)}")
    print(f"默认技能: {', '.join(sorted(default_skills))}")
    print(
        f"激活后新增技能: {', '.join(sorted(activated_skills - default_skills)) or '(无，技能始终可见)'}"
    )
    return _report(checks)


async def _run_turn(agent, question: str) -> dict:
    text: list[str] = []
    trace: list[str] = []
    names: dict[str, str] = {}
    result_text: dict[str, str] = {}
    states: dict[str, object] = {}
    finished = None
    confirmations = 0
    pending = UserMsg(name="user", content=question)

    while True:
        paused = None
        async for event in agent.reply_stream(pending):
            if isinstance(event, ToolResultStartEvent):
                trace.append(event.tool_call_name)
                names[event.tool_call_id] = event.tool_call_name
            elif isinstance(event, ToolResultTextDeltaEvent):
                result_text[event.tool_call_id] = (
                    result_text.get(event.tool_call_id, "") + event.delta
                )
            elif isinstance(event, ToolResultEndEvent):
                states[event.tool_call_id] = event.state
            elif isinstance(event, TextBlockDeltaEvent):
                text.append(event.delta)
            elif isinstance(event, ReplyEndEvent):
                finished = event.finished_reason
            elif isinstance(event, RequireUserConfirmEvent):
                paused = event
                break
        if paused is None:
            break
        confirmations += 1
        pending = deny_confirm(paused)

    return {
        "answer": "".join(text).strip(),
        "trace": trace,
        "names": names,
        "result_text": result_text,
        "states": states,
        "finished": finished,
        "confirmations": confirmations,
    }


def _result_sizes(turn: dict) -> list[tuple[str, int, object]]:
    rows = []
    for call_id, name in turn["names"].items():
        rows.append((name, len(turn["result_text"].get(call_id, "")), turn["states"].get(call_id)))
    return rows


def run_live(project_code: int, question: str) -> int:
    server, base_url = _start_stub()
    audit_dir = tempfile.TemporaryDirectory()
    os.environ["YAK_AGENT_AUDIT_DIR"] = audit_dir.name
    try:
        settings = replace(
            Settings.load(),
            yak_ops_base_url=base_url,
            yak_ops_token="stub-token",
            tool_audit_enabled=True,
        )
        with tempfile.TemporaryDirectory() as tmp:
            workspace = SessionWorkspace(Path(tmp) / "workspace")
            agent = build_agent(
                settings,
                workspace=workspace,
                auth=build_auth(settings),
                project_code=project_code,
            )
            default_names = _schema_names(
                asyncio.run(
                    agent.toolkit.get_tool_schemas(agent.state.tool_context.activated_groups)
                )
            )
            before_stats = stats_snapshot()
            turn = asyncio.run(_run_turn(agent, question))
            after_stats = stats_snapshot()
            activated = list(agent.state.tool_context.activated_groups)
        errors = after_stats["errors"][len(before_stats["errors"]) :]
        calls = after_stats["calls"] - before_stats["calls"]

        audit_names = set()
        for path in Path(audit_dir.name).glob("*.jsonl"):
            for line in path.read_text(encoding="utf-8").splitlines():
                if line.strip():
                    audit_names.add(json.loads(line)["tool"])

        sizes = _result_sizes(turn)
        script_rows = [(name, chars, state) for name, chars, state in sizes if name in SCRIPT_TOOLS]
        script_ok = any(state == ToolResultState.SUCCESS for _, _, state in script_rows)
        script_text = "".join(
            turn["result_text"].get(call_id, "")
            for call_id, name in turn["names"].items()
            if name in SCRIPT_TOOLS
        )
        reset_text = "".join(
            turn["result_text"].get(call_id, "")
            for call_id, name in turn["names"].items()
            if name == "reset_tools"
        )
        max_chars = max((chars for _, chars, _ in sizes), default=0)
        answer = turn["answer"]
        answer_lower = answer.lower()
        checks = [
            ("默认工具面隐藏分析工具", ANALYSIS_TOOLS.isdisjoint(default_names)),
            # The model may deactivate the group after use (best practice), so
            # judge activation from the reset_tools output, not the final state.
            ("模型在回合内激活过 analysis 组", "analysis" in reset_text.lower()),
            ("执行了沙箱脚本工具且成功", script_ok and "REFUSED" not in script_text),
            (f"单次工具结果 < 8000 字符（实际 {max_chars}）", max_chars < 8000),
            ("无宿主侧 REST 调用错误", not errors),
            ("回答包含根因证据", any(keyword.lower() in answer_lower for keyword in _ROOT_CAUSES)),
            (
                "审计记录了 reset_tools 与脚本工具",
                {"reset_tools"} <= audit_names and bool(SCRIPT_TOOLS & audit_names),
            ),
        ]

        print("== 本地验证（live，mock 后端）==")
        print(f"问题: {question}")
        print(f"默认可见工具: {len(default_names)}（隐藏 {sorted(ANALYSIS_TOOLS)}）")
        print("工具轨迹: " + (" -> ".join(turn["trace"]) or "(none)"))
        for name, chars, state in sizes:
            print(f"  - {name}: {chars} chars, state={getattr(state, 'value', state)}")
        print(f"激活组（回合结束时）: {activated or '(none)'}")
        print(f"宿主 REST 调用: {calls} 次，错误: {len(errors)}")
        print(
            f"确认暂停: {turn['confirmations']} 次；完成原因: {getattr(turn['finished'], 'value', turn['finished'])}"
        )
        print(f"审计工具: {', '.join(sorted(audit_names))}")
        print(f"回答: {answer[:600]}{'...' if len(answer) > 600 else ''}")
        return _report(checks)
    finally:
        server.shutdown()
        server.server_close()
        audit_dir.cleanup()


def _report(checks: list[tuple[str, bool]]) -> int:
    print("\n-- 检查项 --")
    for label, ok in checks:
        print(f"[{'PASS' if ok else 'FAIL'}] {label}")
    failed = [label for label, ok in checks if not ok]
    print(f"\n{'VERDICT: PASS' if not failed else f'VERDICT: FAIL ({len(failed)})'}")
    return 0 if not failed else 1


def main() -> None:
    parser = argparse.ArgumentParser(description="Commercial skill package + tool group check")
    parser.add_argument("--static", action="store_true", help="only inspect the tool surface")
    parser.add_argument(
        "--live", action="store_true", help="run one real-model question on a local stub backend"
    )
    parser.add_argument("--project-code", type=int, default=1)
    parser.add_argument("--question", default=_QUESTION)
    args = parser.parse_args()
    if not args.static and not args.live:
        args.static = True
    code = 0
    if args.static:
        code |= run_static()
    if args.live:
        code |= run_live(args.project_code, args.question)
    sys.exit(code)


if __name__ == "__main__":
    main()
