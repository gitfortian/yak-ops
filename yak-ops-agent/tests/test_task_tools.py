"""Task-planning tools: available to every profile and persisted with the state."""

from __future__ import annotations

import asyncio
import tempfile
import unittest
from pathlib import Path

from agentscope.permission import PermissionEngine
from agentscope.state import AgentState
from agentscope.tool import TaskCreate, TaskGet, TaskList, TaskUpdate

from yak_agent.agent.builder import build_agent
from yak_agent.config import Settings
from yak_agent.tools.builder import build_tool_surface
from yak_agent.workspace import SessionWorkspace
from yak_agent.yak_client import YakAuth

_TASK_TOOLS = {"TaskCreate", "TaskGet", "TaskList", "TaskUpdate"}
_PROFILES = ("data-sync", "schedule", "data-quality", "data-service", "data-mining", "planning", "general")


def _settings(profile: str) -> Settings:
    return Settings(
        llm_base_url="http://llm.example",
        llm_api_key="test-key",
        llm_model="test-model",
        yak_ops_base_url="http://yak.example",
        yak_ops_token="test-token",
        llm_context_size=64000,
        profile=profile,
    )


def _surface(profile: str):
    return build_tool_surface(
        _settings(profile),
        auth=YakAuth(base_url="http://yak.example", token="test-token"),
        project_code=1,
    )


class TaskToolSurfaceTests(unittest.TestCase):
    def test_every_profile_exposes_task_tools_in_the_basic_group(self) -> None:
        for profile in _PROFILES:
            with self.subTest(profile=profile):
                surface = _surface(profile)
                basic = {tool.name for tool in surface.basic}
                grouped = {tool.name for group in surface.groups for tool in group.tools}

                self.assertTrue(basic >= _TASK_TOOLS)
                self.assertTrue(_TASK_TOOLS.isdisjoint(grouped))

    def test_agent_model_input_includes_task_tools(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            agent = build_agent(
                _settings("data-sync"),
                workspace=SessionWorkspace(Path(tmp) / "workspace"),
                auth=YakAuth(base_url="http://yak.example", token="test-token"),
                project_code=1,
            )
            schemas = asyncio.run(agent._prepare_model_input())["tools"]
            prompt = asyncio.run(agent._get_system_prompt())

        names = {schema["function"]["name"] for schema in schemas}
        self.assertTrue(names >= _TASK_TOOLS)
        self.assertIn("多阶段复杂任务使用任务工具", prompt)

    def test_task_tools_do_not_require_confirmation(self) -> None:
        state = AgentState()
        engine = PermissionEngine(state.permission_context)

        for tool in (TaskCreate(), TaskGet(), TaskList(), TaskUpdate()):
            with self.subTest(tool=tool.name):
                decision = asyncio.run(engine.check_permission(tool, {}))
                self.assertEqual(decision.behavior.value, "allow")


class TaskToolStateTests(unittest.TestCase):
    def setUp(self) -> None:
        self.state = AgentState()

    def _run(self, coroutine):
        return asyncio.run(coroutine)

    def test_create_assigns_sequential_ids(self) -> None:
        create = TaskCreate()

        self._run(create.call(self.state, subject="盘点资产", description="列出已有数据源"))
        self._run(create.call(self.state, subject="设计方案", description="输出模型设计"))

        self.assertEqual([task.id for task in self.state.tasks_context.tasks], ["1", "2"])

    def test_update_marks_progress_and_owner(self) -> None:
        create = TaskCreate()
        update = TaskUpdate()
        self._run(create.call(self.state, subject="盘点资产", description="列出已有数据源"))

        self._run(update.call(self.state, task_id="1", status="in_progress", owner="agent"))

        task = self.state.tasks_context.tasks[0]
        self.assertEqual(task.state, "in_progress")
        self.assertEqual(task.owner, "agent")

    def test_completing_a_task_unlocks_its_dependents(self) -> None:
        create = TaskCreate()
        update = TaskUpdate()
        self._run(create.call(self.state, subject="盘点资产", description="列出已有数据源"))
        self._run(create.call(self.state, subject="设计方案", description="输出模型设计"))
        self._run(update.call(self.state, task_id="2", add_blocked_by=["1"]))
        self.assertEqual(self.state.tasks_context.tasks[1].blocked_by, ["1"])

        self._run(update.call(self.state, task_id="1", status="completed"))

        self.assertEqual(self.state.tasks_context.tasks[1].blocked_by, [])

    def test_list_and_get_report_task_details(self) -> None:
        create = TaskCreate()
        self._run(create.call(self.state, subject="盘点资产", description="列出已有数据源"))

        listed = self._run(TaskList().call(self.state)).content[0].text
        fetched = self._run(TaskGet().call("1", self.state)).content[0].text

        self.assertIn("盘点资产", listed)
        self.assertIn("列出已有数据源", fetched)

    def test_tasks_survive_state_serialization(self) -> None:
        create = TaskCreate()
        self._run(create.call(self.state, subject="盘点资产", description="列出已有数据源"))

        restored = AgentState.model_validate_json(self.state.model_dump_json())

        self.assertEqual(len(restored.tasks_context.tasks), 1)
        self.assertEqual(restored.tasks_context.tasks[0].subject, "盘点资产")
