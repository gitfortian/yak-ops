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
from yak_agent.page_context import PageContext, PageSpec
from yak_agent.skill_packages import SkillPackageError, load_skill_packages, packages_in_group
from yak_agent.tools.model_design_tools import build_model_design_tools
from yak_agent.tools.page_scope import PageToolGuard
from yak_agent.tools.proposal_tools import ProposalSink, build_proposal_tool
from yak_agent.tools.registry import is_read_only, load_allowlist_entries, load_operations
from yak_agent.tools.runtime import execute
from yak_agent.tools.schema import build_schema
from yak_agent.tools.skill_tools import build_skill_tools
from yak_agent.tools.task_tools import build_task_tools
from yak_agent.tools.time_tools import build_time_tools
from yak_agent.tools.validation import ToolConfigurationError, validate_registry
from yak_agent.tools.workspace_tools import build_workspace_tools
from yak_agent.yak_client import YakApiError, YakAuth

_LOGGER = logging.getLogger(__name__)

# `analysis` is a capability gate, not a domain grouping plan
# (docs/commercial/tool-group-plan.md): it carries sandboxed script execution
# (run_skill_script / read_skill_resource), so raw logs never enter the
# conversation. Scenario skills stay in `basic`; the group carries tools, not
# instructions. Domain groups (data-sync/modeling/...) remain a separate
# commercial phase.
_ANALYSIS_GROUP = "analysis"
# Profiles that are not tied to one domain: `planning` inventories every domain
# without analysis, `general` is the cross-domain ops/inspection view.
_BUILTIN_PROFILES = frozenset({"planning", "general"})
_ANALYSIS_GROUP_DESCRIPTION = (
    "大数据量日志与跨实例分析：执行技能包内置脚本、读取技能参考资料。"
    "需要全量日志根因、跨实例聚合、耗时排序或批量统计时激活；简单状态查询不需要。"
)
_ANALYSIS_GROUP_INSTRUCTIONS = (
    "全量日志/多实例分析按技能说明执行内置脚本（run_skill_script，args_json 传参数）："
    "脚本在沙箱内下载完整日志并处理，只返回结论。不要尝试把日志正文读进上下文，"
    "模型侧没有日志查询工具。概览/趋势聚合按 data-sync-overview 的说明处理。"
)


@dataclass(frozen=True)
class ToolSurface:
    """The always-on tools, optional tool groups, and their skill catalog."""

    basic: list[Any]
    groups: list[ToolGroup]
    skills: list[Skill]
    profile: str

    def all_tools(self) -> list[Any]:
        """Every built tool, flattened (group visibility is a runtime concern)."""
        return [*self.basic, *(tool for group in self.groups for tool in group.tools)]


def _visible(op: dict[str, Any], profile: str, broad: bool) -> bool:
    """Tool visibility by surface (agent-business-integration-plan §5.3)."""
    surface = op["surface"]
    if surface == "page":
        return False  # page sessions receive these through their own page spec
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


def _build_page_surface(
    settings: Settings,
    *,
    auth: YakAuth,
    project_code: int,
    page_spec: PageSpec,
    page_context: PageContext | None,
    proposal_sink: ProposalSink | None,
    profile: str | None,
) -> ToolSurface:
    """Page sessions expose only the reviewed read-only tools of one page."""
    if not project_code:
        raise YakApiError("project_code is required; refusing to build tools without a workspace")
    validate_registry()
    if page_context is None:
        raise ToolConfigurationError(
            f"page {page_spec.id!r} requires a page context for object scoping"
        )
    guard = PageToolGuard(page_context, auth, project_code)
    allowlisted = load_allowlist_entries()
    operations = {
        str(op.get("id", "")): op
        for op in load_operations()
        if str(op.get("id", "")) in allowlisted
    }
    tools: list[FunctionTool] = []
    for tool_name in page_spec.tools:
        op = operations.get(tool_name)
        if op is None:
            raise ToolConfigurationError(
                f"page {page_spec.id!r} tool {tool_name!r} is not allowlisted"
            )
        if not is_read_only(op):
            raise ToolConfigurationError(
                f"page {page_spec.id!r} exposes non-readonly tool {tool_name!r}"
            )
        tools.append(_operation_tool(op, auth, project_code, guard=guard))
    tools.extend(build_time_tools())
    if page_spec.form is not None:
        if proposal_sink is None:
            raise ToolConfigurationError(f"page {page_spec.id!r} has a form but no proposal sink")
        tools.append(build_proposal_tool(page_spec, page_spec.form, proposal_sink))
    return ToolSurface(basic=tools, groups=[], skills=[], profile=profile or "page")


