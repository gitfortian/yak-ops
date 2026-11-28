"""CLI alert wiring: selection, delivery and state marking."""

from __future__ import annotations

import argparse
import unittest
from pathlib import Path
from unittest.mock import patch

from yak_agent import cli
from yak_agent.config import Settings


def _settings(**overrides) -> Settings:
    values = {
        "llm_base_url": "http://llm.example",
        "llm_api_key": "test-key",
        "llm_model": "test-model",
        "yak_ops_base_url": "http://yak.example",
        "yak_ops_token": "test-token",
        "llm_context_size": 64000,
    }
    values.update(overrides)
    return Settings(**values)


def _report() -> dict:
    return {
        "projectCode": 1,
        "generatedAt": "2026-11-28T08:00:00+00:00",
        "windowDays": 7,
        "summary": {"new": 1, "ongoing": 0, "resolved": 0, "unknown": 0},
        "coverage": {},
        "new": [
            {
                "key": "data-sync:1:STUCK",
                "severity": "high",
                "domain": "data-sync",
                "objectId": "1",
                "name": "task-1",
                "finding": "STUCK",
                "evidence": {"stuck": 1},
                "firstSeen": "2026-11-28T08:00:00+00:00",
            }
        ],
        "ongoing": [],
    }


class SendInspectionAlertTests(unittest.TestCase):
    def test_sends_marks_state_and_persists(self) -> None:
        args = argparse.Namespace(
            alert_webhook="https://hook.example/x",
            alert_format="wecom",
            alert_dry_run=False,
        )
        state = {"data-sync:1:STUCK": {"key": "data-sync:1:STUCK"}}

        with (
            patch.object(cli, "read_state", return_value=state),
            patch.object(cli, "send_alert") as send,
            patch.object(cli, "write_state") as write,
        ):
            cli._send_inspection_alert(_settings(), args, _report(), 1, Path("/tmp"))

        send.assert_called_once()
        self.assertEqual(send.call_args.kwargs["fmt"], "wecom")
        self.assertIn("lastAlertedAt", state["data-sync:1:STUCK"])
        write.assert_called_once()

    def test_dry_run_does_not_send(self) -> None:
        args = argparse.Namespace(
            alert_webhook="",
            alert_format="",
            alert_dry_run=True,
        )

        with (
            patch.object(cli, "read_state", return_value={}),
            patch.object(cli, "send_alert") as send,
            patch.object(cli, "write_state") as write,
        ):
            cli._send_inspection_alert(_settings(), args, _report(), 1, Path("/tmp"))

        send.assert_not_called()
        write.assert_not_called()


if __name__ == "__main__":
    unittest.main()
