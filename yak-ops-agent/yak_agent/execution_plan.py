"""Structured cross-domain implementation plan schema and rendering.

The plan is a user-reviewable workspace artifact. It never writes platform
objects by itself; platform writes stay in the target domain with human
confirmation.
"""

from __future__ import annotations

import json
import re
from typing import Annotated, Any, Literal

from pydantic import BaseModel, BeforeValidator, ConfigDict, Field, field_validator, model_validator

from yak_agent.model_design import InventoryAsset

_SAFE_ID = re.compile(r"^[A-Za-z0-9][A-Za-z0-9_-]{0,63}$")
_STEP_ID = re.compile(r"^[A-Za-z0-9][A-Za-z0-9_-]{0,63}$")
_DATA_SYNC_EXACT = frozenset({"/data-sync", "/data-sync?create=1"})
_DATA_SYNC_TASK = re.compile(r"^/data-sync/[1-9][0-9]*/(edit|detail)$")
_DATA_SYNC_TASK_EDIT = re.compile(r"^/data-sync/[1-9][0-9]*/edit$")
_MODEL_INDEX = "/kimball/models/positive"
_MODEL_DETAIL = re.compile(r"^/kimball/models/positive\?modelId=[A-Za-z0-9][A-Za-z0-9._-]{0,63}$")

MAX_PLAN_CHARS = 200_000
MAX_PAYLOAD_BYTES = 64 * 1024
MAX_STEPS = 12

_PLANNING_ACTIONS = frozenset({"inspect", "model_design", "model_draft"})


def _as_list(value: Any) -> Any:
    if isinstance(value, str):
        return [item.strip() for item in re.split(r"[,，;；]", value) if item.strip()]
    return value


StringList = Annotated[list[str], BeforeValidator(_as_list)]


def _snake_key(key: str) -> str:
    return re.sub(r"(?<!^)(?=[A-Z])", "_", str(key)).lower()


def _snake_keys(value: Any) -> Any:
    if isinstance(value, dict):
        return {_snake_key(key): _snake_keys(item) for key, item in value.items()}
    if isinstance(value, list):
        return [_snake_keys(item) for item in value]
    return value


def _domain(value: Any) -> str:
    raw = str(value or "").strip().lower().replace("_", "-")
    return "platform" if raw == "planning" else raw


def _token(value: Any) -> str:
    return str(value or "").strip().lower().replace("-", "_")


Domain = Annotated[
    Literal["data-sync", "modeling", "schedule", "datasource", "platform", "manual"],
    BeforeValidator(_domain),
]
ActionType = Annotated[
    Literal["inspect", "model_design", "model_draft", "handoff", "manual"],
    BeforeValidator(_token),
]
ExecutionKind = Annotated[
    Literal["planning_agent", "page_assistant", "native_page", "manual"],
    BeforeValidator(_token),
]
AssetStatus = Annotated[
    Literal["available", "needs_change", "missing", "blocked", "unknown"],
    BeforeValidator(_token),
]


def is_allowed_plan_route(route: str, *, page_assistant: bool = False) -> bool:
    """Allow only known local routes; never external URLs or arbitrary queries."""
    value = str(route or "").strip()
    if not value or not value.startswith("/") or value.startswith("//"):
        return False
    if "\\" in value or any(ord(char) < 32 for char in value):
        return False
    if page_assistant:
        return bool(_DATA_SYNC_TASK_EDIT.fullmatch(value))
    if value in _DATA_SYNC_EXACT:
        return True
    if _DATA_SYNC_TASK.fullmatch(value):
        return True
    return bool(value == _MODEL_INDEX or _MODEL_DETAIL.fullmatch(value))


class PlanRequirement(BaseModel):
    model_config = ConfigDict(extra="ignore")

    goal: str = Field(min_length=1, max_length=2000)
    deliverables: StringList = Field(min_length=1, max_length=20)
    in_scope: StringList = Field(default_factory=list, max_length=30)
    out_of_scope: StringList = Field(default_factory=list, max_length=30)
    acceptance: StringList = Field(min_length=1, max_length=20)

    @field_validator("goal")
    @classmethod
    def _clean_goal(cls, value: str) -> str:
        return value.strip()


