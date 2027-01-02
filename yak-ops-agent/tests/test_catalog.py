"""Capability catalog: tool display metadata and selectable profiles."""

from __future__ import annotations

import asyncio
import unittest
from unittest.mock import patch

from yak_agent.api import server
from yak_agent.catalog import build_catalog
from yak_agent.config import Settings
from yak_agent.tools.registry import operation_ui
from yak_agent.yak_client import YakApiError


def _settings(profile: str = "data-sync") -> Settings:
    return Settings(
        llm_base_url="http://llm.example",
        llm_api_key="test-key",
        llm_model="test-model",
        yak_ops_base_url="http://yak.example",
        yak_ops_token="test-token",
        profile=profile,
    )


class CatalogTests(unittest.TestCase):
    def test_catalog_lists_declared_and_builtin_profiles(self) -> None:
        catalog = build_catalog(_settings("planning"))
        profiles = {profile["id"]: profile for profile in catalog["profiles"]}

        self.assertEqual(
            set(profiles),
            {"data-sync", "schedule", "data-quality", "data-service", "data-mining", "general", "planning"},
        )
        self.assertEqual(catalog["defaultProfile"], "planning")
        self.assertTrue(profiles["planning"]["default"])
        self.assertTrue(profiles["planning"]["builtin"])
        self.assertFalse(profiles["data-sync"]["builtin"])
        self.assertEqual(profiles["data-sync"]["label"], "数据同步")
        self.assertIn("同步任务", profiles["data-sync"]["description"])
        self.assertEqual(profiles["planning"]["label"], "实施规划")
        self.assertEqual(profiles["data-quality"]["label"], "数据质量")
        self.assertIn("质量", profiles["data-quality"]["description"])
        self.assertFalse(profiles["data-quality"]["builtin"])
        self.assertEqual(profiles["data-service"]["label"], "数据服务")
        self.assertIn("调用日志", profiles["data-service"]["description"])
        self.assertFalse(profiles["data-service"]["builtin"])
        self.assertEqual(profiles["data-mining"]["label"], "数据挖掘")
        self.assertIn("挖掘", profiles["data-mining"]["description"])
        self.assertFalse(profiles["data-mining"]["builtin"])

    def test_operation_metadata_is_derived_from_the_registry(self) -> None:
        tools = build_catalog(_settings())["tools"]

        task = tools["list_sync_tasks"]
        self.assertEqual(task["label"], "列出数据同步任务定义")
        self.assertEqual(task["category"], "exploring")
        self.assertTrue(task["readOnly"])
        self.assertEqual(task["domain"], "data-sync")

        create = tools["create_sync_task"]
        self.assertEqual(create["label"], "创建数据同步任务")
        self.assertEqual(create["category"], "changed")
        self.assertFalse(create["readOnly"])

        delete = tools["delete_sync_task"]
        self.assertEqual(delete["label"], "删除数据同步任务")
        self.assertEqual(delete["category"], "changed")

        self.assertEqual(tools["list_atom_indicators"]["category"], "exploring")
        quality = tools["get_data_quality_overview"]
        self.assertEqual(quality["label"], "获取数据质量概览")
        self.assertEqual(quality["category"], "exploring")
        self.assertEqual(quality["domain"], "data-quality")

        service = tools["get_data_service_overview"]
        self.assertEqual(service["label"], "获取数据服务调用概览")
        self.assertEqual(service["category"], "exploring")
        self.assertEqual(service["domain"], "data-service")

        toggle = tools["set_data_service_enabled"]
        self.assertEqual(toggle["label"], "启用/停用数据服务 API")
        self.assertEqual(toggle["category"], "changed")
        self.assertFalse(toggle["readOnly"])

    def test_host_tools_are_catalogued_but_sdk_only_tools_are_not(self) -> None:
        tools = build_catalog(_settings())["tools"]

        self.assertEqual(tools["propose_metric_draft"]["label"], "生成指标草稿提案")
        self.assertEqual(tools["run_analysis_script"]["category"], "ran")
        self.assertEqual(tools["TaskCreate"]["source"], "host")
        self.assertNotIn("download_task_log", tools)

    def test_explicit_ui_metadata_overrides_defaults(self) -> None:
        payload = {
            "id": "example",
            "risk": "readonly",
            "surface": "domain",
            "domain": "data-sync",
            "summary": "示例操作（需确认）",
            "ui": {"label": "自定义名称", "category": "ran"},
        }
        from yak_agent import catalog as catalog_module

        self.assertEqual(operation_ui(payload), {"label": "自定义名称", "category": "ran"})
        with (
            patch.object(catalog_module, "load_operations", return_value=[payload]),
            patch.object(
                catalog_module,
                "load_allowlist_entries",
                return_value={"example": {"tool": "example", "domain": "data-sync"}},
            ),
        ):
            tools = build_catalog(_settings())["tools"]
        self.assertEqual(tools["example"]["label"], "自定义名称")
        self.assertEqual(tools["example"]["category"], "ran")

    def test_ui_metadata_rejects_unknown_category_or_fields(self) -> None:
        for ui in (
            "bad",
            {"label": ""},
            {"category": "mutating"},
            {"unknown": "x"},
        ):
            with self.subTest(ui=ui):
                with self.assertRaises(YakApiError):
                    operation_ui({"id": "x", "ui": ui})


class CatalogEndpointTests(unittest.TestCase):
    def test_catalog_endpoint_returns_the_payload(self) -> None:
        settings = _settings()
        with (
            patch.object(server, "_get_settings", return_value=settings),
            patch.object(server, "service_guard"),
        ):
            payload = asyncio.run(server.catalog(None))

        self.assertEqual(payload["defaultProfile"], "data-sync")
        self.assertIn("list_sync_tasks", payload["tools"])
        self.assertTrue(any(profile["id"] == "planning" for profile in payload["profiles"]))


if __name__ == "__main__":
    unittest.main()
