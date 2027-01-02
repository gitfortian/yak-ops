"""Data mining domain: read/write profile surface and cross-profile isolation."""

from __future__ import annotations

import unittest

from yak_agent.config import Settings
from yak_agent.tools.builder import build_tools
from yak_agent.tools.registry import load_operations
from yak_agent.tools.runtime import render_path
from yak_agent.yak_client import YakAuth

_MINING_READ = {
    "list_mining_algorithms",
    "get_mining_algorithm",
    "list_mining_tasks",
    "get_mining_task",
    "validate_mining_task",
    "list_mining_executions",
    "get_mining_execution",
    "get_mining_task_schedule",
}
_MINING_INVENTORY = {"list_mining_algorithms", "list_mining_tasks"}
_MINING_DOMAIN_READ = _MINING_READ - _MINING_INVENTORY
_MINING_WRITE = {
    "create_mining_task",
    "update_mining_task",
    "delete_mining_task",
    "run_mining_task",
    "save_mining_task_schedule",
    "cancel_mining_execution",
    "rerun_mining_execution",
}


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


class DataMiningSurfaceTests(unittest.TestCase):
    def test_mining_profile_exposes_read_tools_and_hitl_writes(self) -> None:
        tools = _tools("data-mining")

        self.assertTrue(set(tools) >= (_MINING_READ | _MINING_WRITE))
        for name in _MINING_READ:
            self.assertTrue(tools[name].is_read_only, name)
        for name in _MINING_WRITE:
            self.assertFalse(tools[name].is_read_only, name)
        self.assertNotIn("create_sync_task", tools)
        self.assertNotIn("control_workflow_instance", tools)
        self.assertNotIn("run_data_quality_monitor", tools)

    def test_inventory_projection_is_visible_to_planning_and_general(self) -> None:
        planning = set(_tools("planning"))
        general = set(_tools("general"))

        self.assertTrue(planning >= _MINING_INVENTORY)
        self.assertTrue(_MINING_DOMAIN_READ.isdisjoint(planning))
        self.assertTrue(general >= _MINING_READ)
        self.assertTrue(_MINING_WRITE.isdisjoint(general))

    def test_data_sync_and_schedule_do_not_see_mining_tools(self) -> None:
        self.assertTrue(_MINING_READ.isdisjoint(_tools("data-sync")))
        self.assertTrue(_MINING_READ.isdisjoint(_tools("schedule")))
        self.assertTrue(_MINING_WRITE.isdisjoint(_tools("data-sync")))
        self.assertTrue(_MINING_WRITE.isdisjoint(_tools("schedule")))

    def test_execution_detail_path_renders_execution_no(self) -> None:
        op = next(item for item in load_operations() if item["id"] == "get_mining_execution")

        self.assertEqual(
            render_path(op, 7, {"execution_no": "mn123"}),
            "/projects/7/data-mining/executions/mn123",
        )


if __name__ == "__main__":
    unittest.main()
