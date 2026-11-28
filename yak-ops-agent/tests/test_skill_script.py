"""Skill resource and bundled-script tools stay inside the package and the sandbox."""

from __future__ import annotations

import asyncio
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch

from agentscope.message import ToolResultState

from yak_agent.config import Settings
from yak_agent.ptc import runner as ptc_runner
from yak_agent.skill_packages import load_skill_packages
from yak_agent.tools.builder import build_tool_surface
from yak_agent.tools.skill_tools import build_skill_tools
from yak_agent.yak_client import YakAuth


def _settings(**overrides) -> Settings:
    values = {
        "llm_base_url": "http://llm.example",
        "llm_api_key": "test-key",
        "llm_model": "test-model",
        "yak_ops_base_url": "http://yak.example",
        "yak_ops_token": "test-token",
    }
    values.update(overrides)
    return Settings(**values)


def _tools() -> dict:
    surface = build_tool_surface(
        _settings(analysis_group_enabled=False),
        auth=YakAuth(base_url="http://yak.example", token="test-token"),
        project_code=1,
    )
    return {tool.name: tool for tool in surface.basic}


class SkillResourceToolTests(unittest.TestCase):
    def test_reads_a_reference_from_the_package(self) -> None:
        chunk = asyncio.run(
            _tools()["read_skill_resource"](
                skill="data-sync-troubleshooting", path="references/log-patterns.md"
            )
        )

        self.assertEqual(chunk.state, ToolResultState.SUCCESS)
        self.assertIn("唯一约束", chunk.content[0].text)

    def test_unknown_skill_returns_an_error_chunk(self) -> None:
        chunk = asyncio.run(
            _tools()["read_skill_resource"](
                skill="missing-skill", path="references/log-patterns.md"
            )
        )

        self.assertEqual(chunk.state, ToolResultState.ERROR)
        self.assertIn("SkillNotFoundError", chunk.content[0].text)

    def test_path_outside_the_package_is_rejected(self) -> None:
        chunk = asyncio.run(
            _tools()["read_skill_resource"](skill="data-sync-troubleshooting", path="../SKILL.md")
        )

        self.assertEqual(chunk.state, ToolResultState.ERROR)
        self.assertIn("SkillResourceError", chunk.content[0].text)


@unittest.skipUnless(ptc_runner.cocoon_available(), "cocoon sandbox is not available")
class SkillScriptToolTests(unittest.TestCase):
    def _tool(self):
        tools = _tools()
        if "run_skill_script" not in tools:
            self.skipTest("run_skill_script requires a sandboxed backend")
        return tools["run_skill_script"]

    def _result(self, exit_code: int = 0) -> dict:
        return {
            "stdout": '{"analyzed": 3}',
            "stderr": "" if exit_code == 0 else "boom",
            "exitCode": exit_code,
            "durationMs": 5,
            "backend": "cocoon",
        }

    def test_injects_args_and_executes_the_packaged_script(self) -> None:
        tool = self._tool()
        with patch.object(ptc_runner, "run_analysis", return_value=self._result()) as run:
            chunk = asyncio.run(
                tool(
                    skill="data-sync-troubleshooting",
                    script="analyze_failures.py",
                    args_json='{"status": "FAILURE", "limit": 2}',
                )
            )

        code = run.call_args[0][0]
        self.assertIn("ARGS = {'status': 'FAILURE', 'limit': 2}", code)
        self.assertIn("import yak_agent_sdk", code)
        self.assertEqual(chunk.state, ToolResultState.SUCCESS)
        self.assertEqual(chunk.metadata["backend"], "cocoon")
        self.assertEqual(chunk.metadata["script"], "analyze_failures.py")
        self.assertEqual(len(chunk.metadata["scriptSha256"]), 64)
        self.assertEqual(chunk.metadata["args"], {"status": "FAILURE", "limit": 2})

    def test_accepts_args_as_an_object(self) -> None:
        tool = self._tool()
        with patch.object(ptc_runner, "run_analysis", return_value=self._result()) as run:
            chunk = asyncio.run(
                tool(
                    skill="data-sync-troubleshooting",
                    script="analyze_failures.py",
                    args_json={"status": "FAILURE", "limit": 2},
                )
            )

        code = run.call_args[0][0]
        self.assertIn("ARGS = {'status': 'FAILURE', 'limit': 2}", code)
        self.assertEqual(chunk.metadata["args"], {"status": "FAILURE", "limit": 2})

    def test_nonzero_exit_returns_an_error_chunk(self) -> None:
        tool = self._tool()
        with patch.object(ptc_runner, "run_analysis", return_value=self._result(-1)):
            chunk = asyncio.run(
                tool(skill="data-sync-troubleshooting", script="analyze_failures.py")
            )

        self.assertEqual(chunk.state, ToolResultState.ERROR)
        self.assertEqual(chunk.metadata["exitCode"], -1)

    def test_script_traversal_is_rejected_before_execution(self) -> None:
        tool = self._tool()
        with patch.object(ptc_runner, "run_analysis") as run:
            chunk = asyncio.run(
                tool(skill="data-sync-troubleshooting", script="../analyze_failures.py")
            )

        run.assert_not_called()
        self.assertEqual(chunk.state, ToolResultState.ERROR)
        self.assertIn("SkillScriptError", chunk.content[0].text)

    def test_invalid_args_are_rejected_before_execution(self) -> None:
        tool = self._tool()
        with patch.object(ptc_runner, "run_analysis") as run:
            chunk = asyncio.run(
                tool(
                    skill="data-sync-troubleshooting",
                    script="analyze_failures.py",
                    args_json="[1, 2]",
                )
            )

        run.assert_not_called()
        self.assertEqual(chunk.state, ToolResultState.ERROR)
        self.assertIn("args_json must be a JSON object", chunk.content[0].text)


class SkillScriptAvailabilityTests(unittest.TestCase):
    def test_script_tool_requires_the_sandbox(self) -> None:
        with patch("yak_agent.tools.skill_tools._ptc.cocoon_available", return_value=False):
            tools = build_skill_tools(
                load_skill_packages(),
                settings=_settings(ptc_allow_unsafe=True),
                auth=YakAuth(base_url="http://yak.example", token="test-token"),
                workspace=None,
                project_code=1,
            )

        self.assertEqual([tool.name for tool in tools], ["read_skill_resource"])


class SkillResourceTruncationTests(unittest.TestCase):
    def test_large_resource_keeps_the_head(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            package_dir = Path(tmp) / "demo"
            (package_dir / "references").mkdir(parents=True)
            (package_dir / "SKILL.md").write_text(
                "---\nname: demo\ndescription: demo skill\n---\n\n# demo\n",
                encoding="utf-8",
            )
            (package_dir / "references" / "big.md").write_text(
                "BEGIN\n" + "x" * 20_000, encoding="utf-8"
            )
            tools = build_skill_tools(
                load_skill_packages(Path(tmp)),
                settings=_settings(),
                auth=YakAuth(base_url="http://yak.example", token="test-token"),
                workspace=None,
                project_code=1,
            )
            chunk = asyncio.run(tools[0](skill="demo", path="references/big.md"))

        text = chunk.content[0].text
        self.assertEqual(chunk.state, ToolResultState.SUCCESS)
        self.assertTrue(text.startswith("BEGIN"))
        self.assertIn("truncated", text)
        self.assertLessEqual(len(text), 16_100)


if __name__ == "__main__":
    unittest.main()
