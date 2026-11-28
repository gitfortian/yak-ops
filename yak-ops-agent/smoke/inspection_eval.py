"""Inspection precision harness: compare a report with human labels.

Usage:
    python smoke/inspection_eval.py --report reports/inspection/inspection-*.json \
        --labels labels.yaml
"""

from __future__ import annotations

import argparse
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent.parent))

from yak_agent.inspection_eval import (  # noqa: E402
    LabelError,
    dump_result,
    load_labels,
    load_report,
    score_report,
)


def main() -> None:
    parser = argparse.ArgumentParser(description="Inspection precision evaluation")
    parser.add_argument("--report", required=True, help="inspection JSON artifact")
    parser.add_argument("--labels", required=True, help="labeled findings YAML")
    parser.add_argument("--min-precision", type=float, default=0.8)
    parser.add_argument("--json", default="", help="optional result JSON path")
    args = parser.parse_args()

    try:
        report = load_report(Path(args.report))
        labels = load_labels(Path(args.labels))
    except LabelError as ex:
        raise SystemExit(f"invalid input: {ex}") from None

    result = score_report(report, labels)
    result["minPrecision"] = args.min_precision
    passed = result["precision"] is not None and result["precision"] >= args.min_precision
    result["passed"] = passed

    print("== 巡检标注精度 ==")
    print(
        f"检测 {result['detected']} 条；已标注 {result['labeled']} 条；"
        f"未标注 {len(result['unlabeled'])} 条"
    )
    print(
        f"TP {result['truePositive']} / FP {result['falsePositive']} / "
        f"重复 {result['duplicate']} / 忽略 {result['ignored']} / "
        f"待定 {result['needsReview']}"
    )
    precision = result["precision"]
    print(
        f"precision: {precision if precision is not None else 'n/a'}（目标 ≥ {args.min_precision}）"
    )
    if result["unlabeled"]:
        print("未标注：")
        for key in result["unlabeled"]:
            print(f"  - {key}")
    if result["staleLabels"]:
        print("标签在本次报告中不存在（可能是已恢复或写错 key）：")
        for key in result["staleLabels"]:
            print(f"  - {key}")
    if args.json:
        dump_result(result, Path(args.json))
        print(f"结果已写入：{args.json}")
    raise SystemExit(0 if passed else 1)


if __name__ == "__main__":
    main()
