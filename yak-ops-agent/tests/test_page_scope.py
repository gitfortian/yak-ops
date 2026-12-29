"""Execution-layer page scope: tools cannot read other page objects."""

from __future__ import annotations

import asyncio
import json
import unittest
from unittest.mock import patch

from yak_agent.config import Settings
from yak_agent.page_context import PageContext, get_page_registry
from yak_agent.tools.builder import build_tools
from yak_agent.tools.page_scope import PageScopeViolation, PageToolGuard
from yak_agent.yak_client import YakAuth

_AUTH = YakAuth(base_url="http://yak.example", token="test-token")


def _task() -> str:
    return json.dumps(
        {
            "id": 42,
            "parameters": {
                "definition": {
                    "source": {"datasource-id": "1"},
                    "sink": {"datasource-id": "2"},
                }
            },
        }
    )


def _fake_execute(op, auth, values, project_code, **kwargs):
    if op["id"] == "get_sync_task":
        return _task()
    if op["id"] == "get_sync_instance_detail":
        instance_id = int(values["instance_id"])
        return json.dumps({"definitionId": "42" if instance_id == 7 else "99"})
    if op["id"] == "get_data_quality_execution":
        return json.dumps(
            {
                "executionNo": "QE-1",
                "monitorId": 5,
                "rules": [
                    {"id": 11, "ruleId": 101},
                    {"id": 12, "ruleId": 102},
                ],
            }
        )
    raise AssertionError(f"unexpected operation {op['id']}")


def _preview_parameters(source_id: str = "1", sink_id: str = "2") -> str:
    return json.dumps(
        {
            "scope": "SINGLE_TABLE",
            "intent": {
                "version": 2,
                "source": {"datasourceId": source_id},
                "sink": {"datasourceId": sink_id},
            },
        }
    )


def _datasource_guard() -> PageToolGuard:
    return PageToolGuard(
        PageContext(page="datasource.detail", objectType="datasource", objectId="12"),
        _AUTH,
        1,
    )


def _task_guard() -> PageToolGuard:
    return PageToolGuard(
        PageContext(page="data-sync.task.detail", objectType="data-sync-task", objectId="42"),
        _AUTH,
        1,
    )


def _task_list_guard() -> PageToolGuard:
    return PageToolGuard(
        PageContext(page="data-sync.task.list", objectType="data-sync-task"),
        _AUTH,
        1,
    )