def build_tool_surface(
    settings: Settings,
    auth: YakAuth | None = None,
    workspace: Any | None = None,
    project_code: int | None = None,
    profile: str | None = None,
    *,
    page_spec: PageSpec | None = None,
    page_context: PageContext | None = None,
    proposal_sink: ProposalSink | None = None,
) -> ToolSurface:
    """Materialize the registry as basic tools plus optional domain groups.

    `project_code` is the workspace the caller is currently in; every REST
    call is scoped to it. `workspace` (a SessionWorkspace) enables the
    persistent PTC working directory and the read/list workspace tools.
    `profile` selects the tool surface: a declared domain (default from
    settings), `planning` (every domain's inventory, no analysis) or `general`
    (the cross-domain ops/inspection view with analysis but no writes).
    `page_spec` limits the surface to one page's reviewed read-only tools.
    """
    if not project_code:
        raise YakApiError("project_code is required; refusing to build tools without a workspace")
    auth = auth or build_auth(settings)
    if page_spec is not None:
        return _build_page_surface(
            settings,
            auth=auth,
            project_code=project_code,
            page_spec=page_spec,
            page_context=page_context,
            proposal_sink=proposal_sink,
            profile=profile,
        )
    validate_registry()
    profile = _resolve_profile(settings, profile)
    planning = profile == "planning"
    broad = profile in _BUILTIN_PROFILES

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
        basic_tools.append(tool)
    basic_tools.extend(build_time_tools())
    basic_tools.extend(build_task_tools())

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
        if profile == "planning":
            basic_tools.extend(build_model_design_tools(workspace, project_code))

    # Skills load only when their domain applies and every declared tool is
    # visible in the basic surface or the analysis group. This keeps
    # write-oriented scenarios out of read-only profiles and domain scenarios
    # out of other domains' profiles.
    available = {tool.name for tool in basic_tools} | {"memory_search"}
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
    *,
    page_spec: PageSpec | None = None,
    page_context: PageContext | None = None,
    proposal_sink: ProposalSink | None = None,
    include_workspace_tools: bool = True,
    include_ptc: bool = True,
) -> list[Any]:
    """Materialize the registry as AgentScope tools bound to one workspace.

    `project_code` is the workspace the caller is currently in; every REST
    call is scoped to it. `workspace` (a SessionWorkspace) enables the
    persistent PTC working directory and the read/list workspace tools.
    `page_spec` limits the surface to one page's reviewed read-only tools.
    """
    del include_workspace_tools, include_ptc  # surface rules own these limits
    return build_tool_surface(
        settings,
        auth,
        workspace,
        project_code,
        profile,
        page_spec=page_spec,
        page_context=page_context,
        proposal_sink=proposal_sink,
    ).all_tools()


def _operation_tool(
    op: dict[str, Any],
    auth: YakAuth,
    project_code: int,
    guard: PageToolGuard | None = None,
) -> FunctionTool:
    readonly = is_read_only(op)

    async def async_runner(_op: dict[str, Any] = op, **kwargs: Any) -> str:
        # yak_client is synchronous (it is also used inside analysis
        # scripts); run it off the API event loop so one slow API call
        # cannot freeze every session.
        if guard is not None:
            kwargs = await guard.validate(_op["id"], kwargs)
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
            """Write and run a Python analysis script in the sandboxed executor (cocoon: host mounts read-only, process limits, per-run proxy token). The user is asked to confirm each run. Use for log root-cause analysis: download the FULL log inside the script via sdk.download_task_log and grep the Caused by chain; only print the conclusion. Also use for cross-instance aggregation or anything too large to fit in context. The SDK functions (list_sync_tasks, get_sync_task, list_sync_instances, get_sync_instance_detail, download_task_log, preview_sync_task, get_sync_overview) return parsed dicts; writes are disabled inside scripts. Never print raw log text — print conclusions only; stdout is truncated at 16 KB. Files you write in the current directory persist across turns.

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
