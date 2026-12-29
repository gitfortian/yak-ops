"""Runtime capability catalog for agent frontends and operators.

The catalog exposes the declarative tool registry, reviewed allowlist and
domain profiles as JSON metadata. The frontend uses it for tool labels and
activity categories, so adding an operation to `operations.yaml` +
`agent-allowlist.yaml` is enough to get a readable UI without touching
TypeScript maps. Profiles are the selectable capability domains of a session.
"""

from __future__ import annotations

import re
from typing import Any

from yak_agent.config import Settings
from yak_agent.domain_profiles import load_domain_profiles
from yak_agent.tools.registry import load_allowlist_entries, load_operations, operation_ui

_TRAILING_NOTE = re.compile(r"\s*（[^）]*）\s*$")
_BUILTIN_PROFILES: dict[str, tuple[str, str]] = {
    "general": ("运维巡检", "跨域运维巡检与只读分析，不执行写操作"),
    "planning": ("实施规划", "跨域只读盘点、模型设计与实施计划，不执行写操作"),
}
# Host-built tools are not REST operations: their display metadata lives here
# next to the catalog because the agent wraps them itself.
_HOST_TOOLS: dict[str, tuple[str, str]] = {
    "get_current_time": ("获取当前时间", "exploring"),
    "memory_search": ("检索长期记忆", "exploring"),
    "read_workspace_file": ("读取工作区文件", "exploring"),
    "list_workspace_files": ("列出工作区文件", "exploring"),
    "read_skill_resource": ("读取技能参考资料", "exploring"),
    "run_skill_script": ("运行技能脚本", "ran"),
    "run_analysis_script": ("运行分析脚本", "ran"),
    "save_model_design": ("保存模型设计", "changed"),
    "propose_model_draft": ("生成模型草稿提案", "changed"),
    "propose_metric_draft": ("生成指标草稿提案", "changed"),
    "propose_execution_plan": ("生成实施计划提案", "changed"),
    "audit_dimension_standards": ("检查模型标准落标", "exploring"),
    "TaskCreate": ("创建任务项", "other"),
    "TaskList": ("查看任务项", "other"),
    "TaskGet": ("读取任务项", "other"),
    "TaskUpdate": ("更新任务项", "other"),
    "reset_tools": ("切换工具组", "other"),
}


def _operation_label(op: dict[str, Any]) -> str:
    ui = operation_ui(op)
    if ui.get("label"):
        return ui["label"]
    label = str(op.get("summary") or op["id"]).strip()
    while _TRAILING_NOTE.search(label):
        label = _TRAILING_NOTE.sub("", label).strip()
    return label or str(op["id"])


def _operation_category(op: dict[str, Any], entry: dict[str, Any]) -> str:
    ui = operation_ui(op)
    if ui.get("category"):
        return ui["category"]
    if entry.get("kind") == "script" or op["id"] == "run_analysis_script":
        return "ran"
    if op.get("risk") == "readonly":
        return "exploring"
    return "changed"


def _profiles(default_profile: str) -> list[dict[str, Any]]:
    profiles: list[dict[str, Any]] = []
    for declared in load_domain_profiles():
        profiles.append(
            {
                "id": declared.name,
                "label": declared.display_name,
                "description": declared.description or declared.display_name,
                "builtin": False,
                "default": declared.name == default_profile,
            }
        )
    for name, (label, description) in _BUILTIN_PROFILES.items():
        profiles.append(
            {
                "id": name,
                "label": label,
                "description": description,
                "builtin": True,
                "default": name == default_profile,
            }
        )
    return profiles


def build_catalog(settings: Settings) -> dict[str, Any]:
    """Build the frontend-facing catalog from the validated configuration."""
    entries = load_allowlist_entries()
    tools: dict[str, dict[str, Any]] = {}
    for op in load_operations():
        tool = str(op.get("id") or "")
        entry = entries.get(tool)
        if not tool or entry is None or entry.get("kind") == "sdk":
            continue
        tools[tool] = {
            "name": tool,
            "label": _operation_label(op),
            "category": _operation_category(op, entry),
            "source": "operation",
            "domain": op.get("domain"),
            "risk": op.get("risk"),
            "surface": op.get("surface"),
            "readOnly": op.get("risk") == "readonly",
        }
    for name, (label, category) in _HOST_TOOLS.items():
        tools[name] = {
            "name": name,
            "label": label,
            "category": category,
            "source": "host",
        }
    return {
        "defaultProfile": settings.profile,
        "profiles": _profiles(settings.profile),
        "tools": tools,
    }
