#!/usr/bin/env python3
"""Controlled runner invoked by yak-ops Worker for DATA_MINING PYTHON engine."""

import argparse
import json
import math
import os
import sys
import traceback

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))


def sanitize(value):
    if isinstance(value, float):
        if math.isnan(value) or math.isinf(value):
            return None
        return value
    if isinstance(value, dict):
        return {key: sanitize(item) for key, item in value.items()}
    if isinstance(value, (list, tuple)):
        return [sanitize(item) for item in value]
    return value


def write_result(work_dir, payload):
    target = os.path.join(work_dir, "result.json")
    with open(target, "w", encoding="utf-8") as handle:
        json.dump(sanitize(payload), handle, ensure_ascii=False)


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--plan", required=True)
    args = parser.parse_args()
    with open(args.plan, "r", encoding="utf-8") as handle:
        plan = json.load(handle)
    work_dir = os.path.dirname(os.path.abspath(args.plan))
    try:
        from mining_common import MiningError
        from algorithm_dispatch import dispatch

        result = dispatch(plan, work_dir)
        payload = {
            "status": "SUCCESS",
            "errorCode": None,
            "errorMessage": None,
            "summary": result.get("summary", {}),
            "outputs": result.get("outputs", []),
            "samplePreview": result.get("samplePreview", []),
            "inputRows": result.get("inputRows"),
            "featureCount": result.get("featureCount"),
        }
        write_result(work_dir, payload)
        return 0
    except Exception as exc:  # noqa: BLE001 - runner must convert every failure to structured result
        error_code = "ALGORITHM_FAILED"
        try:
            from mining_common import MiningError

            if isinstance(exc, MiningError):
                error_code = exc.error_code
        except Exception:
            pass
        message = str(exc) or exc.__class__.__name__
        sys.stderr.write(traceback.format_exc())
        write_result(work_dir, {
            "status": "FAILED",
            "errorCode": error_code,
            "errorMessage": message[:2000],
            "summary": {},
            "outputs": [],
            "samplePreview": [],
            "inputRows": None,
            "featureCount": None,
        })
        return 1


if __name__ == "__main__":
    sys.exit(main())
