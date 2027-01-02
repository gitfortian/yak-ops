"""Domain profile declarations: loading, validation and error paths."""

from __future__ import annotations

import tempfile
import unittest
from pathlib import Path

import yaml

from yak_agent.domain_profiles import (
    DomainProfileError,
    load_domain_profiles,
    validate_domain_profiles,
)
from yak_agent.tools.registry import load_allowlist_entries, load_operations


def _write_profile(
    root: Path, dir_name: str = "data-sync", create_skill_dirs: bool = True, **overrides
) -> Path:
    values = {
        "name": dir_name,
        "display_name": "Demo",
        "prompt": "data-sync",
        "scenarios": ["troubleshooting"],
        "tool_domains": ["data-sync"],
        "inventory_tools": ["list_sync_tasks"],
    }
    values.update(overrides)
    directory = root / dir_name
    directory.mkdir(parents=True, exist_ok=True)
    for scenario in values.get("scenarios") or []:
        if not create_skill_dirs:
            continue
        (directory / scenario).mkdir(exist_ok=True)
        (directory / scenario / "SKILL.md").write_text(
            "---\nname: demo\ndescription: demo\n---\n", encoding="utf-8"
        )
    (directory / "domain.yaml").write_text(
        yaml.safe_dump(values, allow_unicode=True), encoding="utf-8"
    )
    return directory


class InstalledProfileTests(unittest.TestCase):
    def test_declared_profiles_are_valid(self) -> None:
        profiles = load_domain_profiles()
        by_name = {profile.name: profile for profile in profiles}

        self.assertEqual(set(by_name), {"data-sync", "schedule", "data-quality", "data-service", "data-mining"})
        data_sync = by_name["data-sync"]
        self.assertEqual(data_sync.prompt, "data-sync")
        self.assertEqual(
            data_sync.inventory_tools, ("list_sync_tasks", "get_sync_task", "list_sync_instances")
        )
        schedule = by_name["schedule"]
        self.assertEqual(schedule.prompt, "schedule")
        self.assertEqual(schedule.inventory_tools, ("list_workflows",))
        data_quality = by_name["data-quality"]
        self.assertEqual(data_quality.prompt, "data-quality")
        self.assertEqual(data_quality.display_name, "数据质量")
        self.assertEqual(
            data_quality.inventory_tools,
            ("get_data_quality_overview", "list_data_quality_tables"),
        )
        data_service = by_name["data-service"]
        self.assertEqual(data_service.prompt, "data-service")
        self.assertEqual(data_service.display_name, "数据服务")
        self.assertEqual(
            data_service.inventory_tools,
            ("get_data_service_overview", "list_data_services"),
        )
        data_mining = by_name["data-mining"]
        self.assertEqual(data_mining.prompt, "data-mining")
        self.assertEqual(data_mining.display_name, "数据挖掘")
        self.assertEqual(
            data_mining.inventory_tools,
            ("list_mining_algorithms", "list_mining_tasks"),
        )
        validate_domain_profiles(profiles, load_operations(), load_allowlist_entries())

    def test_missing_declaration_returns_no_profiles(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            self.assertEqual(load_domain_profiles(Path(tmp)), [])


class DeclarationValidationTests(unittest.TestCase):
    def test_invalid_yaml_is_a_profile_error(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            directory = Path(tmp) / "demo"
            directory.mkdir()
            (directory / "domain.yaml").write_text("name: [", encoding="utf-8")
            with self.assertRaises(DomainProfileError) as ctx:
                load_domain_profiles(Path(tmp))
        self.assertIn("invalid YAML", str(ctx.exception))

    def _validate(self, root: Path, entries=None) -> None:
        validate_domain_profiles(
            load_domain_profiles(root),
            load_operations(),
            load_allowlist_entries() if entries is None else entries,
        )

    def test_valid_declaration_passes(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            _write_profile(Path(tmp))
            self._validate(Path(tmp))

    def test_name_must_match_the_directory(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            _write_profile(Path(tmp), dir_name="demo", name="other")
            with self.assertRaises(DomainProfileError) as ctx:
                load_domain_profiles(Path(tmp))
        self.assertIn("must match the directory", str(ctx.exception))

    def test_scenario_must_ship_a_skill(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            _write_profile(Path(tmp), scenarios=["missing"], create_skill_dirs=False)
            with self.assertRaises(DomainProfileError) as ctx:
                self._validate(Path(tmp))
        self.assertIn("has no missing/SKILL.md", str(ctx.exception))

    def test_inventory_tool_must_be_inventory_surface(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            _write_profile(Path(tmp), inventory_tools=["create_sync_task"])
            with self.assertRaises(DomainProfileError) as ctx:
                self._validate(Path(tmp))
        self.assertIn("expected 'inventory'", str(ctx.exception))

    def test_inventory_tool_must_exist_in_the_registry(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            _write_profile(Path(tmp), inventory_tools=["nope"])
            with self.assertRaises(DomainProfileError) as ctx:
                self._validate(Path(tmp))
        self.assertIn("not in the registry", str(ctx.exception))

    def test_inventory_tool_must_be_allowlisted(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            _write_profile(Path(tmp))
            with self.assertRaises(DomainProfileError) as ctx:
                self._validate(Path(tmp), entries={})
        self.assertIn("not allowlisted", str(ctx.exception))

    def test_prompt_fragment_must_exist(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            _write_profile(Path(tmp), prompt="missing")
            with self.assertRaises(DomainProfileError) as ctx:
                self._validate(Path(tmp))
        self.assertIn("prompt fragment", str(ctx.exception))

    def test_evals_file_must_exist_when_declared(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            _write_profile(Path(tmp), evals="evals/golden.yaml")
            with self.assertRaises(DomainProfileError) as ctx:
                self._validate(Path(tmp))
        self.assertIn("evals file", str(ctx.exception))


if __name__ == "__main__":
    unittest.main()
