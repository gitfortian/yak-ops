"""Data service domain: read-only profile surface and cross-profile isolation."""

from __future__ import annotations

import unittest

from yak_agent.config import Settings
from yak_agent.tools.builder import build_tools
from yak_agent.tools.registry import load_operations
from yak_agent.tools.runtime import render_path
from yak_agent.yak_client import YakAuth

_DATA_SERVICE_READ = {
    "get_data_service_overview",
    "list_data_services",
    "get_data_service",
    "get_data_service_metrics",
    "list_data_service_logs",
    "list_data_service_alert_events",
    "get_data_service_alert_unread_count",
    "list_data_service_alert_rules",
}
_DATA_SERVICE_INVENTORY = {"get_data_service_overview", "list_data_services"}
_DATA_SERVICE_DOMAIN = _DATA_SERVICE_READ - _DATA_SERVICE_INVENTORY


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


class DataServiceSurfaceTests(unittest.TestCase):
    def test_data_service_profile_exposes_read_tools(self) -> None:
        tools = _tools("data-service")

        self.assertTrue(set(tools) >= _DATA_SERVICE_READ)
        for name in _DATA_SERVICE_READ:
            self.assertTrue(tools[name].is_read_only, name)
        self.assertNotIn("create_sync_task", tools)
        self.assertNotIn("control_workflow_instance", tools)

    def test_inventory_projection_is_visible_to_planning_and_general(self) -> None:
        planning = set(_tools("planning"))
        general = set(_tools("general"))

        self.assertTrue(planning >= _DATA_SERVICE_INVENTORY)
        self.assertTrue(_DATA_SERVICE_DOMAIN.isdisjoint(planning))
        self.assertTrue(general >= _DATA_SERVICE_READ)

    def test_other_domain_profiles_do_not_see_data_service_tools(self) -> None:
        for profile in ("data-sync", "schedule", "data-quality"):
            tools = set(_tools(profile))
            with self.subTest(profile=profile):
                self.assertTrue(_DATA_SERVICE_READ.isdisjoint(tools))

    def test_data_service_paths_render_api_id(self) -> None:
        operations = {op["id"]: op for op in load_operations()}

        self.assertEqual(
            render_path(operations["get_data_service"], 7, {"api_id": 12}),
            "/projects/7/data-service/12",
        )
        self.assertEqual(
            render_path(operations["get_data_service_metrics"], 7, {"api_id": "12"}),
            "/projects/7/data-service/12/metrics",
        )
        self.assertEqual(
            render_path(operations["list_data_service_alert_rules"], 7, {"api_id": 12}),
            "/projects/7/data-service/12/alert-rules",
        )

    def test_every_data_service_path_param_matches_its_placeholder(self) -> None:
        for op in load_operations():
            if op.get("domain") != "data-service":
                continue
            with self.subTest(op=op["id"]):
                values = {
                    param["name"]: (1 if param.get("type") == "integer" else "x")
                    for param in (op.get("params") or [])
                    if param.get("location") == "path"
                }
                path = render_path(op, 7, values)
                self.assertNotIn("{", path)
                self.assertNotIn("}", path)
                self.assertTrue(path.startswith("/projects/7/data-service"))


if __name__ == "__main__":
    unittest.main()
