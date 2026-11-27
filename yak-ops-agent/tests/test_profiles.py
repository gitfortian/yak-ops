"""Tool profiles: default domain surface, planning surface and prompt fragments."""

from __future__ import annotations

import unittest

from yak_agent.agent.prompt import compose_system_prompt, select_domain_fragments
from yak_agent.config import Settings
from yak_agent.tools.builder import build_tool_surface
from yak_agent.tools.validation import ToolConfigurationError
from yak_agent.yak_client import YakAuth

_BASE = {
    "llm_base_url": "http://llm.example",
    "llm_api_key": "test-key",
    "llm_model": "test-model",
    "yak_ops_base_url": "http://yak.example",
    "yak_ops_token": "test-token",
    "llm_context_size": 64000,
}

_DOMAIN_BASIC = {
    "list_sync_tasks",
    "get_sync_task",
    "preview_sync_task",
    "get_sync_overview",
    "list_sync_instances",
    "get_sync_instance_detail",
    "query_task_log",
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
    "get_current_time",
}

_PLANNING_BASIC = {
    "get_current_time",
    "list_data_sources",
    "get_data_source",
    "list_data_source_tables",
    "list_data_source_columns",
    "query_task_log",
    "list_sync_tasks",
    "get_sync_task",
    "list_sync_instances",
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
        self.assertIn("download_task_log", analysis)
        self.assertIn("read_skill_resource", analysis)
        self.assertIn("run_skill_script", analysis)
        self.assertNotIn("download_task_log", {tool.name for tool in surface.basic})
        self.assertEqual(len(surface.skills), 7)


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
        self.assertEqual([skill.name for skill in self.surface.skills], ["current-time"])

    def test_unknown_profile_fails_fast(self) -> None:
        with self.assertRaises(ToolConfigurationError) as ctx:
            _surface(_settings("modeling"))

        self.assertIn("unknown agent profile", str(ctx.exception))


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
