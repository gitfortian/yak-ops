"""Sandboxed analysis scripts: bounded output, UTC handling and argument guards."""

from __future__ import annotations

import contextlib
import io
import json
import runpy
import sys
import types
import unittest
from datetime import UTC, datetime, timedelta, timezone
from pathlib import Path

_SKILLS = Path(__file__).resolve().parent.parent / "yak_agent" / "skills" / "data-sync"
_OVERVIEW = _SKILLS / "overview" / "scripts"
_TROUBLESHOOTING = _SKILLS / "troubleshooting" / "scripts"
_SCHEDULE_TROUBLESHOOTING = (
    Path(__file__).resolve().parent.parent
    / "yak_agent"
    / "skills"
    / "schedule"
    / "troubleshooting"
    / "scripts"
)
_SCHEDULE_OVERVIEW = (
    Path(__file__).resolve().parent.parent
    / "yak_agent"
    / "skills"
    / "schedule"
    / "overview"
    / "scripts"
)
_MAX_OUTPUT_CHARS = 4096


def _utc(minutes_ago: int) -> str:
    moment = datetime.now(UTC) - timedelta(minutes=minutes_ago)
    return moment.strftime("%Y-%m-%d %H:%M:%S")


def _stub(instances=None, pages=None, logs=None):
    """Fake yak_agent_sdk: pages by status, downloads from a log map."""
    module = types.ModuleType("yak_agent_sdk")
    calls = {"list": [], "download": []}
    remaining = list(pages or [])

    def list_sync_instances(**kwargs):
        calls["list"].append(kwargs)
        if pages is not None:
            return remaining.pop(0) if remaining else {"totalList": []}
        status = kwargs.get("status")
        rows = [row for row in (instances or []) if status in (None, row.get("status"))]
        return {"totalList": rows, "total": len(rows)}

    def download_task_log(**kwargs):
        calls["download"].append(kwargs)
        return (logs or {}).get(kwargs.get("task_instance_id"), "")

    module.list_sync_instances = list_sync_instances
    module.download_task_log = download_task_log
    module.calls = calls
    return module


def _run(script, args, sdk):
    previous = sys.modules.get("yak_agent_sdk")
    sys.modules["yak_agent_sdk"] = sdk
    buffer = io.StringIO()
    try:
        with contextlib.redirect_stdout(buffer):
            try:
                runpy.run_path(str(script), init_globals={"ARGS": args})
            except SystemExit as ex:
                # The sandbox reports exit codes, it does not propagate them:
                # a script may stop early after printing a readable error.
                if ex.code not in (0, None):
                    raise
    finally:
        if previous is None:
            sys.modules.pop("yak_agent_sdk", None)
        else:
            sys.modules["yak_agent_sdk"] = previous
    return json.loads(buffer.getvalue())


class RankDurationsTests(unittest.TestCase):
    def test_ranks_finished_instances_and_counts_unfinished(self) -> None:
        start_a, end_a = _utc(180), _utc(60)
        sdk = _stub(
            instances=[
                {
                    "id": 1,
                    "taskName": "A",
                    "status": "SUCCESS",
                    "startTime": start_a,
                    "endTime": end_a,
                },
                {
                    "id": 2,
                    "taskName": "B",
                    "status": "SUCCESS",
                    "startTime": _utc(120),
                    "endTime": _utc(90),
                },
                {
                    "id": 3,
                    "taskName": "C",
                    "status": "SUCCESS",
                    "startTime": _utc(30),
                    "endTime": None,
                },
            ]
        )

        payload = _run(_OVERVIEW / "rank_durations.py", {"days": 7, "top": 5}, sdk)

        expected = int(
            (
                datetime.strptime(end_a, "%Y-%m-%d %H:%M:%S")
                - datetime.strptime(start_a, "%Y-%m-%d %H:%M:%S")
            ).total_seconds()
        )
        self.assertEqual([item["instanceId"] for item in payload["top"]], [1, 2])
        self.assertEqual(payload["top"][0]["durationSeconds"], expected)
        self.assertEqual(payload["top"][0]["duration"], "2h 0m 0s")
        self.assertEqual(payload["unfinished"], 1)
        self.assertEqual(payload["analyzed"], 2)
        self.assertLessEqual(len(json.dumps(payload, ensure_ascii=False)), _MAX_OUTPUT_CHARS)

    def test_excludes_instances_outside_the_window(self) -> None:
        sdk = _stub(
            instances=[
                {
                    "id": 1,
                    "taskName": "recent",
                    "status": "SUCCESS",
                    "startTime": _utc(120),
                    "endTime": _utc(60),
                },
                {
                    "id": 2,
                    "taskName": "old",
                    "status": "SUCCESS",
                    "startTime": _utc(60 * 24 * 10),
                    "endTime": _utc(60 * 24 * 10 - 5),
                },
            ]
        )

        payload = _run(_OVERVIEW / "rank_durations.py", {"days": 7}, sdk)

        self.assertEqual([item["instanceId"] for item in payload["top"]], [1])

    def test_keeps_paging_until_a_short_page(self) -> None:
        first = [
            {
                "id": i,
                "taskName": f"T{i}",
                "status": "SUCCESS",
                "startTime": _utc(120),
                "endTime": _utc(60),
            }
            for i in range(50)
        ]
        last = [
            {
                "id": 99,
                "taskName": "last",
                "status": "SUCCESS",
                "startTime": _utc(90),
                "endTime": _utc(60),
            }
        ]
        sdk = _stub(pages=[{"totalList": first}, {"totalList": last}])

        payload = _run(_OVERVIEW / "rank_durations.py", {"top": 1}, sdk)

        self.assertEqual(payload["analyzed"], 51)
        self.assertEqual(len(sdk.calls["list"]), 2)

    def test_output_stays_within_budget_with_long_names(self) -> None:
        rows = [
            {
                "id": i,
                "taskName": "任" * 300,
                "status": "SUCCESS",
                "startTime": _utc(120),
                "endTime": _utc(60),
            }
            for i in range(20)
        ]

        payload = _run(_OVERVIEW / "rank_durations.py", {"top": 20}, _stub(instances=rows))

        self.assertLessEqual(len(json.dumps(payload, ensure_ascii=False)), _MAX_OUTPUT_CHARS)
        self.assertTrue(payload["truncated"])


