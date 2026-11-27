"""Summarize the root cause of the latest failed data-sync instances.

The full logs stay inside the sandbox: for each instance we download the
complete file through the generated read-only SDK, extract the first
``Caused by`` (or the last ``ERROR``) line, classify it, and print a compact
JSON conclusion for the model.
"""

import json

import yak_agent_sdk as sdk

ARGS = globals().get("ARGS", {})


def _bounded(value, default, low, high):
    try:
        return max(low, min(high, int(value)))
    except (TypeError, ValueError):
        return default


def classify(evidence):
    text = evidence.lower()
    if "duplicate key" in text or "duplicate entry" in text or "unique constraint" in text:
        return "唯一约束冲突"
    if (
        "connection refused" in text
        or "timeout" in text
        or "timed out" in text
        or "connect" in text
    ):
        return "连接失败/超时"
    if "checkpoint" in text:
        return "checkpoint 失败"
    if "flink cdc" in text:
        return "Flink CDC 作业失败"
    if "skew" in text:
        return "数据倾斜"
    return "未分类"


def first_evidence(lines):
    for index, line in enumerate(lines, 1):
        if "Caused by" in line:
            return index, line.strip()
    for index in range(len(lines), 0, -1):
        if "ERROR" in lines[index - 1]:
            return index, lines[index - 1].strip()
    return 0, ""


status = str(ARGS.get("status") or "FAILURE")
limit = _bounded(ARGS.get("limit"), 3, 1, 10)
task_code = ARGS.get("taskCode")

page = sdk.list_sync_instances(
    status=status,
    task_code=int(task_code) if task_code else None,
    page_size=limit,
)
rows = (page or {}).get("totalList") or []

results = []
for row in rows[:limit]:
    try:
        instance_id = int(row.get("id"))
    except (TypeError, ValueError):
        continue
    log = sdk.download_task_log(task_instance_id=instance_id) or ""
    lines = log.splitlines()
    evidence_line, evidence = first_evidence(lines)
    evidence = evidence[:300]
    results.append(
        {
            "instanceId": instance_id,
            "taskName": row.get("taskName"),
            "rootCause": classify(evidence),
            "evidence": evidence,
            "evidenceLine": evidence_line,
            "logLines": len(lines),
            "errorLines": sum(1 for line in lines if "ERROR" in line),
        }
    )

counts = {}
for item in results:
    counts[item["rootCause"]] = counts.get(item["rootCause"], 0) + 1
pattern = "；".join(f"{name} × {count}" for name, count in sorted(counts.items()))

print(
    json.dumps(
        {"analyzed": len(results), "pattern": pattern or "无匹配", "instances": results},
        ensure_ascii=False,
    )
)