class PlanInventoryAsset(InventoryAsset):
    status: AssetStatus


class PlanGap(BaseModel):
    model_config = ConfigDict(extra="ignore")

    description: str = Field(min_length=1, max_length=500)
    impact: str = Field(min_length=1, max_length=500)
    resolution: str = Field(min_length=1, max_length=500)


class PlanHandoff(BaseModel):
    model_config = ConfigDict(extra="ignore")

    route: str = Field(default="", max_length=300)
    instruction: str = Field(default="", max_length=2000)


class PlanVerification(BaseModel):
    model_config = ConfigDict(extra="ignore")

    description: str = Field(min_length=1, max_length=500)
    tools: StringList = Field(min_length=1, max_length=8)

    @field_validator("tools")
    @classmethod
    def _readonly_verification_tools(cls, value: list[str]) -> list[str]:
        from yak_agent.tools.registry import load_operations

        tools = [str(item).strip() for item in value if str(item).strip()]
        if not tools:
            raise ValueError("verification.tools must not be empty")
        operations = {str(op.get("id")): op for op in load_operations()}
        for name in tools:
            op = operations.get(name)
            if op is None:
                raise ValueError(f"verification tool {name!r} is not in the operation registry")
            if op.get("risk") != "readonly":
                raise ValueError(f"verification tool {name!r} must be readonly")
            if op.get("surface") not in {"platform", "inventory"}:
                raise ValueError(
                    f"verification tool {name!r} is not visible in the planning profile"
                )
        return tools


class PlanStep(BaseModel):
    model_config = ConfigDict(extra="ignore")

    id: str = Field(min_length=1, max_length=64)
    title: str = Field(min_length=1, max_length=200)
    domain: Domain
    action_type: ActionType
    action: str = Field(min_length=1, max_length=1000)
    depends_on: StringList = Field(default_factory=list, max_length=12)
    execution_kind: ExecutionKind
    handoff: PlanHandoff = Field(default_factory=PlanHandoff)
    verification: PlanVerification

    @field_validator("id")
    @classmethod
    def _safe_id(cls, value: str) -> str:
        value = value.strip()
        if not _STEP_ID.fullmatch(value):
            raise ValueError("step id must be a safe identifier")
        return value

    @field_validator("title", "action")
    @classmethod
    def _trim_text(cls, value: str) -> str:
        return value.strip()

    @model_validator(mode="after")
    def _check_execution_kind(self) -> PlanStep:
        kind = self.execution_kind
        if kind == "planning_agent":
            if self.action_type not in _PLANNING_ACTIONS:
                raise ValueError("planning_agent steps may only inspect, design or propose drafts")
            if self.handoff.route:
                raise ValueError("planning_agent steps must not carry a route")
        elif kind in {"page_assistant", "native_page"}:
            if self.action_type != "handoff":
                raise ValueError("page steps must use action_type=handoff")
            if not self.handoff.route:
                raise ValueError(f"{kind} steps require handoff.route")
            if not is_allowed_plan_route(
                self.handoff.route, page_assistant=kind == "page_assistant"
            ):
                raise ValueError(f"handoff route {self.handoff.route!r} is not allowed")
        elif self.handoff.route and not is_allowed_plan_route(self.handoff.route):
            raise ValueError(f"handoff route {self.handoff.route!r} is not allowed")
        return self


