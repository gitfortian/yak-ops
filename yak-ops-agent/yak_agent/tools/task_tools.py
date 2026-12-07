"""AgentScope task-planning tools for multi-stage work.

The four tools read and write ``AgentState.tasks_context``, so tasks are
persisted with the rest of the session state and survive compaction and
restart. They only track progress; permissions and HITL for real writes are
unchanged.
"""

from __future__ import annotations

from typing import Any

from agentscope.tool import TaskCreate, TaskGet, TaskList, TaskUpdate


def build_task_tools() -> list[Any]:
    """The framework task-planning tools, always available to the model."""
    return [TaskCreate(), TaskGet(), TaskList(), TaskUpdate()]
