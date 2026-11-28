"""Read-only modeling inventory tools used by intelligent modeling."""

from __future__ import annotations

import asyncio
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch

from yak_agent.config import Settings
from yak_agent.tools import runtime
from yak_agent.tools.builder import build_tool_surface
from yak_agent.workspace import SessionWorkspace
from yak_agent.yak_client import YakAuth

_MODELING_TOOLS = {
    "list_business_processes",
    "list_dw_layers",
    "list_dimensions",
    "get_dimension_fields",
    "list_atom_indicators",
    "list_derived_indicators",
    "list_composite_indicators",
}


def _settings() -> Settings:
    return Settings(
        llm_base_url="http://llm.example",
        llm_api_key="test-key",
        llm_model="test-model",
        yak_ops_base_url="http://yak.example",
        yak_ops_token="test-token",
        llm_context_size=64000,
        profile="planning",
    )


class ModelingToolTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls) -> None:
        cls._tmp = tempfile.TemporaryDirectory()
        surface = build_tool_surface(
            _settings(),
            auth=YakAuth(base_url="http://yak.example", token="test-token"),
            workspace=SessionWorkspace(Path(cls._tmp.name) / "workspace"),
            project_code=1,
            profile="planning",
        )
        cls.tools = {tool.name: tool for tool in surface.basic}

    @classmethod
    def tearDownClass(cls) -> None:
        cls._tmp.cleanup()

    def test_tools_are_registered_read_only(self) -> None:
        for name in _MODELING_TOOLS:
            with self.subTest(name=name):
                self.assertTrue(self.tools[name].is_read_only)

    def test_dimension_page_posts_body_filters(self) -> None:
        with patch.object(runtime, "yak_write", return_value={"totalList": []}) as write:
            asyncio.run(self.tools["list_dimensions"](keyword="order", page_size=2))

        _auth, method, path, body, query = write.call_args.args
        self.assertEqual(method, "POST")
        self.assertEqual(path, "/projects/1/modeling/dimensions/page")
        self.assertEqual(body, {"keyword": "order", "pageNo": 1, "pageSize": 2})
        self.assertIsNone(query)

    def test_dimension_fields_uses_string_path_id(self) -> None:
        with patch.object(runtime, "yak_get", return_value=[]) as get:
            asyncio.run(self.tools["get_dimension_fields"](dimension_id="abc-123"))

        _auth, path, query = get.call_args.args
        self.assertEqual(path, "/projects/1/modeling/dimensions/abc-123/fields")
        self.assertIsNone(query)

    def test_indicator_and_process_lists_use_expected_paths(self) -> None:
        cases = {
            "list_business_processes": "/projects/1/modeling/business-process/all",
            "list_dw_layers": "/projects/1/modeling/dw-layer/all",
            "list_atom_indicators": "/projects/1/modeling/atom-indicators/list",
            "list_derived_indicators": "/projects/1/modeling/derived-indicators/list",
            "list_composite_indicators": "/projects/1/modeling/composite-indicators/list",
        }
        for name, expected in cases.items():
            with self.subTest(name=name), patch.object(runtime, "yak_get", return_value=[]) as get:
                asyncio.run(self.tools[name]())
            self.assertEqual(get.call_args.args[1], expected)


if __name__ == "__main__":
    unittest.main()
