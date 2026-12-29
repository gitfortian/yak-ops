"""Assemble the data-sync copilot from AgentScope components."""

from __future__ import annotations

import logging
from typing import Any

from agentscope.agent import Agent, ContextConfig, InjectionConfig, ReActConfig
from agentscope.credential import OpenAICredential
from agentscope.middleware import TracingMiddleware
from agentscope.model import OpenAIChatModel
from agentscope.skill import Skill
from agentscope.tool import Toolkit

from yak_agent.agent.budget import (
    COMPRESSION_TOOL_TOKENS,
    CONTEXT_TRIGGER_RATIO,
    CacheAwareReplyBudgetControlMiddleware,
    check_context_budget,
    enforce_context_budget,
    estimate_value_tokens,
)
from yak_agent.agent.context import render_context
from yak_agent.agent.prompt import compose_system_prompt, select_domain_fragments
from yak_agent.config import PLATFORM_TIMEZONE, Settings
from yak_agent.domain_profiles import load_domain_profiles
from yak_agent.memory.middleware import MEMORY_PROMPT_TOKENS, build_memory_search_tool
from yak_agent.page_context import (
    PageContext,
    get_page_registry,
    load_page_prompt,
    render_page_context,
)
from yak_agent.tools.audit_middleware import ToolAuditMiddleware
from yak_agent.tools.builder import build_tool_surface
from yak_agent.tools.registry import load_operations
from yak_agent.tools.validation import check_tool_inventory, validate_tool_names
from yak_agent.workspace import SessionWorkspace

_COMPRESSION_ENABLED = True
_LOGGER = logging.getLogger(__name__)
# Tags, boilerplate and indentation AgentScope wraps around the catalog.
_SKILL_BLOCK_TOKENS = 60


def _skill_prompt_tokens(skills: list[Skill]) -> int:
    """Estimate the skill catalog (name/description/dir) appended per reply."""
    total = _SKILL_BLOCK_TOKENS * len(skills) if skills else 0
    for skill in skills:
        total += estimate_value_tokens(skill.name)
        total += estimate_value_tokens(skill.description)
        total += estimate_value_tokens(skill.dir)
    return total


def _active_domains(tools: list[Any]) -> list[str]:
    """Tool domains actually registered for this session, in registry order."""
    names = {tool.name for tool in tools}
    domains: list[str] = []
    for op in load_operations():
        domain = op.get("domain")
        if op.get("id") in names and domain and domain not in domains:
            domains.append(domain)
    return domains


