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
    "list_workflow_instances",
    "get_workflow_instance",
    "list_workflow_instance_tasks",
    "list_task_instances",
    "list_business_processes",
    "list_dw_layers",
    "list_dimensions",
    "get_dimension_fields",
    "list_atom_indicators",
    "list_derived_indicators",
    "list_composite_indicators",
}

# The ops view adds read-only domain tools so it can drill into any domain.
_GENERAL_BASIC = _PLANNING_BASIC | {
    "get_sync_connector_options",
    "preview_sync_task",
    "get_sync_overview",
    "get_sync_instance_detail",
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
            ["current-time", "schedule-overview"],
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
        self.assertIn("save_model_design", {tool.name for tool in surface.basic})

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
        ):
            with self.subTest(tool=hidden):
                self.assertNotIn(hidden, names)

    def test_general_loads_cross_domain_read_only_skills(self) -> None:
        self.assertEqual(
            [skill.name for skill in self.surface.skills],
            [
                "data-sync-overview",
                "data-sync-troubleshooting",
                "data-sync-verify-change",
                "current-time",
                "project-inspection",
                "schedule-overview",
                "schedule-troubleshooting",
            ],
        )


class ScheduleProfileTests(unittest.TestCase):
    def setUp(self) -> None:
        self.surface = _surface(_settings("schedule"))

    def test_schedule_sees_workflow_tools_and_platform_primitives(self) -> None:
        names = {tool.name for tool in self.surface.basic}
        for expected in (
            "list_workflows",
            "list_workflow_instances",
            "get_workflow_instance",
            "list_workflow_instance_tasks",
            "list_task_instances",
            "get_current_time",
        ):
            with self.subTest(tool=expected):
                self.assertIn(expected, names)
        self.assertNotIn("create_sync_task", names)
        self.assertNotIn("get_sync_instance_detail", names)

    def test_schedule_loads_its_own_skills(self) -> None:
        self.assertEqual(
            [skill.name for skill in self.surface.skills],
            ["current-time", "schedule-overview", "schedule-troubleshooting"],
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
