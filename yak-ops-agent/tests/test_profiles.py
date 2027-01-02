"""Tool profiles: default domain surface, planning surface and prompt fragments."""

from __future__ import annotations

import tempfile
import unittest
from pathlib import Path

from yak_agent.agent.prompt import compose_system_prompt, select_domain_fragments
from yak_agent.config import Settings
from yak_agent.tools.builder import build_tool_surface
from yak_agent.tools.validation import ToolConfigurationError
from yak_agent.workspace import SessionWorkspace
from yak_agent.yak_client import YakAuth

_BASE = {
    "llm_base_url": "http://llm.example",
    "llm_api_key": "test-key",
    "llm_model": "test-model",
    "yak_ops_base_url": "http://yak.example",
    "yak_ops_token": "test-token",
    "llm_context_size": 64000,
}

_TASK_TOOLS = {"TaskCreate", "TaskList", "TaskGet", "TaskUpdate"}

_DOMAIN_BASIC = _TASK_TOOLS | {
    "list_sync_tasks",
    "get_sync_task",
    "get_sync_connector_options",
    "preview_sync_task",
    "preflight_sync_task",
    "get_sync_overview",
    "list_sync_instances",
    "get_sync_instance_detail",
    "list_data_sources",
    "get_data_source",
    "list_data_source_tables",
    "list_data_source_columns",
    "create_sync_task",
    "update_sync_task",
    "publish_sync_task",
    "unpublish_sync_task",
    "run_sync_task",
    "delete_sync_task",
    "stop_task_instance",
    "force_success_task_instance",
    "list_workflow_instances",
    "get_workflow_instance",
    "list_workflow_instance_tasks",
    "list_task_instances",
    "get_current_time",
}

_PLANNING_BASIC = _TASK_TOOLS | {
    "get_current_time",
    "list_data_sources",
    "get_data_source",
    "list_data_source_tables",
    "list_data_source_columns",
    "list_sync_tasks",
    "get_sync_task",
    "list_sync_instances",
    "list_workflows",
    "list_workflow_lineages",
    "list_workflow_instances",
    "get_workflow_instance",
    "list_workflow_instance_tasks",
    "list_task_instances",
    "list_data_domains",
    "list_field_standards",
    "list_code_standards",
    "list_naming_dictionaries",
    "list_business_processes",
    "list_dw_layers",
    "list_dimensions",
    "get_dimension",
    "get_dimension_fields",
    "list_atom_indicators",
    "get_atom_indicator",
    "list_derived_indicators",
    "get_derived_indicator",
    "list_composite_indicators",
    "get_composite_indicator",
    "get_data_quality_overview",
    "list_data_quality_tables",
    "get_data_service_overview",
    "list_data_services",
    "list_mining_algorithms",
    "list_mining_tasks",
    "audit_dimension_standards",
}

# The ops view adds read-only domain tools so it can drill into any domain.
_GENERAL_BASIC = _PLANNING_BASIC | {
    "get_sync_connector_options",
    "preview_sync_task",
    "preflight_sync_task",
    "get_sync_overview",
    "get_sync_instance_detail",
    "list_data_quality_rules",
    "get_data_quality_rule",
    "list_data_quality_monitors",
    "get_data_quality_monitor",
    "list_data_quality_executions",
    "get_data_quality_execution",
    "list_data_quality_rule_executions",
    "list_data_quality_issue_handling",
    "get_data_service",
    "get_data_service_metrics",
    "get_data_service_runtime",
    "list_data_service_logs",
    "list_data_service_alert_events",
    "get_data_service_alert_unread_count",
    "list_data_service_alert_rules",
    "get_mining_algorithm",
    "get_mining_task",
    "validate_mining_task",
    "get_mining_task_schedule",
    "list_mining_executions",
    "get_mining_execution",
    "get_dimension_versions",
    "get_dimension_publish_history",
    "get_atom_indicator_versions",
    "get_derived_indicator_versions",
    "get_composite_indicator_versions",
    "get_workflow_lineage",
    "get_workflow_lineage_by_name",
    "list_dependent_tasks",
    "verify_workflow_task_delete",
}


def _settings(profile: str | None = None, **overrides) -> Settings:
    values = dict(_BASE)
    values.update(overrides)
    if profile is not None:
        values["profile"] = profile
    return Settings(**values)


