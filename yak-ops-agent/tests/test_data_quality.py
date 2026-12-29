"""Data quality domain: read-only profile surface and cross-profile isolation."""

from __future__ import annotations

import unittest

from yak_agent.config import Settings
from yak_agent.tools.builder import build_tools
from yak_agent.tools.registry import load_operations
from yak_agent.tools.runtime import render_path
from yak_agent.yak_client import YakAuth

_QUALITY_READ = {
    "get_data_quality_overview",
    "list_data_quality_tables",
    "list_data_quality_rules",
    "get_data_quality_rule",
    "list_data_quality_monitors",
    "get_data_quality_monitor",
    "list_data_quality_executions",
    "get_data_quality_execution",
    "list_data_quality_rule_executions",
    "list_data_quality_issue_handling",
}
_QUALITY_INVENTORY = {"get_data_quality_overview", "list_data_quality_tables"}
_QUALITY_DOMAIN = _QUALITY_READ - _QUALITY_INVENTORY
_QUALITY_WRITE = {"run_data_quality_monitor", "handle_data_quality_issue"}


def _tools(profile: str) -> dict[str, object]:
    settings = Settings(
        llm_base_url="http://llm.example",
        llm_api_key="test-key",
        llm_model="test-model",
        yak_ops_base_url="http://yak.example",
        yak_ops_token="test-token",
        profile=profile,
    )
    return {
        tool.name: tool
        for tool in build_tools(
            settings,
            auth=YakAuth(base_url="http://yak.example", token="test-token"),
            project_code=1,
        )
    }


class DataQualitySurfaceTests(unittest.TestCase):
    def test_quality_profile_exposes_read_tools_and_hitl_writes(self) -> None:
        tools = _tools("data-quality")

        self.assertTrue(set(tools) >= (_QUALITY_READ | _QUALITY_WRITE))
        for name in _QUALITY_READ:
            self.assertTrue(tools[name].is_read_only, name)
        for name in _QUALITY_WRITE:
            self.assertFalse(tools[name].is_read_only, name)
        self.assertNotIn("create_sync_task", tools)
        self.assertNotIn("control_workflow_instance", tools)

    def test_inventory_projection_is_visible_to_planning_and_general(self) -> None:
        planning = set(_tools("planning"))
        general = set(_tools("general"))

        self.assertTrue(planning >= _QUALITY_INVENTORY)
        self.assertTrue(_QUALITY_DOMAIN.isdisjoint(planning))
        self.assertTrue(general >= _QUALITY_READ)
        self.assertTrue(_QUALITY_WRITE.isdisjoint(general))

    def test_data_sync_and_schedule_do_not_see_quality_tools(self) -> None:
        self.assertTrue(_QUALITY_READ.isdisjoint(_tools("data-sync")))
        self.assertTrue(_QUALITY_READ.isdisjoint(_tools("schedule")))
        self.assertTrue(_QUALITY_WRITE.isdisjoint(_tools("data-sync")))
        self.assertTrue(_QUALITY_WRITE.isdisjoint(_tools("schedule")))

    def test_rule_detail_path_renders_rule_id(self) -> None:
        op = next(item for item in load_operations() if item["id"] == "get_data_quality_rule")

        self.assertEqual(
            render_path(op, 7, {"rule_id": 12}),
            "/projects/7/data-quality/rules/12",
        )


if __name__ == "__main__":
    unittest.main()