class ScanStuckTests(unittest.TestCase):
    def test_reports_only_instances_over_the_threshold(self) -> None:
        sdk = _stub(
            instances=[
                {
                    "id": 1,
                    "taskName": "stuck",
                    "status": "RUNNING_EXECUTION",
                    "startTime": _utc(180),
                    "endTime": None,
                },
                {
                    "id": 2,
                    "taskName": "fresh",
                    "status": "RUNNING_EXECUTION",
                    "startTime": _utc(10),
                    "endTime": None,
                },
                {
                    "id": 3,
                    "taskName": "paused",
                    "status": "NEED_FAULT_TOLERANCE",
                    "startTime": _utc(240),
                    "endTime": None,
                },
                {
                    "id": 4,
                    "taskName": "done",
                    "status": "RUNNING_EXECUTION",
                    "startTime": _utc(300),
                    "endTime": _utc(1),
                },
            ]
        )

        payload = _run(_TROUBLESHOOTING / "scan_stuck.py", {"minMinutes": 60}, sdk)

        self.assertEqual([item["instanceId"] for item in payload["stuck"]], [3, 1])
        self.assertEqual(payload["stuckCount"], 2)
        self.assertGreaterEqual(payload["stuck"][0]["elapsedMinutes"], 240)
        self.assertLessEqual(len(json.dumps(payload, ensure_ascii=False)), _MAX_OUTPUT_CHARS)

    def test_output_stays_within_budget(self) -> None:
        rows = [
            {
                "id": i,
                "taskName": "任" * 300,
                "status": "RUNNING_EXECUTION",
                "startTime": _utc(120),
                "endTime": None,
            }
            for i in range(50)
        ]

        payload = _run(_TROUBLESHOOTING / "scan_stuck.py", {"limit": 50}, _stub(instances=rows))

        self.assertLessEqual(len(json.dumps(payload, ensure_ascii=False)), _MAX_OUTPUT_CHARS)
        self.assertTrue(payload["truncated"])


