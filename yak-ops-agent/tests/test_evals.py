"""Golden cases: definitions, validation, trace scoring and static tool support."""

from __future__ import annotations

import json
import tempfile
import unittest
from pathlib import Path

from yak_agent.config import Settings
from yak_agent.evals import (
    GoldenCase,
    GoldenCaseError,
    dump_results,
    evaluate_trace,
    load_golden_cases,
    summarize,
    validate_golden_cases,
)
from yak_agent.tools.builder import build_tool_surface
from yak_agent.workspace import SessionWorkspace
from yak_agent.yak_client import YakAuth

_BASE = {
    "llm_base_url": "http://llm.example",
    "llm_api_key": "eval-key",
    "llm_model": "eval-model",
    "yak_ops_base_url": "http://yak.example",
    "yak_ops_token": "eval-token",
    "llm_context_size": 128000,
}


def _case(**overrides) -> GoldenCase:
    values = {
        "id": "T1",
        "question": "现在项目同步情况怎么样？",
        "profile": "data-sync",
        "expect_all": ("list_sync_instances",),
        "expect_any": ("get_sync_overview",),
        "forbid": ("reset_tools",),
        "require_group": None,
        "answer_any": (),
        "max_result_chars": 8192,
        "source": "test",
    }
    values.update(overrides)
    return GoldenCase(**values)


class LoadTests(unittest.TestCase):
    def test_shipped_cases_load_and_validate(self) -> None:
        cases = load_golden_cases()

        self.assertGreaterEqual(len(cases), 20)
        self.assertEqual(len({case.id for case in cases}), len(cases))
        validate_golden_cases(cases)

    def test_static_surface_supports_every_case(self) -> None:
        surfaces = {}
        with tempfile.TemporaryDirectory() as tmp:
            workspace = SessionWorkspace(Path(tmp) / "workspace")
            for case in load_golden_cases():
                with self.subTest(case=case.id):
                    surface = surfaces.get(case.profile)
                    if surface is None:
                        surface = build_tool_surface(
                            Settings(**_BASE, profile=case.profile),
                            auth=YakAuth(base_url="http://yak.example", token="eval-token"),
                            workspace=workspace if case.profile == "planning" else None,
                            project_code=1,
                        )
                        surfaces[case.profile] = surface
                    names = {tool.name for tool in surface.all_tools()}
                    missing = (set(case.expect_all) | set(case.expect_any)) - names
                    self.assertEqual(missing, set(), f"{case.id} missing {missing}")
                    if case.require_group:
                        self.assertIn(case.require_group, {group.name for group in surface.groups})


class ValidationTests(unittest.TestCase):
    def test_unknown_tool_is_rejected(self) -> None:
        with self.assertRaises(GoldenCaseError) as ctx:
            validate_golden_cases([_case(expect_all=("no_such_tool",))])
        self.assertIn("unknown tools", str(ctx.exception))

    def test_unknown_profile_is_rejected(self) -> None:
        with self.assertRaises(GoldenCaseError):
            validate_golden_cases([_case(profile="unknown")])

    def test_unknown_group_is_rejected(self) -> None:
        with self.assertRaises(GoldenCaseError):
            validate_golden_cases([_case(require_group="change")])


