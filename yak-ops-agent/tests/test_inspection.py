"""Inspection script: per-task health metrics, scoring and deterministic findings."""

from __future__ import annotations

import contextlib
import io
import json
import runpy
import sys
import types
import unittest
from datetime import UTC, datetime, timedelta
from pathlib import Path

_SCRIPT = (
    Path(__file__).resolve().parent.parent
    / "yak_agent"
    / "skills"
    / "data-sync"
    / "inspection"
    / "scripts"
    / "task_health.py"
)
_MAX_OUTPUT_CHARS = 4096


def _times(minutes_ago: int, duration_seconds: int = 60) -> tuple[str, str]:
    start = datetime.now(UTC) - timedelta(minutes=minutes_ago)
    end = start + timedelta(seconds=duration_seconds)
    fmt = "%Y-%m-%d %H:%M:%S"
    return start.strftime(fmt), end.strftime(fmt)


def _row(
    task: str,
    status: str,
    minutes_ago: int,
    duration_seconds: int = 60,
    *,
    end_time: str | None = None,
) -> dict:
    start, end = _times(minutes_ago, duration_seconds)
    return {
        "id": minutes_ago,
        "definitionId": task,
        "taskName": f"task-{task}",
        "status": status,
        "startTime": start,
        "endTime": end_time if end_time is not None else end,
    }


def _stub(instances, total=None):
    rows = list(instances)
    module = types.ModuleType("yak_agent_sdk")

    def list_sync_instances(**kwargs):
        page_no = kwargs.get("page_no") or 1
        page_size = kwargs.get("page_size") or 50
        start = (page_no - 1) * page_size
        return {
            "totalList": rows[start : start + page_size],
            "total": total if total is not None else len(rows),
        }

    module.list_sync_instances = list_sync_instances
    return module


def _run(args, instances, total=None):
    module = _stub(instances, total=total)
    previous = sys.modules.get("yak_agent_sdk")
    sys.modules["yak_agent_sdk"] = module
    buffer = io.StringIO()
    try:
        with contextlib.redirect_stdout(buffer):
            try:
                runpy.run_path(str(_SCRIPT), init_globals={"ARGS": args})
            except SystemExit as ex:
                # The sandbox reports exit codes instead of propagating them.
                if ex.code not in (0, None):
                    raise
    finally:
        if previous is None:
            sys.modules.pop("yak_agent_sdk", None)
        else:
            sys.modules["yak_agent_sdk"] = previous
    return json.loads(buffer.getvalue())


def _task(payload: dict, task_code: str) -> dict:
    return next(item for item in payload["tasks"] if item["taskCode"] == task_code)


class HealthyTaskTests(unittest.TestCase):
    def test_all_success_scores_healthy(self) -> None:
        instances = [_row("1001", "SUCCESS", 120 + index * 10, 120) for index in range(5)]

        payload = _run({"days": 7}, instances)

        task = _task(payload, "1001")
        self.assertEqual(task["score"], 100)
        self.assertEqual(task["grade"], "healthy")
        self.assertEqual(task["findings"], [])
        self.assertEqual(task["failureRate"], 0.0)
        self.assertEqual(payload["summary"], {"healthy": 1, "watch": 0, "risk": 0})


class PaginationTests(unittest.TestCase):
    def test_reads_every_page(self) -> None:
        instances = [_row("1001", "SUCCESS", 120 + index, 60) for index in range(60)]

        payload = _run({"days": 7}, instances)

        self.assertEqual(_task(payload, "1001")["runs"], 60)
        self.assertEqual(payload["scanned"], 60)
        self.assertFalse(payload["truncated"])

    def test_total_beyond_the_fetched_rows_marks_truncated(self) -> None:
        instances = [_row("1001", "SUCCESS", 120 + index, 60) for index in range(60)]

        payload = _run({"days": 7}, instances, total=600)

        self.assertTrue(payload["truncated"])

    def test_limit_marks_truncated(self) -> None:
        instances = []
        for task in range(5):
            instances += [
                _row(str(1000 + task), "SUCCESS", 120 + task * 10 + index, 60) for index in range(2)
            ]

        payload = _run({"days": 7, "limit": 2}, instances)

        self.assertTrue(payload["truncated"])
        self.assertEqual(len(payload["tasks"]), 2)
        self.assertEqual(sum(payload["summary"].values()), 5)


