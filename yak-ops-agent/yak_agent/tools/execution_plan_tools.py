"""Host-side tool that validates, persists and proposes an implementation plan."""

from __future__ import annotations

import json
import secrets
from datetime import UTC, datetime
from pathlib import Path
from typing import Any

from agentscope.message import TextBlock, ToolResultState
from agentscope.tool import FunctionTool, ToolChunk

from yak_agent.execution_plan import (
    MAX_PAYLOAD_BYTES,
    MAX_PLAN_CHARS,
    execution_plan_payload,
    execution_plan_warnings,
    parse_execution_plan,
    render_plan_markdown,
)
from yak_agent.service import persistence
from yak_agent.tools.proposal_envelope import new_proposal


def build_execution_plan_tools(
    workspace: Any,
    project_code: int,
    proposal_sink: Any | None = None,
) -> list[FunctionTool]:
    if workspace is None:
        return []
    root = Path(workspace.root)

    async def propose_execution_plan(plan_json: str | dict) -> ToolChunk:
        """Validate and save an implementation plan, then emit a user-reviewable proposal.

        This only writes workspace artifacts and a pending UI proposal. It never creates
        platform objects, tasks or schedules and never executes a step.
        Steps may only hand off to allowlisted local pages or recommend planning-only
        read/design actions. Verification tools must be reviewed read-only operations.

        Args:
            plan_json: Complete implementation plan as a JSON object or JSON string.
        """
        raw = (
            json.dumps(plan_json, ensure_ascii=False)
            if isinstance(plan_json, dict)
            else str(plan_json or "")
        )
        if len(raw) > MAX_PLAN_CHARS:
            return ToolChunk(
                content=[
                    TextBlock(
                        text=f"ExecutionPlanError: plan JSON exceeds {MAX_PLAN_CHARS} characters"
                    )
                ],
                state=ToolResultState.ERROR,
            )
        try:
            plan = parse_execution_plan(plan_json)
            if plan.project_code is not None and plan.project_code != project_code:
                raise ValueError("plan project_code does not match the session project")
            plan.project_code = project_code
            if proposal_sink is None:
                raise ValueError("当前会话不支持实施计划提案")
            models = root / "plans"
            models.mkdir(parents=True, exist_ok=True)
            if not plan.plan_id:
                stamp = datetime.now(UTC).strftime("%Y%m%dT%H%M%SZ")
                plan.plan_id = f"plan-{stamp}-{secrets.token_hex(2)}"
            json_path = models / f"{plan.plan_id}.json"
            if json_path.exists():
                stamp = datetime.now(UTC).strftime("%Y%m%dT%H%M%SZ")
                plan.plan_id = f"{plan.plan_id}-{stamp}-{secrets.token_hex(2)}"
                json_path = models / f"{plan.plan_id}.json"
            md_path = models / f"{plan.plan_id}.md"
            payload = execution_plan_payload(plan)
            encoded_payload = json.dumps(payload, ensure_ascii=False).encode("utf-8")
            if len(encoded_payload) > MAX_PAYLOAD_BYTES:
                raise ValueError(
                    f"plan proposal payload exceeds {MAX_PAYLOAD_BYTES} bytes; shorten steps/warnings"
                )
            artifact = {
                "plan": plan.model_dump(mode="json"),
                "validation": {
                    "ok": True,
                    "savedAt": datetime.now(UTC).isoformat(),
                },
            }
            persistence.write_atomic(json_path, json.dumps(artifact, ensure_ascii=False, indent=2))
            persistence.write_atomic(md_path, render_plan_markdown(plan))
            summary = (
                f"实施计划：{plan.title}（{len(plan.steps)} 步，"
                f"{len(plan.requirement.acceptance)} 项验收）"
            )
            proposal = new_proposal(
                "execution_plan_proposal",
                summary,
                execution_plan_warnings(plan),
                payload,
            )
            proposal_sink(proposal)
        except (ValueError, TypeError, json.JSONDecodeError, OSError) as ex:
            return ToolChunk(
                content=[
                    TextBlock(
                        text=(
                            f"ExecutionPlanError: {str(ex)[:2000]} "
                            "请修正计划 JSON 后在本轮再次调用 propose_execution_plan；"
                            "不要只回复文字，也不要调用任何平台写工具。"
                        )
                    )
                ],
                state=ToolResultState.ERROR,
            )
        return ToolChunk(
            content=[
                TextBlock(
                    text=(
                        f"已生成实施计划提案：{summary}\n"
                        f"- 计划 ID：{plan.plan_id}\n"
                        f"- 工件：{json_path}；{md_path}\n"
                        "- 状态：待用户确认；采用计划不会自动执行任何步骤。\n"
                        "- 平台写操作仍需用户在原生页面或领域页面助手完成并确认。"
                    )
                )
            ],
            state=ToolResultState.SUCCESS,
            metadata={
                "planId": plan.plan_id,
                "proposal": proposal,
                "json": str(json_path),
                "markdown": str(md_path),
                "steps": len(plan.steps),
            },
        )

    return [
        FunctionTool(
            propose_execution_plan,
            is_read_only=True,
            is_concurrency_safe=False,
        )
    ]