class EvaluateTests(unittest.TestCase):
    def test_pass_requires_expected_and_avoids_forbidden(self) -> None:
        result = evaluate_trace(
            _case(require_group="analysis"),
            tools=["list_sync_instances", "get_sync_overview", "run_skill_script"],
            attempted_tools=["list_sync_instances", "get_sync_overview", "run_skill_script"],
            result_chars=[200, 1200],
            activated_groups=["analysis"],
            reset_output="analysis=True",
            answer="实例 9001 失败",
        )

        self.assertTrue(result.passed, result.reasons)

    def test_forbidden_attempt_fails_even_when_execution_is_blocked(self) -> None:
        result = evaluate_trace(
            _case(),
            tools=["list_sync_instances"],
            attempted_tools=["list_sync_instances", "reset_tools"],
        )

        self.assertFalse(result.passed)
        self.assertIn("forbidden", " ".join(result.reasons))

    def test_missing_expected_tools_fail(self) -> None:
        result = evaluate_trace(_case(), tools=["get_sync_overview"])

        self.assertFalse(result.passed)
        self.assertIn("missing required tools", " ".join(result.reasons))

    def test_missing_group_fails(self) -> None:
        result = evaluate_trace(_case(require_group="analysis"), tools=["list_sync_instances"])

        self.assertIn("group 'analysis' was not activated", result.reasons)

    def test_deactivating_output_does_not_count_as_activation(self) -> None:
        result = evaluate_trace(
            _case(require_group="analysis"),
            tools=["list_sync_instances", "get_sync_overview"],
            reset_output="analysis=False",
        )

        self.assertFalse(result.group_activated)
        self.assertIn("group 'analysis' was not activated", result.reasons)

    def test_large_result_fails(self) -> None:
        result = evaluate_trace(
            _case(max_result_chars=1000),
            tools=["list_sync_instances", "get_sync_overview"],
            result_chars=[2000],
        )

        self.assertFalse(result.passed)
        self.assertIn("exceed", " ".join(result.reasons))

    def test_tool_errors_fail_only_when_requested(self) -> None:
        strict = evaluate_trace(
            _case(fail_on_tool_error=True),
            tools=["list_sync_instances", "get_sync_overview"],
            tool_errors=["save_model_design: invalid design"],
        )
        lenient = evaluate_trace(
            _case(),
            tools=["list_sync_instances", "get_sync_overview"],
            tool_errors=["save_model_design: invalid design"],
        )

        self.assertFalse(strict.passed)
        self.assertIn("tool call(s) failed", " ".join(strict.reasons))
        self.assertTrue(lenient.passed)

    def test_required_tool_success(self) -> None:
        case = _case(require_tool_success=("save_model_design",))
        missing = evaluate_trace(case, tools=["list_sync_instances"], succeeded_tools=[])
        passed = evaluate_trace(
            case,
            tools=["list_sync_instances", "get_sync_overview", "save_model_design"],
            succeeded_tools=["save_model_design"],
        )

        self.assertFalse(missing.passed)
        self.assertIn("did not succeed", " ".join(missing.reasons))
        self.assertTrue(passed.passed, passed.reasons)

    def test_analysis_tool_results_have_their_own_budget(self) -> None:
        result = evaluate_trace(
            _case(max_result_chars=1000),
            tools=["list_sync_instances", "run_skill_script"],
            result_chars=[2000, 2000],
            result_tools=["list_sync_instances", "run_skill_script"],
            analysis_tools={"run_skill_script"},
        )

        self.assertFalse(result.passed)
        self.assertEqual(result.large_results, 1)
        self.assertEqual(result.analysis_large_results, 1)
        self.assertEqual(result.large_tools, ["list_sync_instances"])

    def test_answer_keywords(self) -> None:
        failing = evaluate_trace(
            _case(answer_any=("Caused by",)), tools=["list_sync_instances", "get_sync_overview"]
        )
        passing = evaluate_trace(
            _case(answer_any=("Caused by",)),
            tools=["list_sync_instances", "get_sync_overview"],
            answer="日志显示 Caused by: duplicate key",
        )

        self.assertFalse(failing.passed)
        self.assertTrue(passing.passed, passing.reasons)

    def test_summary_counts_analysis_activation(self) -> None:
        passing = evaluate_trace(
            _case(require_group="analysis"),
            tools=["list_sync_instances", "get_sync_overview"],
            reset_output="analysis=True",
        )
        failing = evaluate_trace(_case(id="T2", require_group="analysis"), tools=[])

        summary = summarize([passing, failing])

        self.assertEqual(summary["total"], 2)
        self.assertEqual(summary["passed"], 1)
        self.assertEqual(summary["analysisCases"], 2)
        self.assertEqual(summary["analysisActivated"], 1)


class DumpTests(unittest.TestCase):
    def test_results_are_written_as_json(self) -> None:
        result = evaluate_trace(_case(), tools=["list_sync_instances", "get_sync_overview"])
        with tempfile.TemporaryDirectory() as tmp:
            path = Path(tmp) / "results.json"
            dump_results([result], path)

            payload = json.loads(path.read_text(encoding="utf-8"))

        self.assertEqual(payload["summary"]["total"], 1)
        self.assertEqual(payload["cases"][0]["id"], "T1")


if __name__ == "__main__":
    unittest.main()
