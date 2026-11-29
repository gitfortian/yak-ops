"""Host-side tool that validates and persists an intelligent-modeling design."""

from __future__ import annotations

import json
import secrets
from datetime import UTC, datetime
from pathlib import Path
from typing import Any

from agentscope.message import TextBlock, ToolResultState
from agentscope.tool import FunctionTool, ToolChunk

from yak_agent.model_design import ModelDesign, parse_design, render_ddl, render_markdown
from yak_agent.service import persistence

_MAX_DESIGN_CHARS = 200_000


def _summary(design: ModelDesign, json_path: Path, md_path: Path) -> str:
    return (
        f"模型设计已保存：{design.design_id}\n"
        f"- JSON：{json_path}\n"
        f"- Markdown：{md_path}\n"
        f"- 维度 {len(design.dimensions)} / 事实 {len(design.facts)} / "
        f"指标 {len(design.metrics)} / 物理表 {len(design.physical_tables)}\n"
        f"- 假设 {len(design.assumptions)} 条；待确认 {len(design.open_questions)} 条；校验警告 {len(design.validation_warnings)} 条\n"
        "- 结构校验通过；Doris DDL 已生成草案（未发布、未执行）。"
    )


def build_model_design_tools(workspace: Any, project_code: int) -> list[FunctionTool]:
    if workspace is None:
        return []
    root = Path(workspace.root)

    async def save_model_design(design_json: str | dict) -> ToolChunk:
        """Validate and save a complete model design, then render Markdown and a Doris DDL draft.

        This only writes workspace artifacts; it never creates platform objects, tasks or schedules.
        The design must include requirement, inventory, dimensions, facts, metrics, physical_tables and mappings.
        Every existing_ref must point at an object listed in inventory; new objects use status="new".

        Args:
            design_json: The complete design as a JSON object or JSON string.
        """
        raw = (
            json.dumps(design_json, ensure_ascii=False)
            if isinstance(design_json, dict)
            else str(design_json or "")
        )
        if len(raw) > _MAX_DESIGN_CHARS:
            return ToolChunk(
                content=[
                    TextBlock(
                        text=f"ModelDesignError: design JSON exceeds {_MAX_DESIGN_CHARS} characters"
                    )
                ],
                state=ToolResultState.ERROR,
            )
        try:
            design = parse_design(design_json)
            if design.project_code is not None and design.project_code != project_code:
                raise ValueError("design project_code does not match the session project")
            design.project_code = project_code
            if not design.design_id:
                stamp = datetime.now(UTC).strftime("%Y%m%dT%H%M%SZ")
                design.design_id = f"design-{stamp}-{secrets.token_hex(2)}"
            models = root / "models"
            models.mkdir(parents=True, exist_ok=True)
            json_path = models / f"{design.design_id}.json"
            if json_path.exists():
                stamp = datetime.now(UTC).strftime("%Y%m%dT%H%M%SZ")
                design.design_id = f"{design.design_id}-{stamp}-{secrets.token_hex(2)}"
                json_path = models / f"{design.design_id}.json"
            md_path = models / f"{design.design_id}.md"
            payload = {
                "design": design.model_dump(mode="json"),
                "validation": {
                    "ok": True,
                    "ddl": "draft",
                    "savedAt": datetime.now(UTC).isoformat(),
                },
            }
            persistence.write_atomic(json_path, json.dumps(payload, ensure_ascii=False, indent=2))
            persistence.write_atomic(md_path, render_markdown(design))
            # Exercise DDL rendering here so a broken model cannot be reported as saved.
            render_ddl(design)
        except (ValueError, TypeError, OSError) as ex:
            return ToolChunk(
                content=[
                    TextBlock(
                        text=(
                            f"ModelDesignError: {str(ex)[:2000]} "
                            "请修正 JSON 后在本轮再次调用 save_model_design；"
                            "不要只回复文字，也不要创建任何任务/平台对象。"
                        )
                    )
                ],
                state=ToolResultState.ERROR,
            )
        return ToolChunk(
            content=[TextBlock(text=_summary(design, json_path, md_path))],
            state=ToolResultState.SUCCESS,
            metadata={
                "designId": design.design_id,
                "json": str(json_path),
                "markdown": str(md_path),
                "dimensions": len(design.dimensions),
                "facts": len(design.facts),
                "metrics": len(design.metrics),
            },
        )

    return [FunctionTool(save_model_design, is_read_only=True, is_concurrency_safe=True)]
