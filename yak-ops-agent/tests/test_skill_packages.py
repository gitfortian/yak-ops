"""Skill package layout, manifest validation and resource boundaries."""

from __future__ import annotations

import tempfile
import unittest
from pathlib import Path

from yak_agent.skill_packages import (
    SkillPackageError,
    load_skill_packages,
    packages_in_group,
)


def _write_package(
    root: Path,
    relative: str,
    *,
    name: str = "demo",
    manifest: str | None = None,
    body: str = "# demo skill",
) -> Path:
    package_dir = root / relative
    package_dir.mkdir(parents=True)
    (package_dir / "SKILL.md").write_text(
        f"---\nname: {name}\ndescription: demo skill for tests\n---\n\n{body}\n",
        encoding="utf-8",
    )
    if manifest is not None:
        (package_dir / "manifest.yaml").write_text(manifest, encoding="utf-8")
    return package_dir


class InstalledPackageTests(unittest.TestCase):
    def test_shipped_packages_are_scenario_skills(self) -> None:
        packages = {package.name: package for package in load_skill_packages()}

        self.assertEqual(
            set(packages),
            {
                "current-time",
                "data-mining-create-task",
                "data-mining-overview",
                "data-mining-troubleshooting",
                "data-quality-action",
                "data-quality-overview",
                "data-quality-troubleshooting",
                "data-service-action",
                "data-service-overview",
                "data-service-troubleshooting",
                "data-sync-create-task",
                "data-sync-change-task",
                "data-sync-troubleshooting",
                "data-sync-overview",
                "data-sync-verify-change",
                "project-inspection",
                "schedule-action",
                "schedule-impact",
                "schedule-overview",
                "schedule-troubleshooting",
                "intelligent-modeling",
                "modeling-standard-check",
                "requirement-planning",
            },
        )
        for package in packages.values():
            self.assertEqual(package.group, "basic")
        self.assertEqual(packages["data-sync-create-task"].version, "1.0.0")
        self.assertEqual(packages["data-sync-troubleshooting"].version, "1.0.0")

    def test_troubleshooting_package_ships_reference_and_script(self) -> None:
        packages = {package.name: package for package in load_skill_packages()}
        troubleshooting = packages["data-sync-troubleshooting"]

        self.assertIn("唯一约束", troubleshooting.read_resource("references/log-patterns.md"))
        self.assertIn("import yak_agent_sdk", troubleshooting.script_source("analyze_failures.py"))

    def test_change_task_requires_a_run_state_check_before_delete(self) -> None:
        packages = {package.name: package for package in load_skill_packages()}
        text = packages["data-sync-change-task"].skill.markdown

        for expected in (
            "变更前影响检查",
            "RUNNING_EXECUTION",
            "NEED_FAULT_TOLERANCE",
            "delete_sync_task",
            "工作流依赖未接入",
        ):
            with self.subTest(expected=expected):
                self.assertIn(expected, text)

    def test_verify_change_package_covers_every_write_action(self) -> None:
        packages = {package.name: package for package in load_skill_packages()}
        verify = packages["data-sync-verify-change"]

        for action in (
            "create_sync_task",
            "update_sync_task",
            "publish_sync_task",
            "unpublish_sync_task",
            "run_sync_task",
            "stop_task_instance",
            "force_success_task_instance",
            "delete_sync_task",
        ):
            with self.subTest(action=action):
                self.assertIn(action, verify.skill.markdown)
        self.assertIn("无法验证", verify.skill.markdown)
        self.assertIn("状态待刷新", verify.skill.markdown)
        self.assertIn("list_sync_instances", verify.manifest["required_tools"])

    def test_packages_in_group_filters_by_manifest(self) -> None:
        packages = load_skill_packages()

        basic = {package.name for package in packages_in_group(packages, "basic")}

        self.assertIn("current-time", basic)
        self.assertIn("data-sync-troubleshooting", basic)
        self.assertIn("data-sync-overview", basic)
        self.assertEqual(packages_in_group(packages, "analysis"), [])


