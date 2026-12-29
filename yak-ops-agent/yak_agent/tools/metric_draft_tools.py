"""Host-side tool that proposes an atom-indicator draft from a saved model design."""

from __future__ import annotations

import json
import re
from pathlib import Path
from typing import Any

from agentscope.message import TextBlock, ToolResultState
from agentscope.tool import FunctionTool, ToolChunk

from yak_agent.metric_draft import build_metric_draft_payload
from yak_agent.model_design import parse_design
from yak_agent.tools.proposal_envelope import new_proposal

_DESIGN_ID = re.compile(r"^[A-Za-z0-9][A-Za-z0-9_-]{0,63}$")


def build_metric_draft_tools(
    workspace: Any,
    project_code: int,
    proposal_sink: Any | None = None,
) -> list[FunctionTool]:
    if workspace is None:
        return []
    root = Path(workspace.root)

    async def propose_metric_draft(
        design_id: str,
        metric_name: str,
        domain_id: str,
        bus_process_id: str,
        bus_type_id: str = "",
        unit_id: str = "",
        calculate_function: str = "",
        decimal_number: int = 0,
        remove_duplicates: bool = True,
    ) -> ToolChunk:
        """Create a user-confirmed atom-indicator draft proposal from a saved model design.

        This never writes to the platform. Only a new atomic metric can be proposed;
        the user confirms in the UI and the platform creates a submit=false draft.
        domain_id and bus_process_id must come from list_data_domains and
        list_business_processes; bus_type_id and unit_id are optional IDs from inventory.

        Args:
            design_id: Saved design id from save_model_design.
            metric_name: Metric name in the saved design (atomic, status=new).
            domain_id: Data domain id from list_data_domains.
            bus_process_id: Business process id from list_business_processes.
            bus_type_id: Optional business type id.
            unit_id: Optional measurement unit id.
            calculate_function: Optional COUNT/SUM/AVG/MAX/MIN/RATE/RANK/OTHER; inferred when omitted.
            decimal_number: Decimal digits, default 0.
            remove_duplicates: Whether to remove duplicates, default true.
        """
        try:
            design_key = str(design_id or "").strip()
            if not _DESIGN_ID.fullmatch(design_key):
                raise ValueError("design_id is invalid")
            json_path = root / "models" / f"{design_key}.json"
            if not json_path.is_file():
                raise ValueError(f"design {design_key!r} not found; call save_model_design first")
            stored = json.loads(json_path.read_text(encoding="utf-8"))
            raw_design = stored.get("design") if isinstance(stored, dict) else stored
            design = parse_design(raw_design)
            if design.project_code is not None and design.project_code != project_code:
                raise ValueError("design project_code does not match the session project")
            decimal_value = 0 if decimal_number is None else int(decimal_number)
            payload, warnings = build_metric_draft_payload(
                design,
                metric_name=metric_name,
                domain_id=domain_id,
                bus_process_id=bus_process_id,
                bus_type_id=bus_type_id,
                unit_id=unit_id,
                calculate_function=calculate_function,
                decimal_number=decimal_value,
                remove_duplicates=bool(remove_duplicates),
            )
            if proposal_sink is None:
                raise ValueError("当前会话不支持指标草稿提案")
            indicator = payload["indicator"]
            summary = (
                f"根据设计 {design_key} 创建原子指标草稿：{indicator['cnName']} "
                f"（{indicator['enShortName']}）"
            )
            proposal = new_proposal("metric_draft_proposal", summary, warnings, payload)
            proposal_sink(proposal)
        except (ValueError, TypeError, json.JSONDecodeError, OSError) as ex:
            return ToolChunk(
                content=[
                    TextBlock(
                        text=(
                            f"MetricDraftProposalError: {str(ex)[:2000]} "
                            "请修正参数后重试；不要声称已创建平台对象。"
                        )
                    )
                ],
                state=ToolResultState.ERROR,
            )
        return ToolChunk(
            content=[
                TextBlock(
                    text=(
                        f"已生成指标草稿提案：{summary}\n"
                        "- 状态：待用户确认；在界面点击“创建指标草稿”后才会写入平台。\n"
                        "- 仅创建 submit=false 的原子指标草稿，不会生成版本、发布或创建派生/复合指标。"
                    )
                )
            ],
            state=ToolResultState.SUCCESS,
            metadata={
                "proposal": proposal,
                "designId": design_key,
                "metricName": payload["metricName"],
            },
        )

    return [
        FunctionTool(
            propose_metric_draft,
            is_read_only=True,
            is_concurrency_safe=False,
        )
    ]
