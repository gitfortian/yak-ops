"""Build the AgentScope tool surface from the declarative operation registry.

`operations.yaml` is the single source of truth: every record becomes one
AgentScope FunctionTool with a JSON Schema derived from its params. The executor
owns the cross-cutting rules — project injection, query/body/path routing,
clamping, JSON parsing, envelope checks, truncation — so new operations are
data, not code.

The surface is split into the always-on `basic` group and the optional
`analysis` group. The analysis group carries the big-result tools (full log
download, sandboxed skill scripts, skill resources), so the model must activate
it with `reset_tools` before raw data can enter the conversation.

Risk levels map to the permission system:
- readonly  -> is_read_only=True  -> auto-allowed (read-only fast path);
- write / destructive -> is_read_only=False -> ASK -> HITL confirmation pause.
"""

from __future__ import annotations

import asyncio
import logging
from dataclasses import dataclass
from typing import Any

from agentscope.message import TextBlock, ToolResultState
from agentscope.skill import Skill
from agentscope.tool import FunctionTool, ToolChunk, ToolGroup

from yak_agent.config import Settings
from yak_agent.domain_profiles import (
    DomainProfileError,
    load_domain_profiles,
    validate_domain_profiles,
)
from yak_agent.skill_packages import SkillPackageError, load_skill_packages, packages_in_group
from yak_agent.tools.registry import is_read_only, load_allowlist_entries, load_operations
from yak_agent.tools.runtime import execute
from yak_agent.tools.schema import build_schema
from yak_agent.tools.skill_tools import build_skill_tools
from yak_agent.tools.time_tools import build_time_tools
from yak_agent.tools.validation import ToolConfigurationError, validate_registry
from yak_agent.tools.workspace_tools import build_workspace_tools
from yak_agent.yak_client import YakApiError, YakAuth

_LOGGER = logging.getLogger(__name__)

# `analysis` is a capability gate, not a domain grouping plan
# (docs/commercial/tool-group-plan.md): it only hides big-result tools so raw
# logs stay in the sandbox. Scenario skills stay in `basic`; the group carries
# tools, not instructions. Domain groups (data-sync/modeling/...) remain a
# separate commercial phase.
_ANALYSIS_GROUP = "analysis"
_ANALYSIS_OPERATION_IDS = frozenset({"download_task_log"})
# Profiles that are not tied to one domain: `planning` inventories every domain
# without analysis, `general` is the cross-domain ops/inspection view.
_BUILTIN_PROFILES = frozenset({"planning", "general"})
_ANALYSIS_GROUP_DESCRIPTION = (
    "大数据量日志与跨实例分析：下载完整日志、执行技能包内置脚本、读取技能参考资料。"
    "需要全量日志根因、跨实例聚合、耗时排序或批量统计时激活；简单状态查询不需要。"
)
_ANALYSIS_GROUP_INSTRUCTIONS = (
    "全量日志/多实例分析按技能 data-sync-troubleshooting 的说明执行内置脚本"
    "（run_skill_script，args_json 传参数），脚本在沙箱内处理全量数据、只返回结论；"
    "概览/趋势聚合按 data-sync-overview 的说明处理；不要用 query_task_log 反复翻页"
    "把原始日志读进上下文。"
)


@dataclass(frozen=True)
class ToolSurface:
    """The always-on tools, optional tool groups, and their skill catalog."""

    basic: list[FunctionTool]
    groups: list[ToolGroup]
    skills: list[Skill]
    profile: str

    def all_tools(self) -> list[FunctionTool]:
        """Every built tool, flattened (group visibility is a runtime concern)."""
        return [*self.basic, *(tool for group in self.groups for tool in group.tools)]


def _visible(op: dict[str, Any], profile: str, broad: bool) -> bool:
    """Tool visibility by surface (agent-business-integration-plan §5.3)."""
    surface = op["surface"]
    if surface == "platform":
        return True
    if surface == "inventory":
        # `planning` and `general` inventory every domain; a domain profile only
        # needs its own projection (otherwise listings would be duplicated).
        return broad or op["domain"] == profile
    if profile == "general":
        # The ops view may use read-only domain tools (overview/detail/preview)
        # so it can drill into any domain, but never domain writes.
        return op.get("risk") == "readonly"
    return op["domain"] == profile


