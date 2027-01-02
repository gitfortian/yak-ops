#!/usr/bin/env python3
"""Reproducible local benchmark for the five built-in PYTHON mining algorithms.

Generates synthetic JSONL inputs, invokes the same runner.py used by the Worker,
and samples child process RSS to calibrate max-rows / memory-budget-mb defaults.
"""

import argparse
import json
import os
import subprocess
import sys
import tempfile
import time
from pathlib import Path

import psutil

REPO_ROOT = Path(__file__).resolve().parents[2]
SCRIPTS_DIR = (
    REPO_ROOT
    / "yak-ops-mining/yak-ops-mining-engine-python/src/main/resources/mining-python"
)

ALGORITHMS = [
    "KMEANS",
    "APRIORI",
    "LINEAR_REGRESSION",
    "DECISION_TREE",
    "ISOLATION_FOREST",
]


def write_dataset(workdir: Path, algorithm: str, rows: int) -> list[dict]:
    input_path = workdir / "input.jsonl"
    if algorithm == "APRIORI":
        schema = [
            {"name": "tid", "type": "INTEGER"},
            {"name": "item", "type": "STRING"},
        ]
        with input_path.open("w", encoding="utf-8") as handle:
            for index in range(rows):
                transaction = index // 2 + 1
                item = "ITEM_%d" % ((transaction + (index % 2) * 5) % 20)
                handle.write(json.dumps({"tid": transaction, "item": item}) + "\n")
    else:
        schema = [
            {"name": "id", "type": "INTEGER"},
            {"name": "x1", "type": "DOUBLE"},
            {"name": "x2", "type": "DOUBLE"},
            {"name": "y", "type": "DOUBLE"},
            {"name": "label", "type": "STRING"},
        ]
        with input_path.open("w", encoding="utf-8") as handle:
            for index in range(rows):
                x1 = float(index % 1000) / 10.0
                x2 = float((index * 7) % 1000) / 10.0
                y = 2.0 * x1 + 0.5 * x2 + (index % 5)
                label = "A" if index % 2 == 0 else "B"
                handle.write(
                    json.dumps(
                        {"id": index + 1, "x1": x1, "x2": x2, "y": y, "label": label}
                    )
                    + "\n"
                )
    (workdir / "schema.json").write_text(
        json.dumps(schema, ensure_ascii=False), encoding="utf-8"
    )
    return schema


def build_plan(algorithm: str, rows: int, schema: list[dict]) -> dict:
    if algorithm == "APRIORI":
        params = {
            "minSupport": 0.05,
            "minConfidence": 0.5,
            "maxItemsetLength": 2,
        }
        roles = {"transactionId": ["tid"], "item": ["item"]}
        tables = {"RULES": "out_rules", "ITEMSETS": "out_itemsets"}
    elif algorithm == "KMEANS":
        params = {"k": 5, "maxIter": 100, "standardize": True}
        roles = {"key": ["id"], "features": ["x1", "x2"]}
        tables = {"RESULT": "out_kmeans"}
    elif algorithm == "LINEAR_REGRESSION":
        params = {"fitIntercept": True}
        roles = {"key": ["id"], "features": ["x1", "x2"], "label": ["y"]}
        tables = {"RESULT": "out_regression"}
    elif algorithm == "DECISION_TREE":
        params = {"maxDepth": 5}
        roles = {"key": ["id"], "features": ["x1", "x2"], "label": ["label"]}
        tables = {"RESULT": "out_tree"}
    else:
        params = {"contamination": 0.1, "numTrees": 100}
        roles = {"key": ["id"], "features": ["x1", "x2"]}
        tables = {"RESULT": "out_forest"}
    return {
        "planVersion": 1,
        "executionNo": "bench-%s-%d" % (algorithm.lower(), rows),
        "projectCode": 1,
        "algorithmCode": algorithm,
        "engineType": "PYTHON",
        "params": params,
        "fieldRoles": roles,
        "input": {
            "datasourceId": 1,
            "dbType": "H2",
            "table": "source",
        },
        "output": {
            "datasourceId": 2,
            "dbType": "H2",
            "tables": tables,
            "writeMode": "OVERWRITE",
        },
        "limits": {
            "maxRows": max(rows, 100000),
            "maxInputBytes": 1073741824,
            "memoryBudgetMb": 2048,
            "timeoutSeconds": 600,
        },
        "inputFile": "input.jsonl",
        "schemaFile": "schema.json",
    }


def run_case(algorithm: str, rows: int) -> dict:
    with tempfile.TemporaryDirectory(prefix="mining-bench-", ignore_cleanup_errors=True) as temp:
        workdir = Path(temp)
        schema = write_dataset(workdir, algorithm, rows)
        plan = build_plan(algorithm, rows, schema)
        plan_path = workdir / "plan.json"
        plan_path.write_text(json.dumps(plan, ensure_ascii=False), encoding="utf-8")
        command = [sys.executable, "-u", str(SCRIPTS_DIR / "runner.py"), "--plan", str(plan_path)]
        started = time.perf_counter()
        process = subprocess.Popen(
            command,
            cwd=str(workdir),
            stdout=subprocess.PIPE,
            stderr=subprocess.PIPE,
            text=True,
            encoding="utf-8",
            errors="replace",
        )
        peak_rss = 0
        timed_out = False
        ps_process = psutil.Process(process.pid)
        while process.poll() is None:
            try:
                rss = ps_process.memory_info().rss
                peak_rss = max(peak_rss, rss)
            except psutil.Error:
                break
            if time.perf_counter() - started > 600:
                timed_out = True
                process.kill()
                break
            time.sleep(0.02)
        stdout, stderr = process.communicate()
        duration = time.perf_counter() - started
        result = {}
        result_path = workdir / "result.json"
        if result_path.is_file():
            result = json.loads(result_path.read_text(encoding="utf-8"))
        output_bytes = sum(
            path.stat().st_size for path in workdir.glob("output_*.jsonl")
        )
        return {
            "algorithm": algorithm,
            "rows": rows,
            "status": "TIMEOUT" if timed_out else (result.get("status") or "NO_RESULT"),
            "errorCode": result.get("errorCode")
            or (stderr.strip()[-300:] if process.returncode else None),
            "durationSec": round(duration, 3),
            "peakRssMb": round(peak_rss / (1024 * 1024), 1),
            "inputBytes": (workdir / "input.jsonl").stat().st_size,
            "outputBytes": output_bytes,
            "inputRows": result.get("inputRows"),
            "featureCount": result.get("featureCount"),
            "outputSummary": {
                item.get("dataset"): item.get("rowCount")
                for item in result.get("outputs") or []
            },
        }


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--sizes", default="1000,10000,50000,100000")
    parser.add_argument("--algorithms", default=",".join(ALGORITHMS))
    parser.add_argument("--json", action="store_true")
    args = parser.parse_args()
    sizes = [int(value) for value in args.sizes.split(",") if value.strip()]
    algorithms = [value.strip().upper() for value in args.algorithms.split(",") if value.strip()]
    results = []
    for algorithm in algorithms:
        for rows in sizes:
            print("running %s rows=%d ..." % (algorithm, rows), file=sys.stderr, flush=True)
            item = run_case(algorithm, rows)
            results.append(item)
            print(json.dumps(item, ensure_ascii=False), flush=True)
    if args.json:
        print(json.dumps(results, ensure_ascii=False, indent=2))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
