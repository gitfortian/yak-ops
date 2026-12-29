"""Deterministic inspection: runner, dedupe report, artifacts and retention."""

from __future__ import annotations

import json
import tempfile
import unittest
from datetime import UTC, datetime
from pathlib import Path
from unittest.mock import patch

from yak_agent import inspection


def _item(
    domain: str = "data-sync",
    object_id: str = "1001",
    *,
    grade: str = "risk",
    findings: tuple[str, ...] = ("FAILURE_RATE",),
    score: int = 50,
) -> dict:
    return {
        "domain": domain,
        "objectId": object_id,
        "name": f"{domain}-{object_id}",
        "grade": grade,
        "score": score,
        "findings": list(findings),
        "runs": 4,
        "failureRate": 0.5,
        "p95Seconds": 120,
        "stuck": 1,
        "retries": 0,
        "lastSuccess": None,
    }


def _result(items=None, *, coverage=None, items_truncated=False, overlap=False) -> dict:
    return {
        "windowDays": 7,
        "since": "2026-11-20 00:00:00",
        "baselineSince": "2026-11-13 00:00:00",
        "coverage": coverage
        or {
            "dataSync": {"scanned": 10, "complete": True},
            "schedule": {"scanned": 10, "complete": True},
        },
        "overlapRisk": overlap,
        "itemsTruncated": items_truncated,
        "items": items or [],
    }


class BuildReportTests(unittest.TestCase):
    def _now(self) -> datetime:
        return datetime(2026, 11, 28, 8, 0, tzinfo=UTC)

    def test_new_findings_are_reported_with_severity(self) -> None:
        report, state = inspection.build_report(_result([_item()]), {}, now=self._now())

        self.assertEqual(report["summary"], {"new": 1, "ongoing": 0, "resolved": 0, "unknown": 0})
        self.assertEqual(report["new"][0]["severity"], "high")
        self.assertEqual(report["new"][0]["finding"], "FAILURE_RATE")
        self.assertIn("data-sync:1001:FAILURE_RATE", state)

    def test_ongoing_keeps_first_seen(self) -> None:
        _, state = inspection.build_report(_result([_item()]), {}, now=self._now())
        later = datetime(2026, 11, 29, 8, 0, tzinfo=UTC)

        report, _ = inspection.build_report(_result([_item()]), state, now=later)

        self.assertEqual(report["summary"]["ongoing"], 1)
        self.assertEqual(report["ongoing"][0]["firstSeen"], "2026-11-28T08:00:00+00:00")

    def test_ongoing_preserves_the_last_alert_time(self) -> None:
        _, state = inspection.build_report(_result([_item()]), {}, now=self._now())
        key = "data-sync:1001:FAILURE_RATE"
        state[key]["lastAlertedAt"] = "2026-11-28T07:00:00+00:00"
        later = datetime(2026, 11, 29, 8, 0, tzinfo=UTC)

        report, _ = inspection.build_report(_result([_item()]), state, now=later)

        self.assertEqual(report["ongoing"][0]["lastAlertedAt"], "2026-11-28T07:00:00+00:00")

    def test_missing_finding_is_resolved_when_the_domain_is_complete(self) -> None:
        _, state = inspection.build_report(_result([_item()]), {}, now=self._now())

        report, new_state = inspection.build_report(_result([]), state, now=self._now())

        self.assertEqual(report["summary"]["resolved"], 1)
        self.assertEqual(report["resolved"][0]["status"], "resolved")
        self.assertEqual(new_state, {})

    def test_incomplete_coverage_keeps_the_finding_unknown(self) -> None:
        _, state = inspection.build_report(_result([_item()]), {}, now=self._now())
        incomplete = _result(
            [],
            coverage={
                "dataSync": {"scanned": 500, "complete": False},
                "schedule": {"scanned": 10, "complete": True},
            },
        )

        report, new_state = inspection.build_report(incomplete, state, now=self._now())

        self.assertEqual(report["summary"]["unknown"], 1)
        self.assertEqual(report["summary"]["resolved"], 0)
        self.assertIn("data-sync:1001:FAILURE_RATE", new_state)

    def test_truncated_items_block_all_resolutions(self) -> None:
        _, state = inspection.build_report(_result([_item()]), {}, now=self._now())

        report, _ = inspection.build_report(
            _result([], items_truncated=True), state, now=self._now()
        )

        self.assertEqual(report["summary"]["resolved"], 0)
        self.assertEqual(report["summary"]["unknown"], 1)

    def test_watch_findings_are_medium(self) -> None:
        report, _ = inspection.build_report(
            _result([_item(grade="watch", score=80)]), {}, now=self._now()
        )

        self.assertEqual(report["new"][0]["severity"], "medium")

    def test_quality_and_service_evidence_keeps_domain_details(self) -> None:
        quality = _item(
            "data-quality",
            "quality-overview",
            grade="watch",
            findings=("QUALITY_CHECK_FAILED",),
            score=85,
        )
        quality.update({"problemTables": 1, "activeExecutions": 2})
        service = _item(
            "data-service",
            "data-service-overview",
            grade="watch",
            findings=("API_UNREAD_ALERTS",),
            score=85,
        )
        service.update({"apiTotal": 2, "runningApis": 2, "stoppedApis": 0, "unreadAlerts": 3})

        report, state = inspection.build_report(_result([quality, service]), {}, now=self._now())

        self.assertIn("data-quality:quality-overview:QUALITY_CHECK_FAILED", state)
        self.assertIn("data-service:data-service-overview:API_UNREAD_ALERTS", state)
        self.assertEqual(report["new"][0]["evidence"]["problemTables"], 1)
        self.assertEqual(report["new"][1]["evidence"]["unreadAlerts"], 3)
        markdown = inspection.render_markdown(report)
        self.assertIn("问题表 1", markdown)
        self.assertIn("未读告警 3", markdown)
        self.assertIn("API 2", markdown)

    def test_quality_finding_resolves_when_its_coverage_is_complete(self) -> None:
        quality = _item(
            "data-quality",
            "quality-overview",
            grade="risk",
            findings=("QUALITY_CHECK_FAILED",),
            score=60,
        )
        _, state = inspection.build_report(_result([quality]), {}, now=self._now())
        next_result = _result(
            [],
            coverage={
                "dataSync": {"scanned": 10, "complete": True},
                "schedule": {"scanned": 10, "complete": True},
                "dataQuality": {"scanned": 1, "complete": True},
            },
        )

        report, new_state = inspection.build_report(next_result, state, now=self._now())

        self.assertEqual(report["summary"]["resolved"], 1)
        self.assertEqual(new_state, {})