class AggregateFailuresTests(unittest.TestCase):
    def _rows(self) -> list[dict]:
        return [
            {
                "id": 1,
                "taskName": "orders",
                "definitionId": "o",
                "status": "FAILURE",
                "startTime": _utc(60),
                "endTime": _utc(50),
            },
            {
                "id": 2,
                "taskName": "orders",
                "definitionId": "o",
                "status": "FAILURE",
                "startTime": _utc(120),
                "endTime": _utc(110),
            },
            {
                "id": 3,
                "taskName": "users",
                "definitionId": "u",
                "status": "FAILURE",
                "startTime": _utc(180),
                "endTime": _utc(170),
            },
        ]

    def test_groups_by_task_and_caps_groups(self) -> None:
        payload = _run(
            _OVERVIEW / "aggregate_failures.py",
            {"days": 7, "groupBy": "task", "top": 1},
            _stub(instances=self._rows()),
        )

        self.assertEqual(payload["analyzed"], 3)
        self.assertEqual(payload["groups"], [{"key": "orders", "count": 2}])
        self.assertTrue(payload["truncated"])
        self.assertNotIn("topCauses", payload)

    def test_classifies_a_sample_when_requested(self) -> None:
        sdk = _stub(
            instances=self._rows(),
            logs={
                1: "2026-11-24 01:00:00 ERROR Job failed\nCaused by: duplicate key value violates unique constraint",
                2: "2026-11-24 01:00:00 ERROR Caused by: connection refused",
                3: "2026-11-24 01:00:00 ERROR Caused by: duplicate entry",
            },
        )

        payload = _run(
            _OVERVIEW / "aggregate_failures.py",
            {"days": 7, "groupBy": "day", "classify": True},
            sdk,
        )

        self.assertEqual(payload["causeSample"], 3)
        causes = {item["cause"]: item["count"] for item in payload["topCauses"]}
        self.assertEqual(causes["唯一约束冲突"], 2)
        self.assertEqual(causes["连接失败/超时"], 1)
        self.assertLessEqual(len(json.dumps(payload, ensure_ascii=False)), _MAX_OUTPUT_CHARS)

    def test_rejects_unknown_group_by(self) -> None:
        sdk = _stub(instances=self._rows())

        payload = _run(_OVERVIEW / "aggregate_failures.py", {"groupBy": "week"}, sdk)

        self.assertIn("error", payload)
        self.assertEqual(sdk.calls["list"], [])


class SearchLogsTests(unittest.TestCase):
    def test_returns_line_numbers_and_truncates(self) -> None:
        long_line = "Caused by: " + "x" * 400
        sdk = _stub(
            logs={
                1: "INFO start\nERROR Caused by: duplicate key\nINFO end",
                2: f"INFO ok\n{long_line}",
            }
        )

        payload = _run(
            _TROUBLESHOOTING / "search_logs.py",
            {"instanceIds": [1, 2], "keyword": "caused by", "maxMatches": 5},
            sdk,
        )

        self.assertEqual(payload["totalMatches"], 2)
        self.assertEqual(
            payload["matches"][0],
            {"instanceId": 1, "line": 2, "text": "ERROR Caused by: duplicate key"},
        )
        self.assertLessEqual(len(payload["matches"][1]["text"]), 200)
        self.assertFalse(payload["truncated"])

    def test_caps_matches_and_marks_truncation(self) -> None:
        log = "\n".join(f"line {i} ERROR boom" for i in range(10))
        payload = _run(
            _TROUBLESHOOTING / "search_logs.py",
            {"instanceIds": "7,8", "keyword": "error", "maxMatches": 3},
            _stub(logs={7: log, 8: log}),
        )

        self.assertEqual(len(payload["matches"]), 3)
        self.assertEqual(payload["totalMatches"], 20)
        self.assertTrue(payload["truncated"])

    def test_requires_instance_ids_and_keyword(self) -> None:
        payload = _run(_TROUBLESHOOTING / "search_logs.py", {"keyword": ""}, _stub())

        self.assertIn("error", payload)

    def test_rejects_more_than_twenty_ids(self) -> None:
        payload = _run(
            _TROUBLESHOOTING / "search_logs.py",
            {"instanceIds": ",".join(str(i) for i in range(21)), "keyword": "error"},
            _stub(),
        )

        self.assertIn("error", payload)

    def test_output_stays_within_budget(self) -> None:
        log = "\n".join("x" * 300 for _ in range(100))

        payload = _run(
            _TROUBLESHOOTING / "search_logs.py",
            {"instanceIds": [1], "keyword": "x", "maxMatches": 100},
            _stub(logs={1: log}),
        )

        self.assertLessEqual(len(json.dumps(payload, ensure_ascii=False)), _MAX_OUTPUT_CHARS)
        self.assertTrue(payload["truncated"])


class ScheduleLogAnalysisTests(unittest.TestCase):
    def test_analyzes_failed_tasks_from_the_workflow(self) -> None:
        sdk = types.ModuleType("yak_agent_sdk")
        sdk.list_workflow_instance_tasks = lambda instance_id: {
            "workflowInstanceState": "FAILURE",
            "taskList": [
                {"id": 7, "name": "sync_orders", "state": "FAILURE"},
                {"id": 8, "name": "notify", "state": "SUCCESS"},
            ],
        }
        sdk.download_task_log = lambda task_instance_id: (
            "2026-11-27 17:40:12 INFO start\n"
            "Caused by: java.sql.SQLException: Duplicate entry '1' for key 'PRIMARY'\n"
        )

        payload = _run(
            _SCHEDULE_TROUBLESHOOTING / "analyze_task_log.py",
            {"workflowInstanceId": 1129},
            sdk,
        )

        self.assertEqual(payload["workflowState"], "FAILURE")
        self.assertEqual(payload["analyzed"], 1)
        self.assertEqual(payload["tasks"][0]["taskInstanceId"], 7)
        self.assertEqual(payload["tasks"][0]["rootCause"], "唯一约束冲突")
        self.assertEqual(payload["tasks"][0]["evidenceLine"], 2)


