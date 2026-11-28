"""Cross-domain inspection: data-sync and workflow health metrics and findings."""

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
    / "platform"
    / "inspection"
    / "scripts"
    / "project_health.py"
)
_MAX_OUTPUT_CHARS = 4096


def _times(minutes_ago: int, duration_seconds: int = 60) -> tuple[str, str]:
    start = datetime.now(UTC) - timedelta(minutes=minutes_ago)
    end = start + timedelta(seconds=duration_seconds)
    fmt = "%Y-%m-%d %H:%M:%S"
    return start.strftime(fmt), end.strftime(fmt)


def _sync_row(
    task: str,
    status: str,
    minutes_ago: int,
    duration_seconds: int = 60,
    *,
    end_time: str | None = None,
    workflow_instance_id: int = 0,
) -> dict:
    start, end = _times(minutes_ago, duration_seconds)
    return {
        "id": minutes_ago,
        "definitionId": task,
        "taskName": f"task-{task}",
        "status": status,
        "startTime": start,
        "endTime": end_time if end_time is not None else end,
        "workflowInstanceId": workflow_instance_id,
    }


def _workflow_row(
    code: str,
    state: str,
    minutes_ago: int,
    duration_seconds: int = 60,
    *,
    run_times: int = 1,
    end_time: str | None = None,
    instance_id: int | None = None,
) -> dict:
    start, end = _times(minutes_ago, duration_seconds)
    return {
        "id": instance_id if instance_id is not None else minutes_ago,
        "workflowDefinitionCode": code,
        "name": f"wf-{code}",
        "state": state,
        "startTime": start,
        "endTime": end_time if end_time is not None else end,
        "runTimes": run_times,
    }


def _paginate(rows, kwargs):
    page_no = kwargs.get("page_no") or 1
    page_size = kwargs.get("page_size") or 50
    start = (page_no - 1) * page_size
    return rows[start : start + page_size]


def _stub(sync=(), workflows=(), definitions=(), sync_tasks=()):
    sync_rows = list(sync)
    workflow_rows = list(workflows)
    definition_rows = list(definitions)
    sync_task_rows = list(sync_tasks)
    module = types.ModuleType("yak_agent_sdk")

    def list_sync_instances(**kwargs):
        return {
            "totalList": _paginate(sync_rows, kwargs),
            "total": len(sync_rows),
        }

    def list_sync_tasks(**kwargs):
        return {
            "totalList": _paginate(sync_task_rows, kwargs),
            "total": len(sync_task_rows),
        }

    def list_workflow_instances(**kwargs):
        return {
            "totalList": _paginate(workflow_rows, kwargs),
            "total": len(workflow_rows),
        }

    def list_workflows(**kwargs):
        return {"totalList": _paginate(definition_rows, kwargs), "total": len(definition_rows)}

    module.list_sync_instances = list_sync_instances
    module.list_sync_tasks = list_sync_tasks
    module.list_workflow_instances = list_workflow_instances
    module.list_workflows = list_workflows
    return module


def _run(args, sync=(), workflows=(), definitions=(), sync_tasks=()):
    module = _stub(sync, workflows, definitions, sync_tasks)
    previous = sys.modules.get("yak_agent_sdk")
    sys.modules["yak_agent_sdk"] = module
    buffer = io.StringIO()
    try:
        with contextlib.redirect_stdout(buffer):
            try:
                runpy.run_path(str(_SCRIPT), init_globals={"ARGS": args})
            except SystemExit as ex:
                if ex.code not in (0, None):
                    raise
    finally:
        if previous is None:
            sys.modules.pop("yak_agent_sdk", None)
        else:
            sys.modules["yak_agent_sdk"] = previous
    return json.loads(buffer.getvalue())


def _item(payload: dict, domain: str, object_id: str) -> dict:
    return next(
        item
        for item in payload["items"]
        if item["domain"] == domain and item["objectId"] == object_id
    )


