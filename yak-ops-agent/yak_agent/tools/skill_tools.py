"""Tools that expose a skill package's resources and bundled scripts.

`read_skill_resource` is the progressive-disclosure half: the model has the
skill catalog and body, and only pulls `references/` or `scripts/` when the
task needs the detail. `run_skill_script` is the execution half: the script is
read from the package and run in the sandboxed PTC executor, so its source and
the data it handles never enter the conversation — only stdout returns.
"""

from __future__ import annotations

import hashlib
import json
from typing import Any

from agentscope.message import TextBlock, ToolResultState
from agentscope.tool import FunctionTool, ToolChunk

from yak_agent.ptc import runner as _ptc
from yak_agent.skill_packages import SkillPackage

_RESOURCE_RESULT_CHARS = 16_000


def _error(text: str) -> ToolChunk:
    return ToolChunk(content=[TextBlock(text=text)], state=ToolResultState.ERROR)


def _truncate_head(text: str, limit: int) -> str:
    """Keep the beginning of a document; references and scripts are read top-down."""
    if len(text) <= limit:
        return text
    return text[:limit] + "\n...(truncated; read a narrower reference or split the file)"


def _result_chunk(result: dict[str, Any]) -> ToolChunk:
    return ToolChunk(
        content=[TextBlock(text=_ptc.format_result(result))],
        state=(ToolResultState.SUCCESS if result.get("exitCode") == 0 else ToolResultState.ERROR),
        metadata={
            key: result[key] for key in ("backend", "exitCode", "durationMs") if key in result
        },
    )


def build_skill_tools(
    packages: list[SkillPackage],
    *,
    settings: Any,
    auth: Any,
    workspace: Any,
    project_code: int,
) -> list[FunctionTool]:
    """Build the resource/script tools for the packages of one tool group."""
    by_name = {package.name: package for package in packages}

    def read_skill_resource(skill: str, path: str) -> ToolChunk:
        """Read a text resource shipped with a skill package (references/, scripts/, assets/). Use when the skill body points at a reference or script and you need its content; do not read whole skill packages up front.

        Args:
            skill: Exact skill name from the skill catalog.
            path: Resource path relative to the skill package, e.g. `references/log-patterns.md`.
        """
        package = by_name.get(skill)
        if package is None:
            return _error(f"SkillNotFoundError: skill '{skill}' is not available in this group.")
        try:
            content = package.read_resource(path)
        except (OSError, ValueError) as ex:
            return _error(f"SkillResourceError: {ex}")
        return ToolChunk(
            content=[TextBlock(text=_truncate_head(content, _RESOURCE_RESULT_CHARS))],
            state=ToolResultState.SUCCESS,
        )

    def run_skill_script(
        skill: str,
        script: str,
        args_json: str | dict | None = "",
        timeout_seconds: int = 60,
    ) -> ToolChunk:
        """Execute a script bundled with a skill package in the sandboxed executor (cocoon). The script source and the data it processes never enter the conversation; only stdout returns, truncated at 16 KB. Prefer this recipe over writing ad-hoc analysis code when the skill ships a matching script.

        Args:
            skill: Exact skill name from the skill catalog.
            script: Script file name under `scripts/`, e.g. `analyze_failures.py`.
            args_json: Optional JSON object passed to the script as the `ARGS` variable; accepts an object or its JSON string.
            timeout_seconds: Wall-clock limit, 5-300.
        """
        package = by_name.get(skill)
        if package is None:
            return _error(f"SkillNotFoundError: skill '{skill}' is not available in this group.")
        try:
            source = package.script_source(script)
            if isinstance(args_json, dict):
                args = args_json
            elif not args_json:
                args = {}
            elif isinstance(args_json, str):
                args = json.loads(args_json)
            else:
                args = args_json
            if not isinstance(args, dict):
                raise ValueError("args_json must be a JSON object")
        except (OSError, ValueError, TypeError, json.JSONDecodeError) as ex:
            return _error(f"SkillScriptError: {ex}")
        result = _ptc.run_analysis(
            f"ARGS = {args!r}\n{source}",
            timeout_seconds,
            workdir=workspace.root if workspace is not None else None,
            workspace=workspace,
            allow_unsafe=settings.ptc_allow_unsafe,
            auth=auth,
            project_code=project_code,
        )
        chunk = _result_chunk(result)
        chunk.metadata.update(
            {
                "script": script,
                "scriptSha256": hashlib.sha256(source.encode("utf-8")).hexdigest(),
                "args": args,
            }
        )
        return chunk

    tools = [
        FunctionTool(read_skill_resource, is_read_only=True, is_concurrency_safe=True),
    ]
    # Skill scripts import the read-only SDK and call the proxied API, so they
    # need the cocoon tier; the unsafe subprocess tier is compute-only and
    # cannot produce a useful result for a data analysis script.
    if _ptc.cocoon_available():
        tools.append(FunctionTool(run_skill_script, is_read_only=True, is_concurrency_safe=False))
    return tools