def build_agent(
    settings: Settings,
    state: Any | None = None,
    workspace: SessionWorkspace | None = None,
    auth: Any | None = None,
    project_code: int | None = None,
    memory: Any | None = None,
    audit_caller: str = "",
    profile: str | None = None,
    context: dict[str, Any] | None = None,
    page_context: PageContext | None = None,
    proposal_sink: Any | None = None,
) -> Agent:
    """Assemble the agent for the active tool profile or page session."""
    model = OpenAIChatModel(
        credential=OpenAICredential(api_key=settings.llm_api_key, base_url=settings.llm_base_url),
        model=settings.llm_model,
        context_size=settings.llm_context_size,
    )
    page_spec = get_page_registry().validate_context(page_context) if page_context else None
    # Page sessions are strictly page/object scoped: no workspace memory tool
    # and no workspace-level memory injection.
    if page_context is not None:
        memory = None
    surface = build_tool_surface(
        settings,
        auth=auth,
        workspace=workspace,
        project_code=project_code,
        profile=profile,
        page_spec=page_spec,
        page_context=page_context,
        proposal_sink=proposal_sink,
    )
    basic_tools = list(surface.basic)
    if memory is not None:
        basic_tools.append(build_memory_search_tool(memory))
    validate_tool_names(surface.all_tools())
    internal_count = (
        (1 if _COMPRESSION_ENABLED else 0)
        + (1 if surface.skills else 0)
        + (1 if surface.groups else 0)
    )
    check_tool_inventory(basic_tools, internal_count=internal_count, settings=settings)
    memory_profile = memory.profile() if memory is not None else None
    if page_spec is not None:
        prompt_domains: list[str] = []
        page_prompt = load_page_prompt(page_spec.prompt)
        context_block = render_page_context(page_context)
    else:
        declarations = load_domain_profiles()
        prompt_domains = select_domain_fragments(
            _active_domains(surface.all_tools()),
            profile=surface.profile,
            owned=[declared.name for declared in declarations],
            prompts={declared.name: declared.prompt for declared in declarations},
        )
        page_prompt = None
        context_block = render_context(context, project_code=project_code)

    system_prompt = compose_system_prompt(
        prompt_domains,
        prompt_dir=settings.prompt_dir,
        include_ptc=any(tool.name == "run_analysis_script" for tool in surface.all_tools()),
        include_workspace=workspace is not None and page_context is None,
        include_tasks=any(tool.name == "TaskCreate" for tool in surface.all_tools()),
        page_prompt=page_prompt,
        profile=memory_profile,
        context_block=context_block,
    )

    report = check_context_budget(
        context_size=settings.llm_context_size,
        trigger_ratio=CONTEXT_TRIGGER_RATIO,
        system_prompt=system_prompt,
        tools=basic_tools,
        memory_budget_tokens=settings.llm_memory_budget_tokens if memory is not None else 0,
        reserved_tool_tokens=COMPRESSION_TOOL_TOKENS if _COMPRESSION_ENABLED else 0,
        reserved_prompt_tokens=estimate_value_tokens(getattr(state, "summary", None))
        + _skill_prompt_tokens(surface.skills)
        + (MEMORY_PROMPT_TOKENS if memory is not None else 0),
    )
    enforce_context_budget(report)
    _LOGGER.info(
        "context budget: threshold=%d used=%d available=%d memory=%d profile_chars=%d",
        report.threshold,
        report.used,
        report.available,
        settings.llm_memory_budget_tokens if memory is not None else 0,
        len(memory_profile or ""),
    )

    middlewares: list[Any] = [
        # Cost/latency guardrail: bill only non-cached input (output weighs
        # 2x). Charging cached context at full price made long sessions stop
        # after the first tool call. Once the budget is exhausted the agent
        # wraps up without further tool calls.
        CacheAwareReplyBudgetControlMiddleware(
            token_budget=(
                settings.planning_reply_token_budget
                if surface.profile == "planning" and page_spec is None
                else settings.reply_token_budget
            ),
            input_token_weight=1.0,
            output_token_weight=2.0,
        ),
        # OpenTelemetry tracing; short-circuits (zero overhead) when no
        # TracerProvider is configured, full span tree when one is.
        TracingMiddleware(),
    ]
    if settings.tool_audit_enabled:
        # Outermost acting middleware: audits every toolkit execution.
        middlewares.insert(
            0,
            ToolAuditMiddleware(caller=audit_caller, workspace_id=project_code),
        )
    if memory is not None:
        # Outermost middleware: supplies the memory tool instructions in the
        # system prompt. Retrieval/write-back timing is owned by run_turn.
        middlewares.insert(0, memory)

    return Agent(
        name="yak_agent",
        system_prompt=system_prompt,
        model=model,
        toolkit=Toolkit(
            tools=basic_tools,
            tool_groups=surface.groups,
            skills_or_loaders=surface.skills,
        ),
        state=state,
        offloader=workspace if workspace is not None else None,
        react_config=ReActConfig(
            # Page sessions stay short and read-only; modeling needs inventory +
            # design validation in one turn; other profiles keep the shorter loop.
            max_iters=(
                10 if page_context is not None else 30 if surface.profile == "planning" else 12
            ),
            interruption_message="已中断本次回复，请告诉我接下来要做什么。",
        ),
        injection_config=InjectionConfig(timezone=PLATFORM_TIMEZONE),
        context_config=ContextConfig(
            trigger_ratio=CONTEXT_TRIGGER_RATIO,
            reserve_ratio=0.2,
            context_buffer_ratio=0.2,
            tool_result_limit=4000,
            compression_tool_enabled=_COMPRESSION_ENABLED,
        ),
        middlewares=middlewares,
    )
