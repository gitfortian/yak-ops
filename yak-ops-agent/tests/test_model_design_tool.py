"""save_model_design host tool: planning-only visibility, validation and artifacts."""

from __future__ import annotations

import asyncio
import json
import tempfile
import unittest
from pathlib import Path

from agentscope.message import ToolResultState

from tests.model_design_fixture import sample_design
from yak_agent.config import Settings
from yak_agent.tools.builder import build_tool_surface
from yak_agent.workspace import SessionWorkspace
from yak_agent.yak_client import YakAuth


def _settings(profile: str = "planning") -> Settings:
    return Settings(
        llm_base_url="http://llm.example",
        llm_api_key="test-key",
        llm_model="test-model",
        yak_ops_base_url="http://yak.example",
        yak_ops_token="test-token",
        llm_context_size=64000,
        profile=profile,
    )


def _surface(workspace: SessionWorkspace, profile: str):
    return build_tool_surface(
        _settings(profile),
        auth=YakAuth(base_url="http://yak.example", token="test-token"),
        workspace=workspace,
        project_code=1,
        profile=profile,
    )


class SaveModelDesignToolTests(unittest.TestCase):
    def test_planning_exposes_and_saves_the_design(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            workspace = SessionWorkspace(Path(tmp) / "workspace")
            tools = {tool.name: tool for tool in _surface(workspace, "planning").basic}
            chunk = asyncio.run(tools["save_model_design"](design_json=sample_design()))

            self.assertEqual(chunk.state, ToolResultState.SUCCESS)
            self.assertTrue((workspace.root / "models" / "test-design.json").exists())
            markdown = (workspace.root / "models" / "test-design.md").read_text(encoding="utf-8")
            self.assertIn("未创建任何任务", markdown)
            stored = json.loads(
                (workspace.root / "models" / "test-design.json").read_text(encoding="utf-8")
            )
            self.assertTrue(stored["validation"]["ok"])

    def test_existing_design_id_is_kept_as_a_new_version(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            workspace = SessionWorkspace(Path(tmp) / "workspace")
            tools = {tool.name: tool for tool in _surface(workspace, "planning").basic}
            asyncio.run(tools["save_model_design"](design_json=sample_design()))
            asyncio.run(tools["save_model_design"](design_json=sample_design()))

            files = sorted((workspace.root / "models").glob("*.json"))

        self.assertEqual(len(files), 2)

    def test_invalid_design_returns_an_error_and_writes_nothing(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            workspace = SessionWorkspace(Path(tmp) / "workspace")
            tools = {tool.name: tool for tool in _surface(workspace, "planning").basic}
            data = sample_design()
            data["dimensions"][0]["status"] = "reuse"
            data["dimensions"][0]["existing_ref"] = "not-in-inventory"
            chunk = asyncio.run(tools["save_model_design"](design_json=data))

            self.assertEqual(chunk.state, ToolResultState.ERROR)
            self.assertFalse((workspace.root / "models").exists())

    def test_domain_profile_does_not_expose_the_tool(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            workspace = SessionWorkspace(Path(tmp) / "workspace")
            tools = {tool.name for tool in _surface(workspace, "data-sync").basic}

        self.assertNotIn("save_model_design", tools)
        self.assertNotIn("propose_model_draft", tools)


if __name__ == "__main__":
    unittest.main()