class ManifestValidationTests(unittest.TestCase):
    def test_missing_manifest_defaults_to_basic(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            _write_package(Path(tmp), "demo")

            package = load_skill_packages(Path(tmp))[0]

        self.assertEqual(package.group, "basic")
        self.assertEqual(package.version, "")

    def test_manifest_group_and_version_are_loaded(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            _write_package(
                Path(tmp),
                "data-sync/demo",
                manifest="name: demo\ngroup: analysis\nversion: 2.1.0\n",
            )

            package = load_skill_packages(Path(tmp))[0]

        self.assertEqual(package.group, "analysis")
        self.assertEqual(package.version, "2.1.0")

    def test_name_must_match_frontmatter(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            _write_package(Path(tmp), "demo", manifest="name: other\n")

            with self.assertRaises(SkillPackageError):
                load_skill_packages(Path(tmp))

    def test_unknown_required_tool_is_rejected(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            _write_package(
                Path(tmp),
                "demo",
                manifest="required_tools: [not_a_reviewed_tool]\n",
            )

            with self.assertRaises(SkillPackageError):
                load_skill_packages(Path(tmp))

    def test_host_and_reviewed_tools_are_accepted(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            _write_package(
                Path(tmp),
                "demo",
                manifest=(
                    "group: analysis\nrequired_tools: [list_task_instances, run_skill_script]\n"
                ),
            )

            package = load_skill_packages(Path(tmp))[0]

        self.assertEqual(
            package.manifest["required_tools"], ["list_task_instances", "run_skill_script"]
        )

    def test_legacy_ptc_tool_is_not_a_valid_requirement(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            _write_package(Path(tmp), "demo", manifest="required_tools: [run_analysis_script]\n")

            with self.assertRaises(SkillPackageError):
                load_skill_packages(Path(tmp))

    def test_basic_skill_may_require_gated_analysis_tools(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            _write_package(
                Path(tmp),
                "demo",
                manifest=(
                    "group: basic\nrequired_tools: [list_task_instances, run_skill_script]\n"
                ),
            )

            package = load_skill_packages(Path(tmp))[0]

        self.assertEqual(package.group, "basic")

    def test_invalid_group_and_version_are_rejected(self) -> None:
        cases = ("group: reporting\n", "version: 1.0\n")
        for manifest in cases:
            with self.subTest(manifest=manifest), tempfile.TemporaryDirectory() as tmp:
                _write_package(Path(tmp), "demo", manifest=manifest)

                with self.assertRaises(SkillPackageError):
                    load_skill_packages(Path(tmp))

    def test_duplicate_skill_names_are_rejected(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            _write_package(Path(tmp), "one", name="demo")
            _write_package(Path(tmp), "two", name="demo")

            with self.assertRaises(SkillPackageError):
                load_skill_packages(Path(tmp))

    def test_missing_skill_directory_is_rejected(self) -> None:
        with tempfile.TemporaryDirectory() as tmp, self.assertRaises(SkillPackageError):
            load_skill_packages(Path(tmp) / "missing")


class ResourceBoundaryTests(unittest.TestCase):
    def _package(self, root: Path):
        package_dir = _write_package(root, "demo")
        (package_dir / "references").mkdir()
        (package_dir / "references" / "notes.md").write_text("hello", encoding="utf-8")
        (package_dir / "scripts").mkdir()
        (package_dir / "scripts" / "run.py").write_text("print('x')", encoding="utf-8")
        (package_dir / "scripts" / "run.txt").write_text("nope", encoding="utf-8")
        return load_skill_packages(root)[0]

    def test_paths_outside_resource_directories_are_rejected(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            package = self._package(Path(tmp))

            for path in ("SKILL.md", "../SKILL.md", "references/../SKILL.md", "/etc/passwd"):
                with self.subTest(path=path), self.assertRaises(ValueError):
                    package.read_resource(path)

    def test_script_must_be_a_py_file_name(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            package = self._package(Path(tmp))

            for script in ("../run.py", "references/notes.md", "run.txt"):
                with self.subTest(script=script), self.assertRaises(ValueError):
                    package.script_source(script)

    def test_text_resources_are_read(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            package = self._package(Path(tmp))

            self.assertEqual(package.read_resource("references/notes.md"), "hello")
            self.assertEqual(package.script_source("run.py"), "print('x')")

    def test_oversized_resources_are_rejected(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            package_dir = _write_package(Path(tmp), "demo")
            (package_dir / "references").mkdir()
            (package_dir / "references" / "big.md").write_text("x" * 64_001, encoding="utf-8")
            package = load_skill_packages(Path(tmp))[0]

            with self.assertRaises(ValueError):
                package.read_resource("references/big.md")


if __name__ == "__main__":
    unittest.main()