class RenderTests(unittest.TestCase):
    def test_markdown_contains_sections_and_warnings(self) -> None:
        result = _result([_item()], overlap=True, items_truncated=True)
        report, _ = inspection.build_report(result, {}, now=datetime(2026, 11, 28, tzinfo=UTC))

        markdown = inspection.render_markdown(report)

        self.assertIn("# 巡检报告", markdown)
        self.assertIn("新增异常", markdown)
        self.assertIn("已恢复", markdown)
        self.assertIn("同步扫描不完整", markdown)
        self.assertIn("不对缺失项判定已恢复", markdown)
        self.assertIn("data-sync-1001", markdown)


class RunnerTests(unittest.TestCase):
    def test_successful_run_parses_json_and_audits(self) -> None:
        payload = _result([_item()])
        completed = {
            "stdout": json.dumps(payload),
            "stderr": "",
            "exitCode": 0,
            "durationMs": 5,
            "backend": "cocoon",
        }
        with (
            patch.object(inspection.ptc_runner, "cocoon_available", return_value=True),
            patch.object(inspection.ptc_runner, "run_analysis", return_value=completed) as run,
            patch.object(inspection, "record_tool_call") as audit,
        ):
            result = inspection.run_inspection(auth=None, project_code=1, days=7)

        self.assertEqual(result["windowDays"], 7)
        self.assertIn("ARGS =", run.call_args.args[0])
        self.assertTrue(audit.call_args.args[2])

    def test_missing_sandbox_is_unavailable(self) -> None:
        with patch.object(inspection.ptc_runner, "cocoon_available", return_value=False):
            with self.assertRaises(inspection.InspectionUnavailable):
                inspection.run_inspection(auth=None, project_code=1)

    def test_nonzero_exit_is_failed_and_audited(self) -> None:
        failed = {"stdout": "", "stderr": "boom", "exitCode": 1, "durationMs": 5}
        with (
            patch.object(inspection.ptc_runner, "cocoon_available", return_value=True),
            patch.object(inspection.ptc_runner, "run_analysis", return_value=failed),
            patch.object(inspection, "record_tool_call") as audit,
        ):
            with self.assertRaises(inspection.InspectionFailed):
                inspection.run_inspection(auth=None, project_code=1)

        self.assertFalse(audit.call_args.args[2])

    def test_invalid_json_is_failed(self) -> None:
        completed = {"stdout": "not json", "stderr": "", "exitCode": 0, "durationMs": 5}
        with (
            patch.object(inspection.ptc_runner, "cocoon_available", return_value=True),
            patch.object(inspection.ptc_runner, "run_analysis", return_value=completed),
            patch.object(inspection, "record_tool_call"),
        ):
            with self.assertRaises(inspection.InspectionFailed):
                inspection.run_inspection(auth=None, project_code=1)


class ArtifactTests(unittest.TestCase):
    def test_run_and_report_wires_state_and_artifacts(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            with patch.object(inspection, "run_inspection", return_value=_result([_item()])):
                _, report, paths = inspection.run_and_report(
                    auth=None, project_code=1, report_dir=Path(tmp)
                )

            self.assertEqual(report["summary"]["new"], 1)
            self.assertTrue(Path(paths["json"]).exists())
            stored = json.loads(Path(paths["json"]).read_text(encoding="utf-8"))
            self.assertEqual(stored["report"]["summary"]["new"], 1)

    def test_write_report_creates_json_markdown_and_state(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            result = _result([_item()])
            report, state = inspection.build_report(result, {})
            paths = inspection.write_report(result, report, state, Path(tmp), project_code=1)

            self.assertTrue(Path(paths["json"]).exists())
            self.assertTrue(Path(paths["markdown"]).exists())
            self.assertTrue(Path(paths["state"]).exists())
            state_data = json.loads(Path(paths["state"]).read_text(encoding="utf-8"))
            self.assertIn("data-sync:1001:FAILURE_RATE", state_data["findings"])

    def test_retention_keeps_the_latest_reports(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            directory = Path(tmp)
            for index in range(95):
                (directory / f"inspection-20260101T000{index:03d}Z.json").write_text("{}")
                (directory / f"inspection-20260101T000{index:03d}Z.md").write_text("")

            inspection._prune_reports(directory, keep=90)

            self.assertEqual(len(list(directory.glob("inspection-*.json"))), 90)
            self.assertEqual(len(list(directory.glob("inspection-*.md"))), 90)


if __name__ == "__main__":
    unittest.main()
