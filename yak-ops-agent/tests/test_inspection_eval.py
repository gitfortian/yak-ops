"""Inspection precision scoring against labeled findings."""

from __future__ import annotations

import json
import tempfile
import unittest
from pathlib import Path

from yak_agent.inspection_eval import (
    LabelError,
    load_labels,
    load_report,
    score_report,
)


def _finding(key: str) -> dict:
    return {"key": key, "domain": "data-sync", "objectId": key, "severity": "high"}


class LabelLoadingTests(unittest.TestCase):
    def test_valid_labels_load(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            path = Path(tmp) / "labels.yaml"
            path.write_text("findings:\n  'a': true_positive\n  'b': duplicate\n", encoding="utf-8")
            labels = load_labels(path)

        self.assertEqual(labels, {"a": "true_positive", "b": "duplicate"})

    def test_unknown_label_is_rejected(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            path = Path(tmp) / "labels.yaml"
            path.write_text("findings:\n  'a': maybe\n", encoding="utf-8")
            with self.assertRaises(LabelError):
                load_labels(path)

    def test_missing_findings_mapping_is_rejected(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            path = Path(tmp) / "labels.yaml"
            path.write_text("projectCode: 1\n", encoding="utf-8")
            with self.assertRaises(LabelError):
                load_labels(path)


class ScoreTests(unittest.TestCase):
    def test_scores_precision_and_tracks_unlabeled_and_stale(self) -> None:
        report = {
            "summary": {"new": 3},
            "new": [_finding("a"), _finding("b"), _finding("c")],
            "ongoing": [],
        }
        labels = {
            "a": "true_positive",
            "b": "duplicate",
            "c": "false_positive",
            "gone": "true_positive",
        }

        result = score_report(report, labels)

        self.assertEqual(result["detected"], 3)
        self.assertEqual(result["truePositive"], 1)
        self.assertEqual(result["falsePositive"], 1)
        self.assertEqual(result["duplicate"], 1)
        self.assertEqual(result["precision"], 0.333)
        self.assertEqual(result["unlabeled"], [])
        self.assertEqual(result["staleLabels"], ["gone"])

    def test_unlabeled_findings_do_not_count_as_false_positives(self) -> None:
        report = {"summary": {}, "new": [_finding("a"), _finding("b")], "ongoing": []}

        result = score_report(report, {"a": "true_positive"})

        self.assertEqual(result["precision"], 1.0)
        self.assertEqual(result["unlabeled"], ["b"])

    def test_ignored_and_needs_review_are_excluded(self) -> None:
        report = {"summary": {}, "new": [_finding("a"), _finding("b")], "ongoing": []}

        result = score_report(report, {"a": "ignore", "b": "needs_review"})

        self.assertIsNone(result["precision"])
        self.assertEqual(result["ignored"], 1)
        self.assertEqual(result["needsReview"], 1)


class ReportLoadingTests(unittest.TestCase):
    def test_accepts_the_artifact_wrapper(self) -> None:
        report = {"summary": {"new": 0}, "new": [], "ongoing": []}
        with tempfile.TemporaryDirectory() as tmp:
            path = Path(tmp) / "report.json"
            path.write_text(
                json.dumps({"result": {}, "report": report}, ensure_ascii=False),
                encoding="utf-8",
            )
            loaded = load_report(path)

        self.assertEqual(loaded["summary"], {"new": 0})

    def test_example_label_template_loads(self) -> None:
        template = (
            Path(__file__).resolve().parent.parent
            / "docs"
            / "agent"
            / "inspection-labels.example.yaml"
        )

        self.assertEqual(load_labels(template), {})

    def test_rejects_non_report_json(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            path = Path(tmp) / "report.json"
            path.write_text('{"foo": 1}', encoding="utf-8")
            with self.assertRaises(LabelError):
                load_report(path)


if __name__ == "__main__":
    unittest.main()
