"""Inspection alert selection, rendering and webhook delivery."""

from __future__ import annotations

import io
import json
import unittest
import urllib.error
from datetime import UTC, datetime, timedelta
from unittest.mock import patch

from yak_agent import alerting


def _entry(key: str, *, severity: str = "high", status: str = "new", **overrides) -> dict:
    entry = {
        "key": key,
        "severity": severity,
        "domain": "data-sync",
        "objectId": key,
        "name": f"task-{key}",
        "owner": "admin",
        "finding": "STUCK",
        "evidence": {"failureRate": 0.5, "stuck": 1, "p95Seconds": 90},
        "firstSeen": "2026-11-28T08:00:00+00:00",
        "status": status,
    }
    entry.update(overrides)
    return entry


class SelectFindingsTests(unittest.TestCase):
    def _now(self) -> datetime:
        return datetime(2026, 11, 28, 8, 0, tzinfo=UTC)

    def test_new_high_is_selected_and_ongoing_respects_cooldown(self) -> None:
        now = self._now()
        report = {
            "new": [_entry("a")],
            "ongoing": [
                _entry(
                    "b",
                    status="ongoing",
                    lastAlertedAt=(now - timedelta(hours=1)).isoformat(),
                ),
                _entry(
                    "c",
                    status="ongoing",
                    lastAlertedAt=(now - timedelta(days=2)).isoformat(),
                ),
                _entry("d", status="ongoing", severity="medium"),
            ],
        }

        selected = alerting.select_findings(
            report, min_severity="high", cooldown_minutes=1440, now=now
        )

        self.assertEqual([entry["key"] for entry in selected], ["a", "c"])
        self.assertEqual(selected[1]["status"], "ongoing")

    def test_medium_threshold_includes_watch_findings(self) -> None:
        report = {"new": [_entry("a"), _entry("b", severity="medium")], "ongoing": []}

        selected = alerting.select_findings(report, min_severity="medium", now=self._now())

        self.assertEqual([entry["key"] for entry in selected], ["a", "b"])

    def test_unknown_severity_is_ignored(self) -> None:
        report = {"new": [_entry("a", severity="watch")], "ongoing": []}

        selected = alerting.select_findings(report, min_severity="medium", now=self._now())

        self.assertEqual(selected, [])

    def test_mark_alerted_updates_state_entries_only(self) -> None:
        state = {"a": {"key": "a"}, "b": {"key": "b"}}
        selected = [{"key": "a"}, {"key": "missing"}]

        alerting.mark_alerted(state, selected, now=self._now())

        self.assertEqual(state["a"]["lastAlertedAt"], "2026-11-28T08:00:00+00:00")
        self.assertNotIn("lastAlertedAt", state["b"])


class PayloadTests(unittest.TestCase):
    def test_payload_and_text_include_owner_and_evidence(self) -> None:
        report = {
            "projectCode": 7,
            "generatedAt": "2026-11-28T08:00:00+00:00",
            "windowDays": 7,
            "summary": {"new": 1, "ongoing": 0, "resolved": 0, "unknown": 0},
            "coverage": {},
        }

        payload = alerting.build_payload(report, [_entry("a")], max_items=10)
        text = alerting.render_text(payload)

        self.assertEqual(payload["findings"][0]["owner"], "admin")
        self.assertIn("失败率 0.5", payload["findings"][0]["evidenceText"])
        self.assertIn("项目 7", text)
        self.assertIn("负责人 admin", text)
        self.assertIn("STUCK", text)

    def test_payload_reports_omitted_objects(self) -> None:
        report = {"projectCode": 7, "summary": {}, "coverage": {}}

        payload = alerting.build_payload(report, [_entry(str(i)) for i in range(5)], max_items=2)

        self.assertEqual(len(payload["findings"]), 2)
        self.assertEqual(payload["objectsTotal"], 5)
        self.assertEqual(payload["objectsOmitted"], 3)

    def test_markdown_fields_are_sanitized(self) -> None:
        report = {"projectCode": 7, "summary": {}, "coverage": {}}
        entry = _entry("a", name="任务\n[click](https://evil)<b>", owner="a&b")

        payload = alerting.build_payload(report, [entry])
        text = alerting.render_text(payload)

        self.assertNotIn("<b>", text)
        self.assertNotIn("\n[click]", text)
        self.assertIn("&lt;b&gt;", text)
        self.assertIn("a&amp;b", text)

    def test_findings_on_one_object_are_grouped(self) -> None:
        report = {"projectCode": 7, "summary": {}, "coverage": {}}
        findings = [
            _entry("a", finding="FAILURE_RATE"),
            _entry("a", finding="LOW_SAMPLE"),
            _entry("a", finding="NO_SUCCESS"),
        ]

        payload = alerting.build_payload(report, findings)
        text = alerting.render_text(payload)

        self.assertEqual(payload["findingsTotal"], 3)
        self.assertEqual(payload["objectsTotal"], 1)
        self.assertEqual(payload["findings"][0]["finding"], "FAILURE_RATE, NO_SUCCESS")
        self.assertEqual(text.count("task-a"), 1)


class SendAlertTests(unittest.TestCase):
    class _Response:
        def __init__(self, body: str):
            self._body = body.encode("utf-8")

        def read(self) -> bytes:
            return self._body

        def __enter__(self):
            return self

        def __exit__(self, *args):
            return False

    def _payload(self) -> dict:
        return alerting.build_payload(
            {"projectCode": 7, "summary": {}, "coverage": {}},
            [_entry("a")],
        )

    def test_wecom_success_posts_markdown(self) -> None:
        with patch.object(
            alerting.urllib.request,
            "urlopen",
            return_value=self._Response('{"errcode": 0, "errmsg": "ok"}'),
        ) as open_url:
            result = alerting.send_alert("https://example.test/hook", self._payload(), fmt="wecom")

        request = open_url.call_args.args[0]
        body = json.loads(request.data.decode("utf-8"))
        self.assertEqual(body["msgtype"], "markdown")
        self.assertIn("巡检告警", body["markdown"]["content"])
        self.assertEqual(result, '{"errcode": 0, "errmsg": "ok"}')

    def test_wecom_errcode_is_an_error(self) -> None:
        with patch.object(
            alerting.urllib.request,
            "urlopen",
            return_value=self._Response('{"errcode": 40001, "errmsg": "invalid"}'),
        ):
            with self.assertRaises(alerting.AlertError) as ctx:
                alerting.send_alert("https://example.test/hook", self._payload(), fmt="wecom")

        self.assertIn("errcode=40001", str(ctx.exception))

    def test_non_http_webhook_is_rejected(self) -> None:
        with self.assertRaises(alerting.AlertError):
            alerting.send_alert("file:///tmp/hook", self._payload())

    def test_http_error_is_wrapped(self) -> None:
        error = urllib.error.HTTPError(
            "https://example.test/hook", 500, "boom", {}, io.BytesIO(b"server error")
        )
        self.addCleanup(error.close)
        with patch.object(alerting.urllib.request, "urlopen", side_effect=error):
            with self.assertRaises(alerting.AlertError) as ctx:
                alerting.send_alert("https://example.test/hook", self._payload())

        self.assertIn("HTTP 500", str(ctx.exception))

    def test_generic_accepts_empty_response(self) -> None:
        with patch.object(alerting.urllib.request, "urlopen", return_value=self._Response("")):
            self.assertEqual(alerting.send_alert("https://example.test/hook", self._payload()), "")


if __name__ == "__main__":
    unittest.main()
