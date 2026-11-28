"""Score an inspection report against a human-labeled finding set.

Labels live in YAML and are keyed by the finding key emitted in the report
(`domain:objectId:finding`). The harness is deterministic: it measures the
detector, not the model narrative.
"""

from __future__ import annotations

import json
from pathlib import Path
from typing import Any

import yaml

LABELS = frozenset({"true_positive", "false_positive", "duplicate", "ignore", "needs_review"})


class LabelError(ValueError):
    """Raised when a label file is malformed."""


def load_labels(path: Path) -> dict[str, str]:
    try:
        data = yaml.safe_load(Path(path).read_text(encoding="utf-8")) or {}
    except yaml.YAMLError as ex:
        raise LabelError(f"{path}: invalid YAML: {ex}") from ex
    if not isinstance(data, dict):
        raise LabelError(f"{path} must contain a YAML mapping")
    findings = data.get("findings")
    if not isinstance(findings, dict):
        raise LabelError(f"{path}: findings must be a mapping of key -> label")
    labels = {}
    for key, value in findings.items():
        label = str(value or "").strip()
        if label not in LABELS:
            raise LabelError(
                f"{path}: label for {key!r} must be one of {', '.join(sorted(LABELS))}"
            )
        labels[str(key)] = label
    return labels


def load_report(path: Path) -> dict[str, Any]:
    try:
        data = json.loads(Path(path).read_text(encoding="utf-8"))
    except (OSError, json.JSONDecodeError) as ex:
        raise LabelError(f"{path}: cannot read report JSON: {ex}") from ex
    if not isinstance(data, dict):
        raise LabelError(f"{path} must contain a JSON object")
    report = data.get("report") if isinstance(data.get("report"), dict) else data
    if not isinstance(report, dict) or "summary" not in report:
        raise LabelError(f"{path}: not an inspection report")
    return report


def score_report(report: dict[str, Any], labels: dict[str, str]) -> dict[str, Any]:
    """Compare detected findings with labels; duplicates count against precision."""
    entries = (report.get("new") or []) + (report.get("ongoing") or [])
    keys = {str(entry["key"]) for entry in entries if entry.get("key")}
    labeled = {key: labels[key] for key in keys if key in labels}
    unlabeled = sorted(keys - set(labels))
    stale = sorted(set(labels) - keys)

    counts = dict.fromkeys(LABELS, 0)
    for label in labeled.values():
        counts[label] += 1
    denominator = counts["true_positive"] + counts["false_positive"] + counts["duplicate"]
    precision = round(counts["true_positive"] / denominator, 3) if denominator else None
    return {
        "detected": len(keys),
        "labeled": len(labeled),
        "unlabeled": unlabeled,
        "staleLabels": stale,
        "truePositive": counts["true_positive"],
        "falsePositive": counts["false_positive"],
        "duplicate": counts["duplicate"],
        "ignored": counts["ignore"],
        "needsReview": counts["needs_review"],
        "precision": precision,
    }


def dump_result(result: dict[str, Any], path: Path) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(json.dumps(result, ensure_ascii=False, indent=2), encoding="utf-8")