class HealthyDomainTests(unittest.TestCase):
    def test_both_domains_are_healthy(self) -> None:
        sync = [_sync_row("1001", "SUCCESS", 120 + index * 10, 120) for index in range(5)]
        workflows = [_workflow_row("2001", "SUCCESS", 130 + index * 10, 120) for index in range(5)]
        definitions = [{"code": "2001", "name": "日终调度"}]

        payload = _run({"days": 7}, sync=sync, workflows=workflows, definitions=definitions)

        self.assertEqual(payload["summary"]["dataSync"], {"healthy": 1, "watch": 0, "risk": 0})
        self.assertEqual(payload["summary"]["schedule"], {"healthy": 1, "watch": 0, "risk": 0})
        self.assertEqual(payload["summary"]["total"], {"healthy": 2, "watch": 0, "risk": 0})
        workflow_item = _item(payload, "schedule", "2001")
        self.assertEqual(workflow_item["name"], "日终调度")
        self.assertEqual(workflow_item["score"], 100)
        self.assertEqual(
            payload["coverage"],
            {
                "dataSync": {"scanned": 5, "complete": True},
                "schedule": {"scanned": 5, "complete": True},
            },
        )
        self.assertFalse(payload["overlapRisk"])
        self.assertFalse(payload["itemsTruncated"])

    def test_items_inherit_the_workflow_definition_owner(self) -> None:
        sync = [_sync_row("1001", "SUCCESS", 120, 120)]
        workflows = [_workflow_row("2001", "SUCCESS", 130, 120)]
        definitions = [{"code": "2001", "name": "日终调度", "userName": "alice"}]
        sync_tasks = [{"id": "1001", "workflowCode": "2001"}]

        payload = _run(
            {"days": 7},
            sync=sync,
            workflows=workflows,
            definitions=definitions,
            sync_tasks=sync_tasks,
        )

        self.assertEqual(_item(payload, "data-sync", "1001")["owner"], "alice")
        self.assertEqual(_item(payload, "schedule", "2001")["owner"], "alice")


class SyncDomainTests(unittest.TestCase):
    def test_high_failure_rate_is_risk(self) -> None:
        sync = [_sync_row("1001", "FAILURE", 120 + index * 10, 120) for index in range(4)]
        sync.append(_sync_row("1001", "SUCCESS", 400, 120))

        item = _item(_run({"days": 7}, sync=sync), "data-sync", "1001")

        self.assertEqual(item["failureRate"], 0.8)
        self.assertEqual(item["score"], 68)
        self.assertIn("FAILURE_RATE", item["findings"])

    def test_running_instance_without_end_is_stuck(self) -> None:
        sync = [_sync_row("1001", "RUNNING_EXECUTION", 180, end_time="")]

        item = _item(_run({"days": 7}, sync=sync), "data-sync", "1001")

        self.assertEqual(item["stuck"], 1)
        self.assertIn("STUCK", item["findings"])
        self.assertEqual(item["score"], 70)


class WorkflowDomainTests(unittest.TestCase):
    def test_retry_heavy_workflow_is_flagged(self) -> None:
        workflows = [
            _workflow_row("2001", "FAILURE", 120 + index * 10, 120, run_times=3)
            for index in range(3)
        ]
        workflows.append(_workflow_row("2001", "SUCCESS", 400, 120))

        item = _item(_run({"days": 7}, workflows=workflows), "schedule", "2001")

        self.assertEqual(item["retries"], 3)
        self.assertIn("RETRY_HEAVY", item["findings"])
        self.assertIn("FAILURE_RATE", item["findings"])
        self.assertLess(item["score"], 70)

    def test_stuck_workflow_without_end(self) -> None:
        workflows = [_workflow_row("2001", "RUNNING_EXECUTION", 180, end_time="")]

        item = _item(_run({"days": 7}, workflows=workflows), "schedule", "2001")

        self.assertEqual(item["stuck"], 1)
        self.assertIn("STUCK", item["findings"])
        self.assertEqual(item["score"], 70)

    def test_duration_regression_against_the_previous_window(self) -> None:
        workflows = [_workflow_row("2001", "SUCCESS", 120 + index * 10, 200) for index in range(5)]
        workflows += [
            _workflow_row("2001", "SUCCESS", 8 * 24 * 60 + index * 10, 60) for index in range(5)
        ]

        item = _item(_run({"days": 7}, workflows=workflows), "schedule", "2001")

        self.assertEqual(item["p95Seconds"], 200)
        self.assertEqual(item["baselineP95Seconds"], 60)
        self.assertIn("DURATION_REGRESSION", item["findings"])
        self.assertEqual(item["score"], 85)

    def test_workflow_that_only_ran_in_the_baseline_is_silent(self) -> None:
        workflows = [_workflow_row("2001", "SUCCESS", 8 * 24 * 60, 60)]

        item = _item(_run({"days": 7}, workflows=workflows), "schedule", "2001")

        self.assertEqual(item["runs"], 0)
        self.assertEqual(item["findings"], ["NO_RUNS"])

    def test_data_sync_workflows_are_not_counted_twice(self) -> None:
        sync = [_sync_row("1001", "SUCCESS", 120, 120, workflow_instance_id=500)]
        workflows = [
            _workflow_row("2001", "FAILURE", 130, 120, instance_id=500),
            _workflow_row("2002", "SUCCESS", 140, 120, instance_id=600),
        ]

        payload = _run({"days": 7}, sync=sync, workflows=workflows)

        schedule_items = [item for item in payload["items"] if item["domain"] == "schedule"]
        self.assertEqual([item["objectId"] for item in schedule_items], ["2002"])
        self.assertEqual(payload["summary"]["schedule"], {"healthy": 1, "watch": 0, "risk": 0})
        self.assertEqual(payload["summary"]["dataSync"], {"healthy": 1, "watch": 0, "risk": 0})
        self.assertEqual(payload["summary"]["total"], {"healthy": 2, "watch": 0, "risk": 0})


