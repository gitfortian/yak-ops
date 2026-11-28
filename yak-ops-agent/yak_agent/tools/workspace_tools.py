"""Tools for reading files from the per-session workspace."""

from __future__ import annotations

import asyncio
from typing import Any

from agentscope.tool import FunctionTool

from yak_agent.yak_client import truncate


def build_workspace_tools(workspace: Any) -> list[FunctionTool]:
    async def read_workspace_file(
        path: str, start_line: int = 1, end_line: int | None = None
    ) -> str:
        """Read a file from the session workspace, line-numbered. Use line ranges; do not use it to pull large analysis outputs or logs into the conversation — process those in an analysis script instead.

        Args:
            path: Path relative to the workspace root, e.g. `report.md`.
            start_line: First line to read, 1-based.
            end_line: Last line to read (inclusive); omit to read to the end.
        """
        content = await asyncio.to_thread(workspace.read_file, path, start_line, end_line)
        return truncate(content, 8000)

    async def list_workspace_files() -> str:
        """List the files stored in the session workspace with sizes."""
        return await asyncio.to_thread(workspace.list_files)

    return [
        FunctionTool(read_workspace_file, is_read_only=True, is_concurrency_safe=True),
        FunctionTool(list_workspace_files, is_read_only=True, is_concurrency_safe=True),
    ]
