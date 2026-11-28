"""Analyze failed workflow task logs inside the sandbox.

The full log never enters the conversation: the script downloads it through
the generated SDK, extracts the first ``Caused by`` (or the last ``ERROR``)
line, classifies it, and prints a compact JSON conclusion.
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
        "outofmemory" in text
        or "out of memory" in text
        or "oom-killed" in text
        or "oom killer" in text
    ):
        return "内存溢出"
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


def analyze(task):
    try:
        task_id = int(task.get("id"))
    except (TypeError, ValueError):
        return None
    log = sdk.download_task_log(task_instance_id=task_id) or ""
    lines = log.splitlines()
    evidence_line, evidence = first_evidence(lines)
    return {
        "taskInstanceId": task_id,
        "taskName": task.get("name"),
        "state": task.get("state"),
        "rootCause": classify(evidence),
        "evidence": evidence[:300],
        "evidenceLine": evidence_line,
        "logLines": len(lines),
        "errorLines": sum(1 for line in lines if "ERROR" in line),
    }


workflow_instance_id = ARGS.get("workflowInstanceId")
task_instance_id = ARGS.get("taskInstanceId")
limit = _bounded(ARGS.get("limit"), 3, 1, 5)

tasks = []
workflow_state = None
if task_instance_id:
    tasks = [{"id": task_instance_id, "name": ARGS.get("taskName"), "state": ARGS.get("state")}]
elif workflow_instance_id:
    detail = sdk.list_workflow_instance_tasks(instance_id=int(workflow_instance_id)) or {}
    workflow_state = detail.get("workflowInstanceState")
    rows = detail.get("taskList") or []
    tasks = [row for row in rows if str(row.get("state")) == "FAILURE"]
    if not tasks:
        tasks = rows
else:
    print(
        json.dumps(
            {"error": "workflowInstanceId or taskInstanceId is required"}, ensure_ascii=False
        )
    )
    raise SystemExit(0)

results = [item for item in (analyze(task) for task in tasks[:limit]) if item]
counts = {}
for item in results:
    counts[item["rootCause"]] = counts.get(item["rootCause"], 0) + 1
pattern = "；".join(f"{name} × {count}" for name, count in sorted(counts.items()))

print(
    json.dumps(
        {
            "workflowInstanceId": workflow_instance_id,
            "workflowState": workflow_state,
            "analyzed": len(results),
            "pattern": pattern or "无匹配",
            "tasks": results,
        },
        ensure_ascii=False,
    )
)