def _resolve_profile(settings: Settings, profile: str | None) -> str:
    """Validate the requested profile against the built-in and declared ones."""
    profile = profile or settings.profile
    try:
        profiles = load_domain_profiles()
        validate_domain_profiles(
            profiles,
            load_operations(),
            load_allowlist_entries(),
            prompt_dir=settings.prompt_dir,
        )
    except DomainProfileError as ex:
        raise ToolConfigurationError(str(ex)) from ex
    names = {declared.name for declared in profiles}
    if profile not in _BUILTIN_PROFILES and profile not in names:
        raise ToolConfigurationError(
            f"unknown agent profile {profile!r}; expected one of "
            f"{sorted(_BUILTIN_PROFILES)} or {sorted(names)}"
        )
    return profile


def _skill_visible(package: Any, profile: str, broad: bool, available: set[str]) -> bool:
    """A skill loads only for its own domain (or a broad profile) and only when
    every tool it declares is visible in the current surface."""
    domain = package.dir.parent.name
    if domain != "platform" and not broad and domain != profile:
        return False
    return all(tool in available for tool in (package.manifest.get("required_tools") or []))


def build_auth(settings: Settings, session_id: str = "") -> YakAuth:
    """Build the host-side auth for CLI use (token or a supplied session)."""
    return YakAuth(
        base_url=settings.yak_ops_base_url,
        token=settings.yak_ops_token,
        session_id=session_id,
    )


def build_tool_surface(
    settings: Settings,
    auth: YakAuth | None = None,
    workspace: Any | None = None,
    project_code: int | None = None,
    profile: str | None = None,
) -> ToolSurface:
    """Materialize the registry as basic tools plus optional domain groups.

    `project_code` is the workspace the caller is currently in; every REST
    call is scoped to it. `workspace` (a SessionWorkspace) enables the
    persistent PTC working directory and the read/list workspace tools.
    `profile` selects the tool surface: a declared domain (default from
    settings), `planning` (every domain's inventory, no analysis) or `general`
    (the cross-domain ops/inspection view with analysis but no writes).
    """
    if not project_code:
        raise YakApiError("project_code is required; refusing to build tools without a workspace")
    validate_registry()
    profile = _resolve_profile(settings, profile)
    planning = profile == "planning"
    broad = profile in _BUILTIN_PROFILES
    auth = auth or build_auth(settings)

    try:
        packages = load_skill_packages()
    except SkillPackageError as ex:
        raise ToolConfigurationError(str(ex)) from ex
    # The group is a capability gate, not a skill package: scenario skills stay
    # in `basic` and tell the model when to activate the heavy tools. The
    # planning profile has no analysis group at all.
    grouped = settings.analysis_group_enabled and not planning

    allowlisted = load_allowlist_entries()
    basic_tools: list[FunctionTool] = []
    analysis_tools: list[FunctionTool] = []
    for op in load_operations():
        if op["id"] not in allowlisted:
            continue  # allowlist enforcement: not reviewed, not exposed
        if not _visible(op, profile, broad):
            continue
        tool = _operation_tool(op, auth, project_code)
        if op["id"] in _ANALYSIS_OPERATION_IDS:
            if grouped:
                analysis_tools.append(tool)
            elif not planning:
                basic_tools.append(tool)
            continue
        basic_tools.append(tool)
    basic_tools.extend(build_time_tools())

    # PTC tool: opt-in only (`YAK_AGENT_PTC_ENABLED`). Code execution is never
    # auto-approved: if enabled, the tool is registered as a non-read-only
    # action, so every run pauses for HITL confirmation. The grouped profile
    # exposes only skill-shipped recipes (`run_skill_script`), so ad-hoc code
    # cannot bypass the reviewed skill package; the flat profile keeps it.
    if not grouped and not planning:
        ptc_tool = _build_ptc_tool(settings, auth, workspace, project_code)
        if ptc_tool is not None:
            basic_tools.append(ptc_tool)

    if workspace is not None:
        basic_tools.extend(build_workspace_tools(workspace))

    # Skills load only when their domain applies and every declared tool is
    # visible in the basic surface or the analysis group. This keeps
    # write-oriented scenarios out of read-only profiles and domain scenarios
    # out of other domains' profiles.
    available = {tool.name for tool in basic_tools} | {"memory_search"}
    if grouped:
        available |= set(_ANALYSIS_OPERATION_IDS)
    if not planning:
        # Skill tools are built after filtering; declare them as available so
        # scenarios that depend on them are not dropped.
        available |= {"read_skill_resource", "run_skill_script"}
    packages = [
        package for package in packages if _skill_visible(package, profile, broad, available)
    ]
    basic_packages = packages_in_group(packages, "basic")
    analysis_packages = packages_in_group(packages, "analysis")

    # Resource/script tools follow the same gate: the scenario skills are
    # always visible, but their scripts run in the analysis group.
    if planning:
        skill_tools: list[FunctionTool] = []
    else:
        skill_tools = build_skill_tools(
            packages,
            settings=settings,
            auth=auth,
            workspace=workspace,
            project_code=project_code,
        )
    if grouped:
        analysis_tools.extend(skill_tools)
        if not any(tool.name == "run_skill_script" for tool in analysis_tools):
            _LOGGER.warning(
                "analysis group is enabled but run_skill_script is unavailable "
                "(no sandboxed backend); skill scripts cannot run until cocoon is installed"
            )
    else:
        basic_tools.extend(skill_tools)

    groups: list[ToolGroup] = []
    skills = list(basic_packages)
    if grouped:
        groups.append(
            ToolGroup(
                name=_ANALYSIS_GROUP,
                description=_ANALYSIS_GROUP_DESCRIPTION,
                instructions=_ANALYSIS_GROUP_INSTRUCTIONS,
                tools=analysis_tools,
                skills_or_loaders=[package.skill for package in analysis_packages],
            )
        )
    else:
        basic_tools.extend(analysis_tools)
        skills.extend(analysis_packages)

    return ToolSurface(
        basic=basic_tools,
        groups=groups,
        skills=[package.skill for package in skills],
        profile=profile,
    )