def _surface(settings: Settings):
    return build_tool_surface(
        settings,
        auth=YakAuth(base_url="http://yak.example", token="test-token"),
        project_code=1,
    )


class DomainProfileSurfaceTests(unittest.TestCase):
    def test_default_profile_keeps_the_legacy_surface(self) -> None:
        surface = _surface(_settings())

        self.assertEqual({tool.name for tool in surface.basic}, _DOMAIN_BASIC)
        self.assertEqual([group.name for group in surface.groups], ["analysis"])
        analysis = {tool.name for tool in surface.groups[0].tools}
        self.assertIn("read_skill_resource", analysis)
        self.assertIn("run_skill_script", analysis)
        self.assertNotIn("download_task_log", {tool.name for tool in surface.basic})
        self.assertEqual(len(surface.skills), 6)


class PlanningProfileTests(unittest.TestCase):
    def setUp(self) -> None:
        self.surface = _surface(_settings("planning"))

    def test_planning_profile_only_sees_platform_and_inventory(self) -> None:
        self.assertEqual({tool.name for tool in self.surface.basic}, _PLANNING_BASIC)

    def test_planning_profile_has_no_groups_and_no_heavy_tools(self) -> None:
        self.assertEqual(self.surface.groups, [])
        names = {tool.name for tool in self.surface.all_tools()}
        for hidden in (
            "download_task_log",
            "run_skill_script",
            "read_skill_resource",
            "create_sync_task",
            "publish_sync_task",
            "delete_sync_task",
            "preview_sync_task",
        ):
            with self.subTest(tool=hidden):
                self.assertNotIn(hidden, names)

    def test_planning_profile_only_loads_read_only_skills(self) -> None:
        self.assertEqual(
            [skill.name for skill in self.surface.skills],
            [
                "data-mining-overview",
                "data-quality-overview",
                "data-service-overview",
                "modeling-standard-check",
                "current-time",
                "schedule-overview",
            ],
        )

    def test_planning_profile_loads_modeling_skill_with_workspace(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            surface = build_tool_surface(
                _settings("planning"),
                auth=YakAuth(base_url="http://yak.example", token="test-token"),
                workspace=SessionWorkspace(Path(tmp) / "workspace"),
                project_code=1,
            )

        self.assertIn("intelligent-modeling", [skill.name for skill in surface.skills])
        names = {tool.name for tool in surface.basic}
        self.assertIn("save_model_design", names)
        self.assertIn("propose_model_draft", names)
        self.assertIn("propose_metric_draft", names)
        self.assertIn("list_data_domains", names)
        self.assertIn("list_field_standards", names)

    def test_unknown_profile_fails_fast(self) -> None:
        with self.assertRaises(ToolConfigurationError) as ctx:
            _surface(_settings("modeling"))

        self.assertIn("unknown agent profile", str(ctx.exception))


class GeneralProfileTests(unittest.TestCase):
    """The cross-domain ops view: platform + inventories + read-only domain
    tools + analysis, never writes."""

    def setUp(self) -> None:
        self.surface = _surface(_settings("general"))

    def test_general_sees_platform_inventory_and_read_only_domain_tools(self) -> None:
        self.assertEqual({tool.name for tool in self.surface.basic}, _GENERAL_BASIC)
        names = {tool.name for tool in self.surface.basic}
        for expected in ("preview_sync_task", "get_sync_overview", "get_sync_instance_detail"):
            with self.subTest(tool=expected):
                self.assertIn(expected, names)

    def test_general_has_analysis_but_no_write_tools(self) -> None:
        self.assertEqual([group.name for group in self.surface.groups], ["analysis"])
        names = {tool.name for tool in self.surface.all_tools()}
        for hidden in (
            "create_sync_task",
            "publish_sync_task",
            "delete_sync_task",
            "stop_task_instance",
            "force_success_task_instance",
            "control_workflow_instance",
        ):
            with self.subTest(tool=hidden):
                self.assertNotIn(hidden, names)

    def test_general_loads_cross_domain_read_only_skills(self) -> None:
        self.assertEqual(
            [skill.name for skill in self.surface.skills],
            [
                "data-mining-overview",
                "data-quality-overview",
                "data-quality-troubleshooting",
                "data-service-overview",
                "data-service-troubleshooting",
                "data-sync-overview",
                "data-sync-troubleshooting",
                "data-sync-verify-change",
                "modeling-standard-check",
                "current-time",
                "project-inspection",
                "schedule-impact",
                "schedule-overview",
                "schedule-troubleshooting",
            ],
        )


class DataQualityProfileTests(unittest.TestCase):
    def setUp(self) -> None:
        self.surface = _surface(_settings("data-quality"))

    def test_data_quality_profile_sees_quality_tools(self) -> None:
        names = {tool.name for tool in self.surface.basic}
        for expected in (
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
            "run_data_quality_monitor",
            "handle_data_quality_issue",
        ):
            with self.subTest(tool=expected):
                self.assertIn(expected, names)
        for hidden in ("create_sync_task", "control_workflow_instance"):
            with self.subTest(tool=hidden):
                self.assertNotIn(hidden, names)

    def test_data_quality_loads_its_own_skills(self) -> None:
        self.assertEqual(
            [skill.name for skill in self.surface.skills],
            [
                "data-quality-action",
                "data-quality-overview",
                "data-quality-troubleshooting",
                "current-time",
            ],
        )


class DataServiceProfileTests(unittest.TestCase):
    def setUp(self) -> None:
        self.surface = _surface(_settings("data-service"))

    def test_data_service_profile_sees_read_and_write_service_tools(self) -> None:
        names = {tool.name for tool in self.surface.basic}
        for expected in (
            "get_data_service_overview",
            "list_data_services",
            "get_data_service",
            "get_data_service_metrics",
            "get_data_service_runtime",
            "list_data_service_logs",
            "list_data_service_alert_events",
            "get_data_service_alert_unread_count",
            "list_data_service_alert_rules",
            "acknowledge_data_service_alert_event",
            "acknowledge_data_service_alert_events",
            "set_data_service_enabled",
        ):
            with self.subTest(tool=expected):
                self.assertIn(expected, names)
        for hidden in ("create_sync_task", "control_workflow_instance"):
            with self.subTest(tool=hidden):
                self.assertNotIn(hidden, names)

    def test_data_service_writes_are_hidden_from_broad_profiles(self) -> None:
        for profile in ("planning", "general"):
            names = {tool.name for tool in _surface(_settings(profile)).basic}
            for hidden in (
                "acknowledge_data_service_alert_event",
                "acknowledge_data_service_alert_events",
                "set_data_service_enabled",
            ):
                with self.subTest(profile=profile, tool=hidden):
                    self.assertNotIn(hidden, names)

    def test_data_service_loads_its_own_skills(self) -> None:
        self.assertEqual(
            [skill.name for skill in self.surface.skills],
            [
                "data-service-action",
                "data-service-overview",
                "data-service-troubleshooting",
                "current-time",
            ],
        )


class DataMiningProfileTests(unittest.TestCase):
    def setUp(self) -> None:
        self.surface = _surface(_settings("data-mining"))

    def test_data_mining_profile_sees_read_and_write_tools(self) -> None:
        names = {tool.name for tool in self.surface.basic}
        for expected in (
            "list_mining_algorithms",
            "get_mining_algorithm",
            "list_mining_tasks",
            "get_mining_task",
            "validate_mining_task",
            "get_mining_task_schedule",
            "list_mining_executions",
            "get_mining_execution",
            "create_mining_task",
            "update_mining_task",
            "delete_mining_task",
            "run_mining_task",
            "save_mining_task_schedule",
            "cancel_mining_execution",
            "rerun_mining_execution",
        ):
            with self.subTest(tool=expected):
                self.assertIn(expected, names)
        for hidden in ("create_sync_task", "control_workflow_instance", "run_data_quality_monitor"):
            with self.subTest(tool=hidden):
                self.assertNotIn(hidden, names)

    def test_data_mining_writes_are_hidden_from_broad_profiles(self) -> None:
        for profile in ("planning", "general"):
            names = {tool.name for tool in _surface(_settings(profile)).basic}
            for hidden in (
                "create_mining_task",
                "update_mining_task",
                "delete_mining_task",
                "run_mining_task",
                "save_mining_task_schedule",
                "cancel_mining_execution",
                "rerun_mining_execution",
            ):
                with self.subTest(profile=profile, tool=hidden):
                    self.assertNotIn(hidden, names)

    def test_data_mining_loads_its_own_skills(self) -> None:
        self.assertEqual(
            {skill.name for skill in self.surface.skills},
            {
                "data-mining-create-task",
                "data-mining-overview",
                "data-mining-troubleshooting",
                "current-time",
            },
        )


class ScheduleProfileTests(unittest.TestCase):
    def setUp(self) -> None:
        self.surface = _surface(_settings("schedule"))

    def test_schedule_sees_workflow_tools_and_platform_primitives(self) -> None:
        names = {tool.name for tool in self.surface.basic}
        for expected in (
            "list_workflows",
            "list_workflow_lineages",
            "get_workflow_lineage",
            "get_workflow_lineage_by_name",
            "list_dependent_tasks",
            "verify_workflow_task_delete",
            "list_workflow_instances",
            "get_workflow_instance",
            "list_workflow_instance_tasks",
            "list_task_instances",
            "control_workflow_instance",
            "get_current_time",
        ):
            with self.subTest(tool=expected):
                self.assertIn(expected, names)
        self.assertNotIn("create_sync_task", names)
        self.assertNotIn("get_sync_instance_detail", names)

    def test_schedule_action_is_destructive_and_schedule_only(self) -> None:
        action = next(
            tool for tool in self.surface.basic if tool.name == "control_workflow_instance"
        )

        self.assertFalse(action.is_read_only)
        self.assertNotIn(
            "control_workflow_instance",
            {tool.name for tool in _surface(_settings("planning")).basic},
        )
        self.assertNotIn(
            "control_workflow_instance",
            {tool.name for tool in _surface(_settings("general")).basic},
        )

    def test_schedule_loads_its_own_skills(self) -> None:
        self.assertEqual(
            [skill.name for skill in self.surface.skills],
            [
                "current-time",
                "schedule-action",
                "schedule-impact",
                "schedule-overview",
                "schedule-troubleshooting",
            ],
        )


class PromptFragmentTests(unittest.TestCase):
    def test_domain_profile_keeps_its_operational_fragment(self) -> None:
        selected = select_domain_fragments(
            ["data-sync", "datasource", "task-log"],
            profile="data-sync",
            owned={"data-sync"},
        )

        self.assertEqual(selected, ["data-sync", "datasource", "task-log"])

    def test_planning_profile_replaces_the_domain_fragment(self) -> None:
        selected = select_domain_fragments(
            ["data-sync", "datasource"],
            profile="planning",
            owned={"data-sync"},
        )

        self.assertEqual(selected, ["planning", "datasource"])

    def test_declared_prompt_fragment_overrides_the_domain_name(self) -> None:
        selected = select_domain_fragments(
            ["data-sync"],
            profile="data-sync",
            owned={"data-sync"},
            prompts={"data-sync": "data-sync-core"},
        )

        self.assertEqual(selected, ["data-sync-core"])

    def test_general_profile_replaces_domain_fragments(self) -> None:
        selected = select_domain_fragments(
            ["data-sync", "schedule", "datasource"],
            profile="general",
            owned={"data-sync", "schedule"},
        )

        self.assertEqual(selected, ["general", "datasource"])

    def test_general_prompt_contains_cross_domain_rules(self) -> None:
        prompt = compose_system_prompt(["general"])

        self.assertIn("运维视图（跨域只读）", prompt)
        self.assertNotIn("数据同步领域", prompt)

    def test_planning_prompt_excludes_operational_rules(self) -> None:
        prompt = compose_system_prompt(
            select_domain_fragments(
                ["data-sync", "datasource"],
                profile="planning",
                owned={"data-sync"},
            )
        )

        self.assertIn("规划领域（跨域盘点）", prompt)
        self.assertIn("数据源目录领域", prompt)
        self.assertNotIn("数据同步领域", prompt)
        self.assertNotIn("data-sync-create-task", prompt)

    def test_domain_prompt_still_contains_operational_rules(self) -> None:
        prompt = compose_system_prompt(
            select_domain_fragments(
                ["data-sync", "datasource", "task-log"],
                profile="data-sync",
                owned={"data-sync"},
            )
        )

        self.assertIn("数据同步领域", prompt)
        self.assertIn("data-sync-create-task", prompt)
        self.assertNotIn("规划领域（跨域盘点）", prompt)


if __name__ == "__main__":
    unittest.main()