class ExecutionPlan(BaseModel):
    model_config = ConfigDict(extra="ignore")

    @model_validator(mode="before")
    @classmethod
    def _normalize_sections(cls, data: Any) -> Any:
        if not isinstance(data, dict):
            return data
        data = dict(data)
        for key in ("inventory", "gaps", "steps"):
            if isinstance(data.get(key), dict):
                data[key] = [data[key]]
        for key in ("assumptions", "open_questions", "validation_warnings"):
            if isinstance(data.get(key), str):
                data[key] = _as_list(data[key])
        return data

    plan_id: str = ""
    project_code: int | None = None
    title: str = Field(min_length=1, max_length=200)
    requirement: PlanRequirement
    inventory: list[PlanInventoryAsset] = Field(min_length=1, max_length=50)
    gaps: list[PlanGap] = Field(default_factory=list, max_length=20)
    steps: list[PlanStep] = Field(min_length=1, max_length=MAX_STEPS)
    assumptions: StringList = Field(default_factory=list, max_length=30)
    open_questions: StringList = Field(default_factory=list, max_length=30)
    validation_warnings: StringList = Field(default_factory=list, max_length=30)

    @field_validator("plan_id")
    @classmethod
    def _safe_plan_id(cls, value: str) -> str:
        value = str(value or "").strip()
        if value and not _SAFE_ID.fullmatch(value):
            raise ValueError("plan_id must contain only letters, digits, _ or -")
        return value

    @field_validator("title")
    @classmethod
    def _trim_title(cls, value: str) -> str:
        return value.strip()

    @model_validator(mode="after")
    def _cross_checks(self) -> ExecutionPlan:
        self._check_inventory_evidence()
        self._check_steps()
        return self

    def _check_inventory_evidence(self) -> None:
        for asset in self.inventory:
            if asset.status != "unknown" and not asset.evidence:
                raise ValueError(
                    f"inventory asset {asset.id!r} ({asset.status}) requires tool evidence"
                )

    def _check_steps(self) -> None:
        ids = [step.id for step in self.steps]
        if len(ids) != len(set(ids)):
            raise ValueError("duplicate step ids")
        known = set(ids)
        for step in self.steps:
            unknown = [dep for dep in step.depends_on if dep not in known]
            if unknown:
                raise ValueError(f"step {step.id!r} depends on unknown steps: {', '.join(unknown)}")
            if step.id in step.depends_on:
                raise ValueError(f"step {step.id!r} cannot depend on itself")
        visiting: set[str] = set()
        visited: set[str] = set()
        by_id = {step.id: step for step in self.steps}

        def visit(step_id: str) -> None:
            if step_id in visited:
                return
            if step_id in visiting:
                raise ValueError(f"step dependency cycle detected at {step_id!r}")
            visiting.add(step_id)
            for dep in by_id[step_id].depends_on:
                visit(dep)
            visiting.remove(step_id)
            visited.add(step_id)

        for step_id in ids:
            visit(step_id)


def parse_execution_plan(payload: str | dict[str, Any]) -> ExecutionPlan:
    """Parse JSON (or a dict) into a validated ExecutionPlan."""
    if isinstance(payload, dict):
        data = dict(payload)
    else:
        text = str(payload or "").strip()
        if text.startswith("```"):
            text = text.strip("`")
            if text.startswith("json"):
                text = text[4:]
        try:
            data = json.loads(text)
        except json.JSONDecodeError as ex:
            raise ValueError(f"plan JSON is invalid: {ex}") from ex
    if not isinstance(data, dict):
        raise ValueError("plan JSON must be an object")
    data = _snake_keys(data)
    data["plan_id"] = str(data.get("plan_id") or "").strip()
    return ExecutionPlan.model_validate(data)