def build_tools(
    settings: Settings,
    auth: YakAuth | None = None,
    workspace: Any | None = None,
    project_code: int | None = None,
    profile: str | None = None,
) -> list[FunctionTool]:
    """Every tool the active profile builds, flattened — kept for tests and
    non-Agent callers. The grouped profile intentionally omits
    `run_analysis_script`; the Agent itself uses `build_tool_surface` so
    optional groups stay gated.
    """
    return build_tool_surface(settings, auth, workspace, project_code, profile).all_tools()


def _operation_tool(op: dict[str, Any], auth: YakAuth, project_code: int) -> FunctionTool:
    readonly = is_read_only(op)

    async def async_runner(_op: dict[str, Any] = op, **kwargs: Any) -> str:
        # yak_client is synchronous (it is also used inside analysis
        # scripts); run it off the API event loop so one slow API call
        # cannot freeze every session.
        return await asyncio.to_thread(execute, _op, auth, kwargs, project_code)

    return FunctionTool(
        async_runner,
        name=op["id"],
        description=f"[{op.get('domain', '')}] {op['summary']}\n\n{op.get('description', '').strip()}",
        input_schema=build_schema(op),
        is_read_only=readonly,
        is_concurrency_safe=readonly,
    )


def _build_ptc_tool(
    settings: Settings,
    auth: YakAuth,
    workspace: Any | None,
    project_code: int,
) -> FunctionTool | None:
    try:
        from yak_agent.ptc import runner as _ptc

        if not (settings.ptc_enabled and (_ptc.cocoon_available() or settings.ptc_allow_unsafe)):
            return None

        async def run_analysis_script(code: str, timeout_seconds: int = 60) -> ToolChunk:
            """Write and run a Python analysis script in the sandboxed executor (cocoon: host mounts read-only, process limits, per-run proxy token). The user is asked to confirm each run. Use for log root-cause analysis (download the FULL log via download_task_log, grep the Caused by chain), cross-instance aggregation, or anything too large to fit in context. The SDK functions (list_sync_tasks, get_sync_task, list_sync_instances, get_sync_instance_detail, query_task_log, download_task_log, preview_sync_task, get_sync_overview) return parsed dicts; writes are disabled inside scripts. Print conclusions — only stdout returns to you, stdout is truncated at 16 KB (the full output is offloaded to the workspace when that happens). Files you write in the current directory persist across turns.

            Args:
                code: Python 3 script body. `import yak_agent_sdk as sdk` then call its functions; print the conclusion.
                timeout_seconds: Wall-clock limit, 5-300.
            """
            workdir = workspace.root if workspace is not None else None
            result = await asyncio.to_thread(
                _ptc.run_analysis,
                code,
                timeout_seconds,
                workdir=workdir,
                workspace=workspace,
                allow_unsafe=settings.ptc_allow_unsafe,
                auth=auth,
                project_code=project_code,
            )
            return ToolChunk(
                content=[TextBlock(text=_ptc.format_result(result))],
                state=(
                    ToolResultState.SUCCESS
                    if result.get("exitCode") == 0
                    else ToolResultState.ERROR
                ),
                metadata={
                    key: result[key]
                    for key in ("backend", "exitCode", "durationMs")
                    if key in result
                },
            )

        return FunctionTool(run_analysis_script, is_read_only=False, is_concurrency_safe=False)
    except Exception as ex:  # noqa: BLE001 - PTC is an enhancement; absence keeps form 1
        _LOGGER.warning("PTC tool registration skipped: %s", ex)
        return None