class PaginationAndBudgetTests(unittest.TestCase):
    def test_reads_every_page(self) -> None:
        workflows = [_workflow_row("2001", "SUCCESS", 120 + index, 60) for index in range(60)]

        payload = _run({"days": 7}, workflows=workflows)

        self.assertEqual(payload["scanned"]["schedule"], 60)
        self.assertFalse(payload["truncated"])

    def test_scan_cap_marks_truncated(self) -> None:
        workflows = [_workflow_row("2001", "SUCCESS", 120 + index, 60) for index in range(520)]

        payload = _run({"days": 7, "maxInstances": 500}, workflows=workflows)

        self.assertEqual(payload["scanned"]["schedule"], 500)
        self.assertTrue(payload["truncated"])
        self.assertFalse(payload["coverage"]["schedule"]["complete"])
        self.assertTrue(payload["coverage"]["dataSync"]["complete"])
        self.assertFalse(payload["overlapRisk"])

    def test_incomplete_sync_scan_flags_overlap_risk(self) -> None:
        sync = [_sync_row("1001", "SUCCESS", 120 + index, 60) for index in range(520)]

        payload = _run({"days": 7, "maxInstances": 500}, sync=sync)

        self.assertEqual(payload["coverage"]["dataSync"], {"scanned": 500, "complete": False})
        self.assertTrue(payload["overlapRisk"])

    def test_limit_and_output_budget(self) -> None:
        sync = []
        workflows = []
        for index in range(20):
            sync += [
                _sync_row(str(1000 + index), "FAILURE", 120 + index * 10 + pos, 10)
                for pos in range(2)
            ]
            row = _workflow_row(str(2000 + index), "FAILURE", 130 + index * 10, 10)
            row["name"] = "任" * 300
            workflows.append(row)

        payload = _run({"days": 7, "limit": 5}, sync=sync, workflows=workflows)

        self.assertTrue(payload["truncated"])
        self.assertEqual(len(payload["items"]), 5)
        self.assertLessEqual(len(json.dumps(payload, ensure_ascii=False)), _MAX_OUTPUT_CHARS)
        self.assertEqual(payload["summary"]["total"]["risk"], 40)


class ScriptInventoryTests(unittest.TestCase):
    def test_inspection_script_compiles_and_passes_the_static_check(self) -> None:
        from yak_agent.skill_packages import load_skill_packages

        packages = {package.name: package for package in load_skill_packages()}
        source = packages["project-inspection"].script_source("project_health.py")

        # Import after the tool registry is loaded: `tools.registry` and
        # `ptc.runner` import each other through the package `__init__`.
        from yak_agent.ptc.sdk_gen import script_rejected

        compile(source, "project_health.py", "exec")
        self.assertIsNone(script_rejected(source))


if __name__ == "__main__":
    unittest.main()
