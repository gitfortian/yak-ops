"""Tool-group profile: the analysis group is gated until reset_tools activates it."""

from __future__ import annotations

import asyncio
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch

from agentscope.state import AgentState
from agentscope.tool import Toolkit

from yak_agent.agent.builder import build_agent
from yak_agent.config import Settings
from yak_agent.tools.builder import build_tool_surface, build_tools
from yak_agent.workspace import SessionWorkspace
from yak_agent.yak_client import YakAuth

_ANALYSIS_TOOLS = {
    "download_task_log",
    "run_skill_script",
    "read_skill_resource",
}


def _settings(**overrides) -> Settings:
    values = {
        "llm_base_url": "http://llm.example",
        "llm_api_key": "test-key",
        "llm_model": "test-model",
        "yak_ops_base_url": "http://yak.example",
        "yak_ops_token": "test-token",
        "llm_context_size": 64000,
    }
    values.update(overrides)
    return Settings(**values)


def _names(schemas: list[dict]) -> set[str]:
    return {schema["function"]["name"] for schema in schemas}


class AnalysisGroupTests(unittest.TestCase):
    def setUp(self) -> None:
        self._tmp = tempfile.TemporaryDirectory()
        self.workspace = SessionWorkspace(Path(self._tmp.name) / "workspace")
        self.surface = self._build_surface()

    def tearDown(self) -> None:
        self._tmp.cleanup()

    def _build_surface(self, **overrides):
        return build_tool_surface(
            _settings(**overrides),
            auth=YakAuth(base_url="http://yak.example", token="test-token"),
            workspace=self.workspace,
            project_code=1,
        )

    def _toolkit(self, surface=None) -> Toolkit:
        surface = surface or self.surface
        return Toolkit(
            tools=surface.basic,
            tool_groups=surface.groups,
            skills_or_loaders=surface.skills,
        )

    def test_basic_group_hides_analysis_tools(self) -> None:
        names = _names(asyncio.run(self._toolkit().get_tool_schemas()))

        self.assertTrue(_ANALYSIS_TOOLS.isdisjoint(names))
        self.assertNotIn("run_analysis_script", names)
        self.assertIn("reset_tools", names)
        self.assertIn("query_task_log", names)

    def test_activation_adds_only_the_analysis_group(self) -> None:
        toolkit = self._toolkit()
        default = _names(asyncio.run(toolkit.get_tool_schemas()))
        activated = _names(asyncio.run(toolkit.get_tool_schemas(["analysis"])))

        self.assertEqual(activated - default, _ANALYSIS_TOOLS & activated)
        self.assertIn("download_task_log", activated)
        self.assertIn("run_skill_script", activated)
        self.assertNotIn("run_analysis_script", activated)
        self.assertIn("reset_tools", activated)

    def test_reset_tools_schema_exposes_the_group(self) -> None:
        schemas = asyncio.run(self._toolkit().get_tool_schemas())
        reset = next(schema for schema in schemas if schema["function"]["name"] == "reset_tools")

        properties = reset["function"]["parameters"]["properties"]
        self.assertIn("analysis", properties)
        self.assertEqual(properties["analysis"]["type"], "boolean")

    def test_scenario_skill_catalog_is_always_visible(self) -> None:
        toolkit = self._toolkit()
        default = asyncio.run(toolkit.get_skill_instructions([])) or ""
        activated = asyncio.run(toolkit.get_skill_instructions(["analysis"])) or ""

        self.assertIn("<name>data-sync-troubleshooting</name>", default)
        self.assertIn("<name>data-sync-overview</name>", default)
        self.assertEqual(default, activated)

    def test_group_metadata_is_model_facing(self) -> None:
        group = self.surface.groups[0]

        self.assertEqual(group.name, "analysis")
        self.assertIn("全量日志", group.description)
        self.assertIn("run_skill_script", group.instructions)

    def test_no_tool_name_collisions_across_groups(self) -> None:
        names = [tool.name for tool in self.surface.all_tools()]

        self.assertEqual(len(names), len(set(names)))

    def test_disabled_profile_restores_the_flat_surface(self) -> None:
        settings = _settings(analysis_group_enabled=False, ptc_enabled=True)
        auth = YakAuth(base_url="http://yak.example", token="test-token")
        surface = build_tool_surface(settings, auth=auth, workspace=self.workspace, project_code=1)
        flat = build_tools(settings, auth=auth, workspace=self.workspace, project_code=1)

        self.assertEqual(surface.groups, [])
        self.assertTrue({tool.name for tool in surface.basic} >= _ANALYSIS_TOOLS)
        self.assertIn("run_analysis_script", {tool.name for tool in surface.basic})
        self.assertIn("data-sync-troubleshooting", {skill.name for skill in surface.skills})
        self.assertEqual(
            {tool.name for tool in surface.basic},
            {tool.name for tool in flat},
        )
        self.assertNotIn("reset_tools", {tool.name for tool in flat})

    def test_missing_sandbox_keeps_the_group_without_script_tool(self) -> None:
        with patch("yak_agent.ptc.runner.cocoon_available", return_value=False):
            surface = build_tool_surface(_settings(), project_code=1)

        names = {tool.name for tool in surface.groups[0].tools}
        self.assertIn("download_task_log", names)
        self.assertIn("read_skill_resource", names)
        self.assertNotIn("run_skill_script", names)


class AgentToolkitTests(unittest.TestCase):
    def test_agent_defaults_to_the_basic_group(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            agent = build_agent(
                _settings(),
                workspace=SessionWorkspace(Path(tmp) / "workspace"),
                auth=YakAuth(base_url="http://yak.example", token="test-token"),
                project_code=1,
            )
            tools = _names(asyncio.run(agent._prepare_model_input())["tools"])
            prompt = asyncio.run(agent._get_system_prompt())

        self.assertIn("reset_tools", tools)
        self.assertTrue(_ANALYSIS_TOOLS.isdisjoint(tools))
        self.assertIn("<name>data-sync-troubleshooting</name>", prompt)
        self.assertIn("<name>data-sync-create-task</name>", prompt)
        self.assertIn("reset_tools(analysis=True)", prompt)

    def test_activating_the_group_updates_the_next_model_input(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            agent = build_agent(
                _settings(),
                workspace=SessionWorkspace(Path(tmp) / "workspace"),
                auth=YakAuth(base_url="http://yak.example", token="test-token"),
                project_code=1,
            )
            agent.state.tool_context.activated_groups.extend(["analysis"])
            tools = _names(asyncio.run(agent._prepare_model_input())["tools"])
            prompt = asyncio.run(agent._get_system_prompt())

        self.assertIn("run_skill_script", tools)
        self.assertIn("download_task_log", tools)
        self.assertIn("<name>data-sync-troubleshooting</name>", prompt)

    def test_activated_group_survives_state_round_trip(self) -> None:
        state = AgentState()
        state.tool_context.activated_groups.extend(["analysis"])
        restored = AgentState.model_validate_json(state.model_dump_json())
        with tempfile.TemporaryDirectory() as tmp:
            agent = build_agent(
                _settings(),
                state=restored,
                workspace=SessionWorkspace(Path(tmp) / "workspace"),
                auth=YakAuth(base_url="http://yak.example", token="test-token"),
                project_code=1,
            )
            tools = _names(asyncio.run(agent._prepare_model_input())["tools"])

        self.assertIn("run_skill_script", tools)


if __name__ == "__main__":
    unittest.main()