class WorkflowHealthTests(unittest.TestCase):
    def test_aggregates_counts_trend_stuck_and_top_failures(self) -> None:
        now = datetime.now(UTC)
        old = now - timedelta(days=2)

        def stamp(moment):
            return moment.strftime("%Y-%m-%d %H:%M:%S")

        sdk = types.ModuleType("yak_agent_sdk")
        sdk.list_workflow_instances = lambda page_no, page_size: {
            "total": 5,
            "totalList": [
                {
                    "id": 1,
                    "state": "SUCCESS",
                    "workflowDefinitionCode": 100,
                    "name": "orders_sync",
                    "startTime": stamp(old),
                    "endTime": stamp(old + timedelta(minutes=10)),
                },
                {
                    "id": 2,
                    "state": "FAILURE",
                    "workflowDefinitionCode": 100,
                    "name": "orders_sync",
                    "startTime": stamp(old),
                    "endTime": stamp(old + timedelta(minutes=1)),
                },
                {
                    "id": 3,
                    "state": "RUNNING_EXECUTION",
                    "workflowDefinitionCode": 200,
                    "name": "payments_sync",
                    "startTime": stamp(now - timedelta(minutes=120)),
                },
                {
                    "id": 4,
                    "state": "FAILURE",
                    "workflowDefinitionCode": 200,
                    "name": "payments_sync",
                    "startTime": stamp(now - timedelta(minutes=30)),
                    "endTime": stamp(now - timedelta(minutes=29)),
                },
                {
                    "id": 5,
                    "state": "SUCCESS",
                    "workflowDefinitionCode": 200,
                    "name": "payments_sync",
                    "startTime": stamp(now - timedelta(minutes=60)),
                    "endTime": stamp(now - timedelta(minutes=30)),
                },
            ],
        }
        sdk.list_workflows = lambda page_no, page_size: {
            "total": 2,
            "totalList": [
                {"code": 100, "name": "电商订单同步"},
                {"code": 200, "name": "支付流水同步"},
            ],
        }

        payload = _run(
            _SCHEDULE_OVERVIEW / "workflow_health.py",
            {"days": 7, "stuckMinutes": 60, "top": 5},
            sdk,
        )

        self.assertEqual(payload["counts"]["total"], 5)
        self.assertEqual(payload["counts"]["success"], 2)
        self.assertEqual(payload["counts"]["failure"], 2)
        self.assertEqual(payload["counts"]["running"], 1)
        self.assertEqual(payload["successRate"], 0.5)
        self.assertEqual(payload["stuckCount"], 1)
        self.assertEqual(payload["stuck"][0]["id"], 3)
        self.assertEqual(payload["topDurations"][0]["durationMinutes"], 30)
        self.assertEqual(payload["topFailures"][0]["code"], "100")
        self.assertEqual(payload["topFailures"][0]["workflow"], "电商订单同步")
        old_day = old.astimezone(timezone(timedelta(hours=8))).strftime("%Y-%m-%d")
        bucket = next(item for item in payload["trend"] if item["day"] == old_day)
        self.assertEqual(bucket["total"], 2)
        self.assertEqual(bucket["failure"], 1)
        self.assertEqual(bucket["success"], 1)


class ScriptInventoryTests(unittest.TestCase):
    expected = {
        "data-sync-overview": ("rank_durations.py", "aggregate_failures.py"),
        "data-sync-troubleshooting": (
            "analyze_failures.py",
            "scan_stuck.py",
            "search_logs.py",
        ),
        "schedule-overview": ("workflow_health.py",),
        "schedule-troubleshooting": ("analyze_task_log.py",),
    }

    def test_documented_scripts_exist_and_compile(self) -> None:
        from yak_agent.skill_packages import load_skill_packages

        packages = {package.name: package for package in load_skill_packages()}
        for skill, scripts in self.expected.items():
            package = packages[skill]
            for script in scripts:
                with self.subTest(skill=skill, script=script):
                    compile(package.script_source(script), script, "exec")

    def test_scripts_pass_the_sandbox_static_check(self) -> None:
        from yak_agent.ptc.sdk_gen import script_rejected
        from yak_agent.skill_packages import load_skill_packages

        packages = {package.name: package for package in load_skill_packages()}
        for skill, scripts in self.expected.items():
            for script in scripts:
                with self.subTest(skill=skill, script=script):
                    source = packages[skill].script_source(script)
                    self.assertIsNone(script_rejected(source))


if __name__ == "__main__":
    unittest.main()