class PageScopeTests(unittest.TestCase):
    def _validate(self, guard, op_id, values):
        with patch("yak_agent.tools.page_scope.execute", side_effect=_fake_execute):
            return asyncio.run(guard.validate(op_id, values))

    def test_datasource_page_is_bound_to_current_datasource(self) -> None:
        guard = _datasource_guard()

        self._validate(guard, "get_data_source", {"data_source_id": 12})
        self._validate(guard, "list_data_source_tables", {"data_source_id": "12"})
        with self.assertRaises(PageScopeViolation):
            self._validate(guard, "get_data_source", {"data_source_id": 13})

    def test_task_list_page_allows_project_read_tools_and_rejects_others(self) -> None:
        guard = _task_list_guard()

        values = self._validate(
            guard,
            "list_sync_tasks",
            {"keyword": "orders", "page_no": 1, "page_size": 50},
        )
        self.assertEqual(values["keyword"], "orders")
        self._validate(guard, "get_sync_overview", {})
        with self.assertRaises(PageScopeViolation):
            self._validate(guard, "get_sync_task", {"task_code": 42})
        with self.assertRaises(PageScopeViolation):
            self._validate(guard, "create_sync_task", {})

    def test_task_page_binds_task_and_instances(self) -> None:
        guard = _task_guard()

        self._validate(guard, "get_sync_task", {"task_code": 42})
        with self.assertRaises(PageScopeViolation):
            self._validate(guard, "get_sync_task", {"task_code": 43})

        values = self._validate(guard, "list_sync_instances", {})
        self.assertEqual(values["task_code"], 42)
        with self.assertRaises(PageScopeViolation):
            self._validate(guard, "list_sync_instances", {"task_code": 43})

        self._validate(guard, "get_sync_instance_detail", {"instance_id": 7})
        self._validate(guard, "query_task_log", {"task_instance_id": "7"})
        with self.assertRaises(PageScopeViolation):
            self._validate(guard, "get_sync_instance_detail", {"instance_id": 8})
        with self.assertRaises(PageScopeViolation):
            self._validate(guard, "query_task_log", {"task_instance_id": 8})

    def test_task_page_only_allows_related_datasources(self) -> None:
        guard = _task_guard()

        self._validate(guard, "get_data_source", {"data_source_id": 1})
        self._validate(guard, "list_data_source_columns", {"data_source_id": "2"})
        with self.assertRaises(PageScopeViolation):
            self._validate(guard, "get_data_source", {"data_source_id": 3})

    def test_task_page_allows_preview_for_related_datasources(self) -> None:
        values = {"parameters_json": _preview_parameters()}

        self.assertEqual(self._validate(_task_guard(), "preview_sync_task", values), values)
        self.assertEqual(self._validate(_task_guard(), "preflight_sync_task", values), values)

    def test_task_page_rejects_preview_of_unrelated_datasource(self) -> None:
        guard = _task_guard()

        with self.assertRaises(PageScopeViolation):
            self._validate(
                guard,
                "preview_sync_task",
                {"parameters_json": _preview_parameters(source_id="3")},
            )
        with self.assertRaises(PageScopeViolation):
            self._validate(
                guard,
                "preview_sync_task",
                {"parameters_json": _preview_parameters(sink_id="3")},
            )
        with self.assertRaises(PageScopeViolation):
            self._validate(guard, "preview_sync_task", {"parameters_json": "not-json"})
        with self.assertRaises(PageScopeViolation):
            self._validate(guard, "preview_sync_task", {"parameters_json": "{}"})

    def test_dimension_workbench_binds_model_and_allows_reference_lists(self) -> None:
        guard = PageToolGuard(
            PageContext(
                page="modeling.dimension.workbench",
                objectType="dimension-model",
                objectId="dimension-1",
                tab="editor",
            ),
            _AUTH,
            1,
        )

        self._validate(guard, "get_dimension", {})
        self._validate(guard, "get_dimension_fields", {"dimension_id": "dimension-1"})
        self._validate(guard, "get_dimension_versions", {})
        self._validate(guard, "get_dimension_publish_history", {"dimension_id": "dimension-1"})
        self._validate(guard, "list_dw_layers", {})
        self._validate(guard, "list_business_processes", {})
        with self.assertRaises(PageScopeViolation):
            self._validate(guard, "get_dimension", {"dimension_id": "dimension-2"})
        with self.assertRaises(PageScopeViolation):
            self._validate(guard, "get_dimension_fields", {"dimension_id": "dimension-2"})
        with self.assertRaises(PageScopeViolation):
            self._validate(guard, "list_dimensions", {})
        with self.assertRaises(PageScopeViolation):
            self._validate(guard, "get_sync_task", {"task_code": 42})

    def test_indicator_workbench_restricts_tab_type_and_object(self) -> None:
        atom = PageToolGuard(
            PageContext(
                page="modeling.indicator.workbench",
                objectType="indicator-model",
                objectId="indicator-1",
                tab="atom",
            ),
            _AUTH,
            1,
        )

        self._validate(atom, "get_atom_indicator", {})
        self._validate(atom, "get_atom_indicator_versions", {"indicator_id": "indicator-1"})
        with self.assertRaises(PageScopeViolation):
            self._validate(atom, "get_atom_indicator", {"indicator_id": "indicator-2"})
        with self.assertRaises(PageScopeViolation):
            self._validate(atom, "get_derived_indicator", {})
        with self.assertRaises(PageScopeViolation):
            self._validate(atom, "list_dimensions", {})

        derived = PageToolGuard(
            PageContext(
                page="modeling.indicator.workbench",
                objectType="indicator-model",
                objectId="indicator-9",
                tab="derived",
            ),
            _AUTH,
            1,
        )
        self._validate(derived, "get_derived_indicator", {})
        with self.assertRaises(PageScopeViolation):
            self._validate(derived, "get_atom_indicator", {})

        bad_tab = PageToolGuard(
            PageContext(
                page="modeling.indicator.workbench",
                objectType="indicator-model",
                objectId="indicator-9",
                tab="modifier",
            ),
            _AUTH,
            1,
        )
        with self.assertRaises(PageScopeViolation):
            self._validate(bad_tab, "get_atom_indicator", {})

    def test_data_quality_overview_allows_read_tools_only(self) -> None:
        guard = PageToolGuard(
            PageContext(page="data-quality.overview", objectType="data-quality", tab="overview"),
            _AUTH,
            1,
        )

        for op_id in (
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
        ):
            self._validate(guard, op_id, {})
        for op_id in ("run_data_quality_monitor", "handle_data_quality_issue", "get_sync_task"):
            with self.assertRaises(PageScopeViolation):
                self._validate(guard, op_id, {})

    def test_data_quality_execution_detail_binds_execution_and_related_records(self) -> None:
        guard = PageToolGuard(
            PageContext(
                page="data-quality.execution.detail",
                objectType="data-quality-execution",
                objectId="QE-1",
                tab="current",
            ),
            _AUTH,
            1,
        )

        values = self._validate(guard, "get_data_quality_execution", {})
        self.assertEqual(values["execution_no"], "QE-1")
        with self.assertRaises(PageScopeViolation):
            self._validate(guard, "get_data_quality_execution", {"execution_no": "QE-2"})

        values = self._validate(guard, "get_data_quality_monitor", {})
        self.assertEqual(values["monitor_id"], 5)
        self._validate(guard, "get_data_quality_monitor", {"monitor_id": "5"})
        with self.assertRaises(PageScopeViolation):
            self._validate(guard, "get_data_quality_monitor", {"monitor_id": 6})

        self._validate(guard, "get_data_quality_rule", {"rule_id": 101})
        self._validate(guard, "get_data_quality_rule", {"rule_id": "102"})
        with self.assertRaises(PageScopeViolation):
            self._validate(guard, "get_data_quality_rule", {"rule_id": 103})
        with self.assertRaises(PageScopeViolation):
            self._validate(guard, "get_data_quality_rule", {})

        self._validate(guard, "list_data_quality_issue_handling", {"rule_execution_id": 11})
        self._validate(guard, "list_data_quality_issue_handling", {"rule_execution_id": "12"})
        with self.assertRaises(PageScopeViolation):
            self._validate(guard, "list_data_quality_issue_handling", {"rule_execution_id": 13})
        with self.assertRaises(PageScopeViolation):
            self._validate(guard, "list_data_quality_issue_handling", {})

        for op_id in (
            "run_data_quality_monitor",
            "handle_data_quality_issue",
            "list_data_quality_executions",
            "list_data_quality_monitors",
            "get_sync_task",
        ):
            with self.assertRaises(PageScopeViolation):
                self._validate(guard, op_id, {})

    def test_data_service_project_pages_allow_read_tools_only(self) -> None:
        read_ops = (
            "get_data_service_overview",
            "list_data_services",
            "get_data_service",
            "get_data_service_metrics",
            "get_data_service_runtime",
            "list_data_service_logs",
            "list_data_service_alert_events",
            "get_data_service_alert_unread_count",
            "list_data_service_alert_rules",
        )
        for page, tab in (("data-service.overview", "overview"), ("data-service.alerts", "alerts")):
            guard = PageToolGuard(
                PageContext(page=page, objectType="data-service", tab=tab),
                _AUTH,
                1,
            )
            with self.subTest(page=page):
                for op_id in read_ops:
                    self._validate(guard, op_id, {})
                for op_id in (
                    "acknowledge_data_service_alert_event",
                    "acknowledge_data_service_alert_events",
                    "set_data_service_enabled",
                    "get_data_quality_overview",
                    "list_sync_tasks",
                ):
                    with self.assertRaises(PageScopeViolation):
                        self._validate(guard, op_id, {})

    def test_data_service_detail_binds_current_api(self) -> None:
        guard = PageToolGuard(
            PageContext(
                page="data-service.detail",
                objectType="data-service-api",
                objectId="6",
            ),
            _AUTH,
            1,
        )
        detail_ops = (
            "get_data_service",
            "get_data_service_metrics",
            "get_data_service_runtime",
            "list_data_service_logs",
            "list_data_service_alert_events",
            "get_data_service_alert_unread_count",
            "list_data_service_alert_rules",
        )

        for op_id in detail_ops:
            with self.subTest(op=op_id):
                values = self._validate(guard, op_id, {})
                self.assertEqual(values["api_id"], 6)
                self._validate(guard, op_id, {"api_id": "6"})
                with self.assertRaises(PageScopeViolation):
                    self._validate(guard, op_id, {"api_id": 7})

        for op_id in (
            "list_data_services",
            "get_data_service_overview",
            "acknowledge_data_service_alert_event",
            "acknowledge_data_service_alert_events",
            "set_data_service_enabled",
            "get_sync_task",
        ):
            with self.subTest(op=op_id), self.assertRaises(PageScopeViolation):
                self._validate(guard, op_id, {})

        invalid = PageToolGuard(
            PageContext(
                page="data-service.detail",
                objectType="data-service-api",
                objectId="not-a-number",
            ),
            _AUTH,
            1,
        )
        with self.assertRaises(PageScopeViolation):
            self._validate(invalid, "get_data_service", {})

    def test_operation_tool_is_wrapped_by_the_guard(self) -> None:
        page = get_page_registry().require("data-sync.task.detail")
        settings = Settings(
            llm_base_url="http://llm.example",
            llm_api_key="test-key",
            llm_model="test-model",
            yak_ops_base_url="http://yak.example",
            yak_ops_token="test-token",
            llm_context_size=64000,
            memory_enabled=False,
        )
        tools = {
            tool.name: tool
            for tool in build_tools(
                settings,
                auth=_AUTH,
                project_code=1,
                page_spec=page,
                page_context=PageContext(
                    page="data-sync.task.detail",
                    objectType="data-sync-task",
                    objectId="42",
                ),
            )
        }

        with self.assertRaises(PageScopeViolation):
            asyncio.run(tools["get_sync_task"].call(task_code=43))


if __name__ == "__main__":
    unittest.main()