class FailureTests(unittest.TestCase):
    def test_high_failure_rate_is_risk(self) -> None:
        instances = [_row("1001", "FAILURE", 120 + index * 10, 120) for index in range(4)]
        instances.append(_row("1001", "SUCCESS", 400, 120))

        task = _task(_run({"days": 7}, instances), "1001")

        self.assertEqual(task["failureRate"], 0.8)
        self.assertEqual(task["score"], 68)
        self.assertEqual(task["grade"], "risk")
        self.assertIn("FAILURE_RATE", task["findings"])

    def test_short_failures_are_flapping(self) -> None:
        instances = [_row("1001", "FAILURE", 120 + index * 10, 10) for index in range(4)]

        task = _task(_run({"days": 7}, instances), "1001")

        self.assertIn("FLAPPING", task["findings"])
        self.assertIn("NO_SUCCESS", task["findings"])
        self.assertLess(task["score"], 70)

    def test_a_single_failure_still_has_an_impact(self) -> None:
        instances = [_row("1001", "FAILURE", 120, 120)]
        instances += [_row("1001", "SUCCESS", 130 + index, 120) for index in range(39)]

        task = _task(_run({"days": 7}, instances), "1001")

        self.assertIn("FAILURE_RATE", task["findings"])
        self.assertEqual(task["score"], 99)


class StuckAndFreshnessTests(unittest.TestCase):
    def test_running_instance_without_end_is_stuck(self) -> None:
        instances = [_row("1001", "RUNNING_EXECUTION", 180, end_time="")]

        task = _task(_run({"days": 7}, instances), "1001")

        self.assertEqual(task["stuck"], 1)
        self.assertIn("STUCK", task["findings"])
        self.assertIn("NO_SUCCESS", task["findings"])
        self.assertEqual(task["score"], 70)

    def test_success_older_than_a_day_is_not_fresh(self) -> None:
        instances = [_row("1001", "SUCCESS", 30 * 60, 60)]

        task = _task(_run({"days": 7}, instances), "1001")

        self.assertIn("NO_SUCCESS", task["findings"])
        self.assertEqual(task["score"], 80)
        self.assertTrue(task["sample"])

    def test_task_with_only_baseline_runs_is_silent(self) -> None:
        baseline_start = _row("1001", "SUCCESS", 8 * 24 * 60, 60)

        payload = _run({"days": 7}, [baseline_start])

        task = _task(payload, "1001")
        self.assertEqual(task["runs"], 0)
        self.assertEqual(task["findings"], ["NO_RUNS"])
        self.assertEqual(task["score"], 60)


class BaselineTests(unittest.TestCase):
    def test_duration_regression_against_the_previous_window(self) -> None:
        instances = [_row("1001", "SUCCESS", 120 + index * 10, 200) for index in range(5)]
        instances += [_row("1001", "SUCCESS", 8 * 24 * 60 + index * 10, 60) for index in range(5)]

        task = _task(_run({"days": 7}, instances), "1001")

        self.assertEqual(task["p95Seconds"], 200)
        self.assertEqual(task["baselineP95Seconds"], 60)
        self.assertIn("DURATION_REGRESSION", task["findings"])
        self.assertEqual(task["score"], 85)

    def test_failure_rate_jump_against_the_previous_window(self) -> None:
        instances = [_row("1001", "FAILURE", 120, 120)] * 2
        instances += [_row("1001", "SUCCESS", 8 * 24 * 60 + index * 10, 60) for index in range(10)]

        task = _task(_run({"days": 7}, instances), "1001")

        self.assertEqual(task["baselineFailureRate"], 0.0)
        self.assertIn("FAILURE_RATE_UP", task["findings"])

    def test_percentiles_use_nearest_rank(self) -> None:
        instances = [
            _row("1001", "SUCCESS", 120 + index, duration)
            for index, duration in enumerate((10, 20, 30, 40))
        ]

        task = _task(_run({"days": 7}, instances), "1001")

        self.assertEqual(task["p50Seconds"], 20)
        self.assertEqual(task["p95Seconds"], 40)


class OutputBudgetTests(unittest.TestCase):
    def test_many_long_named_tasks_stay_within_the_budget(self) -> None:
        instances = []
        for task in range(30):
            for index in range(2):
                row = _row(str(1000 + task), "FAILURE", 120 + task * 10 + index, 10)
                row["taskName"] = "任" * 300
                instances.append(row)

        payload = _run({"days": 7, "limit": 30}, instances)

        self.assertLessEqual(len(json.dumps(payload, ensure_ascii=False)), _MAX_OUTPUT_CHARS)
        self.assertTrue(payload["truncated"])
        self.assertEqual(payload["summary"]["risk"], 30)


class ArgumentTests(unittest.TestCase):
    def test_invalid_task_code_returns_an_error(self) -> None:
        payload = _run({"taskCode": "abc"}, [])

        self.assertIn("taskCode", payload["error"])


class ScriptInventoryTests(unittest.TestCase):
    def test_inspection_script_compiles_and_passes_the_static_check(self) -> None:
        from yak_agent.skill_packages import load_skill_packages

        packages = {package.name: package for package in load_skill_packages()}
        source = packages["data-sync-inspection"].script_source("task_health.py")

        # Import after the tool registry is loaded: `tools.registry` and
        # `ptc.runner` import each other through the package `__init__`.
        from yak_agent.ptc.sdk_gen import script_rejected

        compile(source, "task_health.py", "exec")
        self.assertIsNone(script_rejected(source))


if __name__ == "__main__":
    unittest.main()