def execution_plan_payload(plan: ExecutionPlan) -> dict[str, Any]:
    """Build the compact camelCase payload stored in the proposal envelope."""
    payload = {
        "planId": plan.plan_id,
        "title": plan.title,
        "requirement": {
            "goal": plan.requirement.goal,
            "deliverables": plan.requirement.deliverables,
            "inScope": plan.requirement.in_scope,
            "outOfScope": plan.requirement.out_of_scope,
            "acceptance": plan.requirement.acceptance,
        },
        "inventory": [
            {
                "assetType": asset.asset_type,
                "id": asset.id,
                "name": asset.name,
                "status": asset.status,
            }
            for asset in plan.inventory
        ],
        "gaps": [
            {"description": gap.description, "impact": gap.impact, "resolution": gap.resolution}
            for gap in plan.gaps
        ],
        "steps": [
            {
                "id": step.id,
                "title": step.title,
                "domain": step.domain,
                "actionType": step.action_type,
                "action": step.action,
                "dependsOn": step.depends_on,
                "executionKind": step.execution_kind,
                "handoff": {
                    **({"route": step.handoff.route} if step.handoff.route else {}),
                    **(
                        {"instruction": step.handoff.instruction}
                        if step.handoff.instruction
                        else {}
                    ),
                },
                "verification": {
                    "description": step.verification.description,
                    "tools": step.verification.tools,
                },
            }
            for step in plan.steps
        ],
        "assumptions": plan.assumptions,
        "openQuestions": plan.open_questions,
        "validationWarnings": plan.validation_warnings,
    }
    return payload


def execution_plan_warnings(plan: ExecutionPlan) -> list[str]:
    warnings = list(plan.validation_warnings)
    warnings.extend(f"设计假设：{item}" for item in plan.assumptions)
    warnings.extend(f"待确认：{item}" for item in plan.open_questions)
    warnings.extend(f"缺口：{gap.description}" for gap in plan.gaps)
    return list(dict.fromkeys(warnings))


def render_plan_markdown(plan: ExecutionPlan) -> str:
    lines = [
        f"# 实施计划：{plan.title}",
        "",
        f"- 计划 ID：`{plan.plan_id}`",
        f"- 项目编码：`{plan.project_code}`" if plan.project_code is not None else "- 项目编码：-",
        f"- 步骤数：{len(plan.steps)}",
        "",
        "## 需求",
        "",
        f"**目标**：{plan.requirement.goal}",
        "",
    ]
    sections = (
        ("交付物", plan.requirement.deliverables),
        ("范围内", plan.requirement.in_scope),
        ("范围外", plan.requirement.out_of_scope),
        ("验收标准", plan.requirement.acceptance),
    )
    for title, items in sections:
        if not items:
            continue
        lines.append(f"**{title}**：")
        lines.extend(f"- {item}" for item in items)
        lines.append("")
    lines.extend(["## 资产盘点", ""])
    for asset in plan.inventory:
        lines.append(
            f"- `{asset.id}` {asset.name}（{asset.asset_type}，{asset.status}）"
            + (f"：{asset.notes}" if asset.notes else "")
        )
    if plan.gaps:
        lines.extend(["", "## 差距", ""])
        for gap in plan.gaps:
            lines.append(f"- {gap.description}；影响：{gap.impact}；处理：{gap.resolution}")
    lines.extend(["", "## 步骤", ""])
    for index, step in enumerate(plan.steps, 1):
        deps = "、".join(step.depends_on) if step.depends_on else "无"
        lines.extend(
            [
                f"### {index}. {step.title} (`{step.id}`)",
                "",
                f"- 域：{step.domain}",
                f"- 动作：{step.action}",
                f"- 依赖：{deps}",
                f"- 执行方式：{step.execution_kind}",
            ]
        )
        if step.handoff.route:
            lines.append(f"- 交接页面：`{step.handoff.route}`")
        if step.handoff.instruction:
            lines.append(f"- 交接说明：{step.handoff.instruction}")
        lines.append(
            f"- 验收：{step.verification.description}（工具：{', '.join(step.verification.tools)}）"
        )
        lines.append("")
    for title, items in (
        ("假设", plan.assumptions),
        ("待确认", plan.open_questions),
        ("校验警告", plan.validation_warnings),
    ):
        if not items:
            continue
        lines.extend([f"## {title}", ""])
        lines.extend(f"- {item}" for item in items)
        lines.append("")
    return "\n".join(lines).rstrip() + "\n"
